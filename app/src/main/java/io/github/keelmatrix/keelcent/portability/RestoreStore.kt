package io.github.keelmatrix.keelcent.portability

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.cloud.fields
import io.github.keelmatrix.keelcent.data.budgetPlanId
import io.github.keelmatrix.keelcent.data.newId
import io.github.keelmatrix.keelcent.data.occurrenceId
import io.github.keelmatrix.keelcent.storage.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.LocalDate

internal class DuplicateBackup : IllegalStateException()
internal class RestoreNameTaken : IllegalArgumentException()

/** Operates on the primary database only, never on a participating member's shared cache. */
internal class RestoreStore(private val db: KeelDatabase, private val uid: String?) {
    private val imports = db.restores()

    suspend fun duplicate(archive: Archive): Boolean = imports.duplicate(uid, archive.fingerprint)

    /** A different version or the source itself may coexist after explicit confirmation. */
    suspend fun priorVersion(archive: Archive): Boolean {
        val id = archive.snapshot.row.id
        return imports.knownSource(uid, id, sourceHash(id))
    }

    suspend fun restore(archive: Archive, name: String, active: () -> Boolean = { true }): String {
        val context = currentCoroutineContext()
        fun guard() {
            context.ensureActive()
            check(active()) { "Restoring workspace changed" }
        }
        guard()
        val title = name.trim()
        require(title.isNotEmpty() && title.length <= 36)
        require(archive.snapshot.row.audit.deletedAt == null && archive.fingerprint.isNotBlank())
        val ids = Remap()
        val copy = withContext(Dispatchers.Default) {
            ids.prepare(archive.snapshot, title, ::guard).also { it.domain() }
        }
        val id = copy.row.id
        return db.withTransaction {
            guard()
            if (duplicate(archive)) throw DuplicateBackup()
            if (db.sync().visible(uid).any { it.name.equals(title, ignoreCase = true) }) throw RestoreNameTaken()
            val dao = db.ledger()
            val links = db.sync()
            // These are new inert local identities. No imported actor acquires a login or grant.
            val identities = copy.members.mapNotNull { it.identityId }.toSet() + copy.row.ownerId
            for (identity in identities) dao.insertIdentity(IdentityRow(identity, null, copy.row.audit))
            imports.addProfile(copy.row)
            if (uid != null) links.put(Binding(id, uid))
            copy.accounts.forEach { links.addAccount(it) }
            copy.members.forEach { links.addMember(it) }
            copy.categories.sortedBy { it.parentId != null }.forEach { links.addCategory(it) }
            copy.budgets.forEach { links.addBudget(it) }
            copy.favorites.forEach { links.addFavorite(it) }
            copy.plans.forEach { dao.addPlan(it) }
            copy.schedules.forEach { dao.addSchedule(it) }
            copy.skips.forEach { dao.addSkip(it) }
            // The codec already checked every monetary field and reference. Only keys change
            // here. Retain one key map, never a second full copy of the entries or journal.
            for (rows in archive.snapshot.entries.asSequence().chunked(256)) {
                guard()
                imports.addEntries(rows.map(ids::entry))
            }
            for (events in archive.events.asSequence().chunked(128)) {
                guard()
                imports.addEvents(events.map { ids.event(it) })
            }
            imports.confirm(RestoreReceipt(id, sourceHash(archive.snapshot.row.id), archive.fingerprint))
            guard()
            id
        }
    }

    private fun sourceHash(id: String) = MessageDigest.getInstance("SHA-256")
        .digest(id.toByteArray(Charsets.UTF_8)).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

/** Separate namespaces avoid accidental links even if two source tables happened to use the same UUID. */
private class Remap {
    private val profileId = newId()
    private val actors = mutableMapOf<String, String>()
    private val accounts = mutableMapOf<String, String>()
    private val payers = mutableMapOf<String, String>()
    private val categories = mutableMapOf<String, String>()
    private val schedules = mutableMapOf<String, String>()
    private val entries = HashMap<String, String>()
    private val series = mutableMapOf<String, String>()

    private fun actor(id: String) = actors.getOrPut(id) { newId() }
    private fun Audit.rekey() = copy(createdBy = actor(createdBy), updatedBy = actor(updatedBy))
    private fun occurrence(schedule: String, day: Long) = occurrenceId(schedule, LocalDate.ofEpochDay(day))

    fun prepare(source: Snapshot, name: String, guard: () -> Unit): Snapshot {
        source.accounts.forEach { accounts[it.id] = newId() }
        source.members.forEach { payers[it.id] = newId() }
        source.categories.forEach { categories[it.id] = newId() }
        source.schedules.forEach { schedules[it.id] = newId() }
        source.entries.forEachIndexed { index, row ->
            if (index % 256 == 0) guard()
            val schedule = row.scheduleId?.let(schedules::getValue)
            // Use the nominal slot, even when a posted entry was edited, moved or trashed.
            val id = if (schedule == null) newId() else occurrence(schedule, checkNotNull(row.scheduledDay))
            require(entries.put(row.id, id) == null)
        }
        return Snapshot(
            source.row.copy(id = profileId, name = name, ownerId = actor(source.row.ownerId),
                audit = source.row.audit.rekey()),
            source.accounts.map { it.copy(id = accounts.getValue(it.id), profileId = profileId, audit = it.audit.rekey()) },
            source.members.map { it.copy(id = payers.getValue(it.id), profileId = profileId,
                identityId = it.identityId?.let(::actor), audit = it.audit.rekey()) },
            source.categories.map { it.copy(id = categories.getValue(it.id), profileId = profileId,
                parentId = it.parentId?.let(categories::getValue), audit = it.audit.rekey()) },
            emptyList(),
            source.budgets.map { it.copy(id = newId(), profileId = profileId,
                categoryId = categories.getValue(it.categoryId), audit = it.audit.rekey()) },
            source.favorites.map { it.copy(id = newId(), profileId = profileId,
                categoryId = categories.getValue(it.categoryId), audit = it.audit.rekey()) },
            source.plans.map { p ->
                val legacy = p.seriesId == p.categoryId
                val key = if (legacy) categories.getValue(p.seriesId) else series.getOrPut(p.seriesId) { newId() }
                p.copy(id = budgetPlanId(key, p.version, legacy), profileId = profileId, seriesId = key,
                    categoryId = p.categoryId?.let(categories::getValue), audit = p.audit.rekey())
            },
            source.schedules.map { it.copy(id = schedules.getValue(it.id), profileId = profileId,
                categoryId = categories.getValue(it.categoryId), accountId = accounts.getValue(it.accountId),
                payerId = payers.getValue(it.payerId), audit = it.audit.rekey()) },
            source.skips.map {
                val schedule = schedules.getValue(it.scheduleId)
                it.copy(id = occurrence(schedule, it.localDay), profileId = profileId, scheduleId = schedule,
                    audit = it.audit.rekey())
            }
        )
    }

    fun entry(row: EntryRow) = row.copy(
        id = entries.getValue(row.id), profileId = profileId, categoryId = row.categoryId?.let(categories::getValue),
        accountId = accounts.getValue(row.accountId), toAccountId = row.toAccountId?.let(accounts::getValue),
        payerId = payers.getValue(row.payerId), scheduleId = row.scheduleId?.let(schedules::getValue),
        audit = row.audit.rekey()
    )

    fun event(old: LedgerEvent): LedgerEvent {
        require(old.generation != -2L)
        fun payload(raw: String) = entry(raw.fields().entry()).fields().json()
        return old.copy(eventId = newId(), profileId = profileId, entryId = entries.getValue(old.entryId), actor = actor(old.actor),
            beforeJson = old.beforeJson?.let(::payload), afterJson = payload(old.afterJson), generation = -1L, seq = 0L)
    }
}
