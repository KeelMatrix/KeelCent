package io.github.keelmatrix.keelcent.storage

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.cloud.fields
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.rates.RateSnapshot
import io.github.keelmatrix.keelcent.rates.missingTargets
import io.github.keelmatrix.keelcent.rates.priced
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import java.time.LocalDate
import java.time.LocalTime

/** The database is authoritative. Every write advances the profile revision in the same transaction. */
class LedgerStore(private val db: KeelDatabase, private val uid: String? = null, private val label: String = "") : LedgerRepository {
    private val dao = db.ledger()

    // A hint for this store's live collectors. No cached financial payload or grant.
    private data class SaveHint(val profile: String, val revision: Long, val event: String)
    @Volatile private var lastSave: SaveHint? = null

    private fun readable(binding: Binding?) =
        binding?.uid == uid && binding?.blocked != true &&
            (binding?.sharedOwner == null || binding.linked && Right.VIEW in binding.permissions())

    private suspend fun scoped(p: Profile, binding: Binding?, target: String? = null): Profile {
        if (binding?.sharedOwner == null) return p
        val own = when {
            target == null -> db.journal().own(p.id, binding.uid).toSet()
            target.isNotEmpty() && dao.createdBy(p.id, target, binding.uid) -> setOf(target)
            else -> emptySet()
        }
        return p.copy(ownerUid = binding.sharedOwner, rights = binding.permissions(), payerId = binding.payerId,
            recordedHere = own)
    }

    // Only patch the immediately preceding, validated observer snapshot. A coalesced
    // invalidation, rollback, replaced receipt or edit from another writer falls back to Room.
    private suspend fun afterSave(p: Profile, row: ProfileRow): Profile? {
        val hint = lastSave ?: return null
        if (hint.profile != row.id || hint.revision != row.audit.revision || p.revision != hint.revision - 1)
            return null
        val saved = dao.savedEntry(row.id, hint.event)?.domain(p.categories.associateBy { it.id }) ?: return null
        val entries = ArrayList<Entry>(p.entries.size + 1)
        entries.addAll(p.entries)
        if (saved.revision > 1) {
            val index = entries.indexOfFirst { it.id == saved.id }
            if (index < 0 || entries[index].revision != saved.revision - 1) return null
            entries.removeAt(index)
        }
        val position = entries.binarySearch(saved, newestFirst)
        if (position >= 0) return null
        entries.add(-position - 1, saved)
        return p.copy(entries = entries, revision = row.audit.revision)
    }

    private suspend fun observed(p: Profile, binding: Binding?): Profile {
        val visible = scoped(p, binding)
        val creators = mutableMapOf<String, String>()
        val labels = mutableMapOf<String, String>()
        for (receipt in db.journal().creations(p.id)) {
            if (creators.putIfAbsent(receipt.entryId, receipt.actor) == null) {
                labels[receipt.actor] = receipt.label
            }
        }
        return visible.copy(creators = creators, creatorLabels = labels, viewerKey = uid?.let { "user:$it" } ?: "device")
    }

    override val profiles: Flow<List<Profile>> = flow {
        var previous = emptyMap<String, Profile>()
        db.invalidationTracker.createFlow("profiles", "bindings", "journal").collect { tables ->
            val next = db.withTransaction {
                db.sync().visible(uid).mapNotNull { row ->
                    val binding = db.sync().metadata(row.id)
                    if (!readable(binding)) return@mapNotNull null
                    val shared = binding?.takeIf { it.sharedOwner != null }
                    val prior = previous[row.id]?.takeIf { it.ownerUid == binding?.sharedOwner }
                    val cached = prior?.takeIf { it.revision == row.audit.revision }
                    // Acknowledgements can replace a creation receipt without a financial revision.
                    // Refresh attribution and grants without reloading unchanged financial rows.
                    if (cached != null && "journal" !in tables && (shared == null ||
                            cached.rights == shared.permissions() && cached.payerId == shared.payerId)) cached
                    else observed(cached ?: prior?.let { afterSave(it, row) } ?: dao.read(row).domain(), binding)
                }
            }
            previous = next.associateBy { it.id }
            emit(next)
        }
    }.distinctUntilChanged()

    /** An explicit local move. No copy, network access or upload permission. */
    suspend fun claim(expected: Profile) {
        val owner = requireNotNull(uid)
        db.withTransaction {
            val profile = requireNotNull(db.sync().profile(expected.id))
            require(profile.audit.deletedAt == null && profile.audit.revision == expected.revision)
            require(db.sync().metadata(profile.id) == null)
            db.sync().put(Binding(profile.id, owner))
        }
    }

    /** Re-read each schedule and the last confirmed grant inside the same writer transaction.
     * Each catch-up batch commits its rows, revision and immutable-event queue together. */
    suspend fun postDue(now: java.time.Instant, active: () -> Boolean = { true }): Int {
        var total = 0
        for (id in dao.scheduledProfiles(uid)) {
            do {
                val count = db.withTransaction {
                    if (!active()) return@withTransaction 0
                    val binding = db.sync().metadata(id)
                    if (!readable(binding) || binding?.conflictAt != null)
                        return@withTransaction 0
                    val row = db.sync().profile(id) ?: return@withTransaction 0
                    // Most minute ticks have nothing to post. Eligibility depends only on
                    // references, the grant, skips and scheduled postings (including Trash).
                    // An empty target avoids reading authors for unrelated manual entries.
                    val scheduled = dao.read(row, dao.scheduledEntries(id))
                    val pending = scoped(scheduled.domain(), binding, target = "").due(now, 128)
                    if (pending.isEmpty()) return@withTransaction 0
                    // Stay inside the same transaction and validate every amount before writing.
                    val snapshot = dao.read(row)
                    val p = scoped(snapshot.domain(), binding)
                    val schedules = p.schedules.associateBy { it.id }
                    val additions = pending.map {
                        require(p.can(it))
                        schedules.getValue(it.scheduleId).posting(it.date)
                    }
                    val next = Finance.validate(p.copy(entries = (p.entries + additions).sortedWith(newestFirst),
                        revision = Math.incrementExact(p.revision)))
                    val actor = actor()
                    val writes = Writer(dao, actor).persist(snapshot, next)
                    check(writes.size == additions.size && writes.all { it.before == null })
                    journal(writes, actor, binding, next)
                    check(active())
                    additions.size
                }
                total += count
            } while (count == 128)
        }
        return total
    }

    private suspend fun journal(
        writes: List<EntryWrite>, actor: String, binding: Binding?, profile: Profile, savedRevision: Long? = null
    ) {
        if (writes.isEmpty()) return
        val groups = profile.categories.associateBy { it.id }
        for ((before, entry) in writes) {
            val event = LedgerEvent(newId(), entry.profileId, entry.id, uid ?: actor, label,
                entry.audit.updatedAt, before?.fields()?.json(), entry.fields().json(),
                if (binding?.linked == true) 0 else -1)
            dao.appendLocal(event)
            val audit = entry.audit
            if (audit.deletedAt == null && entry.domain(groups).missingTargets(profile).isNotEmpty()) {
                dao.enqueue(RateRequest(entry.id, audit.revision, audit.updatedAt, audit.updatedBy))
            } else if (before != null) dao.clearRequest(entry.id)
            if (savedRevision != null) lastSave = SaveHint(entry.profileId, savedRevision, event.eventId)
        }
    }

    internal suspend fun hasRateRequests(): Boolean = dao.rateProfiles(uid).isNotEmpty()

    /** Fetch outside Room. Re-read the exact local posting and current grant before committing.
     * An edit, replacement, deletion or revocation during the request invalidates the result. */
    internal suspend fun completeRates(
        active: () -> Boolean,
        lookup: suspend (LocalDate) -> RateSnapshot?
    ): Int {
        var completed = 0
        val pending = dao.rateProfiles(uid).toSet()
        if (pending.isEmpty()) return 0
        for (row in db.sync().visible(uid)) {
            if (!active()) break
            if (row.id !in pending || row.audit.deletedAt != null) continue
            val binding = db.sync().metadata(row.id)
            if (!readable(binding) || binding?.conflictAt != null) continue
            val requests = dao.requests(row.id)
            if (requests.isEmpty()) continue
            for (request in requests) {
                if (!active()) return completed
                val original = dao.entry(row.id, request.entryId) ?: continue
                if (!request.matches(original)) continue
                dao.attempted(request.entryId, request.revision, System.currentTimeMillis())
                val rates = lookup(LocalDate.ofEpochDay(original.localDay)) ?: continue
                db.withTransaction {
                    val current = db.sync().visible(uid).singleOrNull { it.id == row.id } ?: return@withTransaction
                    val grant = db.sync().metadata(row.id)
                    if (!active() || current.audit.deletedAt != null || !readable(grant) ||
                        grant?.conflictAt != null || grant?.sharedOwner != binding?.sharedOwner) return@withTransaction
                    if (dao.entry(row.id, original.id) != original) return@withTransaction
                    val profile = scoped(dao.read(current, listOf(original)).domain(), grant, original.id)
                    val entry = profile.entries.single()
                    if (!profile.can(Change.Save(entry))) return@withTransaction
                    val targets = entry.missingTargets(profile)
                    if (targets.isEmpty()) dao.clearRequest(entry.id)
                    val updated = entry.priced(targets, rates)
                    if (updated !== entry) {
                        change(profile, Change.Save(updated))
                        check(active())
                        completed++
                    }
                }
            }
        }
        return completed
    }

    private fun RateRequest.matches(entry: EntryRow) = entry.audit.let {
        it.deletedAt == null && revision == it.revision && updatedAt == it.updatedAt && updatedBy == it.updatedBy
    }

    private suspend fun actor(): String {
        val current = if (uid == null) dao.actor() else dao.authenticated(uid)
        if (current != null) return current
        val id = newId()
        val now = System.currentTimeMillis()
        dao.insertIdentity(IdentityRow(id, uid, Audit(now, id, now, id, 1)))
        if (uid == null) dao.insertActor(ActorRow(identityId = id))
        return id
    }

    override suspend fun create(name: String, unit: MoneyUnit, account: String, opening: Long, accountUnit: MoneyUnit): String =
        db.withTransaction {
            val profile = Finance.create(name, unit, account, opening, accountUnit)
            require(db.sync().visible(uid).none { it.name.equals(profile.name.en, true) })
            Writer(dao, actor()).persist(null, profile)
            if (uid != null) db.sync().put(Binding(profile.id, uid))
            profile.id
        }

    override suspend fun change(expected: Profile, change: Change) =
        changeAt(expected, change, java.time.Instant.now())

    internal suspend fun changeAt(expected: Profile, change: Change, now: java.time.Instant) {
        val command = if (change is Change.Save)
            Change.Save(change.entry.copy(quotes = change.entry.quotes.toMap())) else change
        db.withTransaction {
            val rows = db.sync().visible(uid)
            val row = rows.single { it.id == expected.id }
            check(row.audit.revision == expected.revision) { "Stale profile revision" }
            val binding = db.sync().metadata(row.id)
            require(readable(binding))
            val target = when (command) {
                is Change.Save -> command.entry.id
                is Change.Trash -> command.entry.id
                else -> null
            }
            // Single-entry edits cannot affect any other row's validity except the
            // aggregate limit. Never read prior amounts or permissions from the caller.
            val persisted = if (target == null || command is Change.Save &&
                !Finance.boundedPosting(command.entry, dao.postingCount(row.id))) dao.read(row)
            else dao.read(row, if (target.isEmpty()) emptyList() else listOfNotNull(dao.entry(row.id, target)))
            val profile = scoped(persisted.domain(), binding, target)
            require(profile.can(command))
            val next = profile.applyChange(command, now)
            if (command is Change.Rename) require(rows.none { it.id != next.id && it.name.equals(next.name.en, true) })
            val actor = actor()
            val writes = Writer(dao, actor).persist(persisted, next)
            check(writes.size == if (target != null || command is Change.Post) 1 else 0)
            journal(writes, actor, binding, next, next.revision.takeIf { command is Change.Save })
        }
    }
}

private fun String.days() = if (isBlank()) emptySet() else split(',').map(String::toInt).toSet()

internal suspend fun LedgerDao.read(row: ProfileRow) = read(row, entries(row.id))

private suspend fun LedgerDao.read(row: ProfileRow, postings: List<EntryRow>) = Snapshot(
    row, accounts(row.id), members(row.id), categories(row.id), postings, budgets(row.id), favorites(row.id),
    plans(row.id), schedules(row.id), skips(row.id)
)

private fun EntryRow.domain(groups: Map<String, Category>) = Entry(
    id, Kind.valueOf(kind), amount, categoryId?.let(groups::getValue) ?: Category.TRANSFER,
    accountId, toAccountId, payerId, LocalDate.ofEpochDay(localDay), LocalName(note),
    LocalTime.ofNanoOfDay(nanoOfDay), zone, audit.revision, MoneyUnit.valueOf(currency, scale),
    Quote.decode(quotes), scheduleId, scheduledDay?.let(LocalDate::ofEpochDay)
)

internal class Snapshot(
    val row: ProfileRow, val accounts: List<AccountRow>, val members: List<MemberRow>,
    val categories: List<CategoryRow>, val entries: List<EntryRow>, val budgets: List<BudgetRow>,
    val favorites: List<FavoriteRow>, val plans: List<PlanRow> = emptyList(),
    val schedules: List<ScheduleRow> = emptyList(), val skips: List<SkipRow> = emptyList()
) {
    fun domain(): Profile {
        val groups = categories.associate { c ->
            c.id to Category(c.id, Kind.valueOf(c.kind), LocalName(c.name, c.nameRu),
                Symbol.valueOf(c.icon), Symbol.valueOf(c.tint), c.parentId, c.archivedAt != null)
        }
        fun entry(e: EntryRow) = e.domain(groups)
        val (active, deleted) = entries.partition { it.audit.deletedAt == null }
        return Finance.validate(Profile(
            row.id, LocalName(row.name), MoneyUnit.valueOf(row.currency, row.scale),
            accounts.map {
                Account(it.id, LocalName(it.name), it.opening, it.archivedAt != null,
                    MoneyUnit.valueOf(it.currency, it.scale))
            },
            members.map { Member(it.id, LocalName(it.name, it.nameRu), it.archivedAt != null, it.identityId == row.ownerId) },
            budgets.filter { it.audit.deletedAt == null }.associate {
                groups.getValue(it.categoryId) to it.amount
            },
            active.map(::entry), groups.values.toList(),
            favorites.filter { it.audit.deletedAt == null }.map { groups.getValue(it.categoryId) },
            deleted.sortedByDescending { it.audit.deletedAt }.map(::entry),
            row.audit.revision, row.audit.deletedAt != null,
            budgets.filter { it.audit.deletedAt == null }.associate {
                groups.getValue(it.categoryId) to MoneyUnit.valueOf(it.currency, it.scale)
            },
            plans = plans.map { plan ->
                BudgetPlan(plan.id, plan.seriesId, plan.categoryId, plan.amount, MoneyUnit.valueOf(plan.currency, plan.scale),
                    BudgetPeriod.valueOf(plan.period), LocalDate.ofEpochDay(plan.startDay),
                    LocalDate.ofEpochDay(plan.endDay), plan.repeating, plan.rollover, plan.version)
            },
            schedules = schedules.map { schedule ->
                with(schedule) {
                    val draft = Entry("", Kind.valueOf(kind), amount, groups.getValue(categoryId),
                        accountId, null, payerId, LocalDate.ofEpochDay(localDay), LocalName(note),
                        LocalTime.ofNanoOfDay(nanoOfDay), zone, 0, MoneyUnit.valueOf(currency, scale), Quote.decode(quotes))
                    Schedule(id, draft, Frequency.valueOf(frequency), interval, weekdays.days(), monthDays.days(),
                        endDay?.let(LocalDate::ofEpochDay), countLimit, paused, audit.deletedAt != null,
                        LocalDate.ofEpochDay(effectiveDay), audit.revision)
                }
            },
            skips = skips.map { Skip(it.id, it.scheduleId, LocalDate.ofEpochDay(it.localDay)) }
        ))
    }
}

/** Journal the exact before/after values already in the write transaction, without a second table scan. */
private data class EntryWrite(val before: EntryRow?, val after: EntryRow)

private class Writer(private val dao: LedgerDao, private val actor: String) {
    private val now = System.currentTimeMillis()
    private fun stamp(value: Boolean, previous: Long?) = if (value) previous ?: now else null

    private fun audit(old: Audit?, deleted: Boolean = false) = Audit(
        old?.createdAt ?: now, old?.createdBy ?: actor, now, actor,
        Math.incrementExact(old?.revision ?: 0L), stamp(deleted, old?.deletedAt)
    )

    // Compare the proposed row before updating its audit columns. Unchanged children keep their revision.
    private suspend fun <T> save(
        old: T?, meta: Audit?, write: suspend (T) -> Unit, deleted: Boolean = false,
        row: (Audit) -> T
    ) {
        if (meta != null && (meta.deletedAt != null) == deleted && row(meta) == old) return
        write(row(audit(meta, deleted)))
    }

    suspend fun persist(previous: Snapshot?, p: Profile): List<EntryWrite> {
        val owner = previous?.row?.ownerId ?: actor
        dao.putProfile(ProfileRow(p.id, p.name.en, p.unit.name, owner, audit(previous?.row?.audit, p.deleted), p.unit.scale))
        val accounts = previous?.accounts.orEmpty().associateBy { it.id }
        for (a in p.accounts) {
            val old = accounts[a.id]
            save(old, old?.audit, dao::putAccount) {
                AccountRow(a.id, p.id, a.name.en, a.opening, a.unit.name, stamp(a.archived, old?.archivedAt), it, a.unit.scale)
            }
        }
        val members = previous?.members.orEmpty().associateBy { it.id }
        for (m in p.members) {
            val old = members[m.id]
            save(old, old?.audit, dao::putMember) {
                MemberRow(m.id, p.id, m.name.en, m.name.ru, if (m.owner) owner else old?.identityId,
                    stamp(m.archived, old?.archivedAt), it)
            }
        }
        val categories = previous?.categories.orEmpty().associateBy { it.id }
        for (c in p.categories.sortedBy { it.parentId != null }) {
            val old = categories[c.id]
            save(old, old?.audit, dao::putCategory) {
                CategoryRow(c.id, p.id, c.name.en, c.name.ru, c.kind.name, c.parentId, c.icon.name,
                    c.tint.name, stamp(c.archived, old?.archivedAt), it)
            }
        }
        val plans = previous?.plans.orEmpty().associateBy { it.id }
        for (plan in p.plans) {
            val old = plans[plan.id]
            save(old, old?.audit, dao::putPlan) {
                PlanRow(plan.id, p.id, plan.seriesId, plan.categoryId, plan.amount, plan.unit.name, plan.unit.scale,
                    plan.period.name, plan.start.toEpochDay(), plan.end.toEpochDay(), plan.repeating, plan.rollover,
                    plan.revision, it)
            }
        }
        val schedules = previous?.schedules.orEmpty().associateBy { it.id }
        for (s in p.schedules) {
            val old = schedules[s.id]
            if (s.revision == old?.audit?.revision) continue
            val e = s.template
            val meta = audit(old?.audit, s.deleted)
            check(meta.revision == s.revision)
            dao.putSchedule(ScheduleRow(s.id, p.id, e.kind.name, e.amount, e.unit.name, e.unit.scale,
                e.category.id, e.accountId, e.memberId, e.date.toEpochDay(), e.time.toNanoOfDay(),
                e.zone, e.note.en, Quote.encode(e.quotes), s.frequency.name, s.interval,
                s.weekdays.sorted().joinToString(","), s.monthDays.sorted().joinToString(","),
                s.end?.toEpochDay(), s.count, s.paused, s.effective.toEpochDay(), meta))
        }
        val skips = previous?.skips.orEmpty().mapTo(hashSetOf()) { it.id }
        for (skip in p.skips) if (skip.id !in skips) {
            dao.putSkip(SkipRow(skip.id, p.id, skip.scheduleId, skip.date.toEpochDay(), audit(null)))
        }
        val writes = mutableListOf<EntryWrite>()
        val entries = previous?.entries.orEmpty().associateBy { it.id }
        for ((deleted, list) in listOf(false to p.entries, true to p.trash)) {
            for (e in list) {
                val old = entries[e.id]
                if (old?.audit?.revision == e.revision) continue
                check((old?.audit?.revision ?: 0L) + 1 == e.revision)
                val row = EntryRow(e.id, p.id, e.kind.name, e.amount, e.unit.name,
                    e.category.id.takeUnless { e.kind == Kind.TRANSFER }, e.accountId, e.toAccountId, e.memberId,
                    e.date.toEpochDay(), e.time.toNanoOfDay(), e.zone, e.note.en, audit(old?.audit, deleted),
                    e.unit.scale, Quote.encode(e.quotes), e.scheduleId, e.scheduledDate?.toEpochDay())
                if (old == null) dao.insertEntry(row) else dao.putEntry(row)
                writes.add(EntryWrite(old, row))
            }
        }
        val budgets = previous?.budgets.orEmpty().associateBy { it.categoryId }
        val favorites = previous?.favorites.orEmpty().associateBy { it.categoryId }
        val positions = p.favorites.mapIndexed { i, c -> c.id to i }.toMap()
        for (c in p.categories) {
            val budget = budgets[c.id]
            val limit = p.budgets[c]
            if (limit != null || budget != null && budget.audit.deletedAt == null) {
                save(budget, budget?.audit, dao::putBudget, limit == null) {
                    if (limit == null) requireNotNull(budget).copy(audit = it)
                    else BudgetRow(budget?.id ?: newId(), p.id, c.id, limit, p.budgetUnit(c).name,
                        it, p.budgetUnit(c).scale)
                }
            }
            val star = favorites[c.id]
            val index = positions[c.id]
            if (index != null || star != null && star.audit.deletedAt == null) {
                save(star, star?.audit, dao::putFavorite, index == null) {
                    FavoriteRow(star?.id ?: newId(), p.id, c.id, index ?: requireNotNull(star).position, it)
                }
            }
        }
        return writes
    }
}
