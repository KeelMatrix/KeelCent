package io.github.keelmatrix.keelcent.cloud

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.DuplicateLedgerName
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.data.newId
import io.github.keelmatrix.keelcent.data.budgetPlanId
import io.github.keelmatrix.keelcent.data.occurrenceId
import io.github.keelmatrix.keelcent.data.textPrefix
import java.time.LocalDate
import io.github.keelmatrix.keelcent.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PartialSync(val conflicts: List<Conflict>, cause: Exception) : Exception(cause)
internal class AwaitingSource : Exception()
internal fun Throwable.awaitingSource(): Boolean =
    generateSequence(this) { it.cause }.take(8).any { it is AwaitingSource }

/** Each accepted generation is a single relational snapshot. Only changed records cross the wire. */
class SyncEngine(
    private val db: KeelDatabase,
    private val uid: String,
    private val remote: Remote,
    private val active: () -> Boolean = { true }
) {
    private val links = db.sync()
    private val dao = db.ledger()

    suspend fun link(profile: Profile) = writes.withLock {
        require(active() && !profile.deleted && remote.canCreate())
        db.withTransaction {
            check(active())
            val row = requireNotNull(links.profile(profile.id))
            val prior = links.binding(row.id)
            require(prior != null && prior.uid == uid && !prior.linked)
            require(row.audit.revision == profile.revision)
            links.put(Binding(row.id, uid, linked = true))
        }
    }

    suspend fun sync(): List<Conflict> = reconcile(remote.heads())

    suspend fun reconcile(heads: Map<String, Head>): List<Conflict> = writes.withLock {
        check(active())
        val local = links.observe(uid).first().filter {
            it.binding.sharedOwner == remote.member?.owner &&
                (remote.member == null || remote.member?.profile == it.binding.profileId)
        }.map { it.binding.profileId }
        val conflicts = mutableListOf<Conflict>()
        var error: Exception? = null
        for (id in (local + heads.keys).distinct()) {
            try {
                check(active())
                exchange(id, heads[id])?.let { conflicts += it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.isQuotaFailure()) throw PartialSync(conflicts, e)
                // One unavailable profile must not block other profiles.
                if (!e.awaitingSource() || error == null) error = e
            }
        }
        if (error != null) {
            if (conflicts.isNotEmpty()) throw PartialSync(conflicts, error)
            throw error
        }
        conflicts
    }

    private suspend fun exchange(id: String, offered: Head?): Conflict? {
        val current = db.withTransaction {
            val row = links.profile(id) ?: return@withTransaction null
            val progress = requireNotNull(links.metadata(id))
            require(progress.uid == uid && progress.linked && progress.sharedOwner == remote.member?.owner)
            if (offered != null && !progress.blocked && progress.pendingToken == null &&
                progress.generation == offered.generation && progress.acknowledged == row.audit.revision &&
                progress.withGrant(offered.member) == progress) return@withTransaction progress to null
            val binding = requireNotNull(links.binding(id))
            binding to dao.read(row)
        }
        if (current == null) {
            val server = requireNotNull(offered)
            if (server.count == INITIAL_UPLOAD_COUNT) throw AwaitingSource()
            val initial = receive(id, server)
            val incoming = initial.snapshot
            val accepted = Binding(id, uid, true).withGrant(initial.head.member).accepted(initial.head, incoming)
            db.withTransaction {
                check(active() && links.profile(id) == null)
                install(incoming)
                initial.publishHistory(db)
                initial.finish(db)
                links.put(accepted)
                check(active())
            }
            return null
        }
        var binding = current.first
        var snapshot = current.second ?: return null
        // A worker or listener may have fetched its header before waiting for the writer.
        // Check the server under the lock before replacing an unconfirmed operation token.
        val head = if (binding.pendingToken != null && (offered?.generation ?: 0L) <= binding.generation)
            remote.heads()[id] else offered
        val generation = head?.generation ?: 0L
        if (generation < binding.generation) return null
        if (head != null && head.member != null) {
            val updated = binding.withGrant(head.member)
            if (binding != updated) db.withTransaction {
                requireUnchanged(binding, snapshot)
                links.put(updated)
                binding = updated
            }
        }
        check(!binding.blocked)
        if (head != null && head.operation == binding.pendingToken && generation == binding.generation + 1) {
            binding = acknowledge(binding, head)
        }
        // Another writer may already have advanced the header after a lost response.
        // Only our immutable receipts can confirm that intermediate generation.
        if (remote.journaled && binding.pendingToken != null && generation > binding.generation + 1 &&
            !binding.attemptedEvents.isNullOrBlank()) {
            val token = checkNotNull(binding.pendingToken)
            val next = binding.generation + 1
            val receipts = remote.events(id, binding.historyCursor, next)
            val expected = binding.attemptedEvents.orEmpty().split(',').map(String::toLong).toSet()
            val sent = db.journal().pending(id).filter { it.seq in expected }
            if (sent.size == expected.size && sent.all { event ->
                    receipts.any { it.actor == uid && it.generation == next &&
                        it.eventId == "${token}_${event.entryId}" && it.afterJson.fields() == event.afterJson.fields() }
                }) {
                binding = acknowledge(binding, requireNotNull(head).copy(operation = token, generation = next), receipts)
            }
        }
        val dirty = snapshot.row.audit.revision != binding.acknowledged
        if (head != null && generation > binding.generation) {
            if (head.count == INITIAL_UPLOAD_COUNT) throw AwaitingSource()
            val received = receive(id, head, binding, snapshot)
            val latest = received.head
            val server = received.snapshot
            val incoming = if (dirty) server.records() else emptyMap()
            val merge = if (dirty) mergeRows(snapshot.records(), incoming, binding.baseline(), queued(id)) else null
            var conflicts = merge?.conflicting.orEmpty()
            var renameRequired = false
            val candidate = if (merge == null) server else try {
                merge.rows.snapshot(id)
            } catch (collision: DuplicateLedgerName) {
                // These are distinct IDs. Choosing a whole side would orphan references or
                // discard unrelated pending expenses. Retry after either name is corrected.
                renameRequired = true
                val ids = setOf(collision.firstId, collision.secondId)
                conflicts = merge.rows.keys.filterTo(mutableSetOf()) {
                    (it.startsWith("accounts_") || it.startsWith("members_") || it.startsWith("categories_")) &&
                        it.substringAfter('_') in ids
                }
                null
            } catch (_: IllegalArgumentException) {
                // Other incompatible rows must never replace the valid local ledger.
                conflicts = merge.rows.keys.filterTo(merge.conflicting.toMutableSet()) { merge.rows[it] != incoming[it] }
                null
            }
            val accepted = if (candidate != null && conflicts.isEmpty())
                binding.accepted(latest, server, received.acceptedStamps) else null
            db.withTransaction {
                requireUnchanged(binding, snapshot)
                if (conflicts.isNotEmpty() || candidate == null) {
                    if (binding.conflictAt != latest.generation) links.put(binding.copy(conflictAt = latest.generation))
                } else {
                    merge?.retireConverged(id)
                    val applied = candidate.after(snapshot)
                    install(applied, snapshot)
                    received.publishHistory(db)
                    received.finish(db)
                    val outstanding = dirty && (applied.records().fingerprints() != incoming.fingerprints() ||
                        db.journal().hasPending(id))
                    binding = checkNotNull(accepted).copy(acknowledged = if (outstanding) 0 else applied.row.audit.revision)
                    links.put(binding)
                    check(active())
                    snapshot = applied
                }
            }
            if (conflicts.isNotEmpty() || candidate == null) return Conflict(id, snapshot.domain(),
                server.domain(), latest.generation, conflicts, binding.sharedOwner != null, renameRequired)
        }
        if (snapshot.row.audit.revision != binding.acknowledged) {
            val plan = UploadPlan(binding, snapshot.records(), db.journal().pending(id), remote.journaled,
                snapshot.row.audit.revision, paged = remote is PagedRemote)
            do {
                binding = upload(binding, snapshot, plan)
            } while (snapshot.row.audit.revision != binding.acknowledged)
        }
        return null
    }

    private suspend fun receive(id: String, head: Head, binding: Binding? = null, local: Snapshot? = null): Incoming {
        if (remote is PagedRemote) return DownloadEngine(db, uid, remote, active).fetch(id, head, binding, local)
        val clean = local != null && binding != null && local.row.audit.revision == binding.acknowledged
        val delta = remote.rows(id, head, if (clean) checkNotNull(binding).generation else 0)
        val rows = (if (clean) checkNotNull(local).records() + delta else delta).filterValues { it.isNotEmpty() }
        require(rows.size == head.count)
        return Incoming(head, rows.snapshot(id), remote.events(id, binding?.historyCursor ?: 0L, head.generation))
    }

    private suspend fun upload(binding: Binding, snapshot: Snapshot, plan: UploadPlan): Binding {
        val id = binding.profileId
        val batch = plan.next()
        val sequences = batch.events.joinToString(",") { it.seq.toString() }
        val token = if (binding.pendingToken != null && binding.attemptedStamps == batch.delta &&
            binding.attemptedEvents == sequences) binding.pendingToken else newId()
        val uploading = binding.copy(pendingToken = token, attempted = batch.attemptedRevision,
            attemptedStamps = batch.delta, attemptedEvents = sequences)
        db.withTransaction {
            requireUnchanged(binding, snapshot)
            if (binding != uploading) links.beginAttempt(id, token, batch.attemptedRevision, batch.delta, sequences)
        }
        check(active())
        val next = if (batch.fresh && remote is PagedRemote)
            remote.pushFresh(id, binding.generation, token, batch.count, batch.changes)
        else remote.push(id, binding.generation, token, batch.count, batch.changes)
        return acknowledge(uploading, next, plan = plan)
    }

    private fun Binding.progress() = copy(stamps = "", attemptedStamps = "")

    private suspend fun requireUnchanged(binding: Binding, snapshot: Snapshot) {
        check(active() && links.metadata(binding.profileId) == binding.progress())
        check(links.profile(binding.profileId)?.audit?.revision == snapshot.row.audit.revision)
    }

    private suspend fun queued(id: String): Map<String, Long> {
        val first = mutableMapOf<String, Long>()
        for (event in db.journal().pending(id)) {
            val key = "entries_${event.entryId}"
            if (key !in first) first[key] = event.afterJson.fields().getValue("revision") as Long
        }
        return first
    }

    private suspend fun Merge.retireConverged(id: String) {
        for (key in converged) db.journal().supersede(id, key.removePrefix("entries_"))
    }

    // A count alone cannot prove that this operation committed the queued edits.
    private suspend fun acknowledge(
        binding: Binding, head: Head, received: List<LedgerEvent>? = null, plan: UploadPlan? = null
    ): Binding {
        val id = binding.profileId
        val events = received ?: remote.events(id, binding.historyCursor, head.generation)
        val receipts = binding.attemptedEvents.orEmpty().split(',').mapNotNull(String::toLongOrNull)
        val delta = binding.attemptedStamps.startsWith("+")
        if (remote.journaled) {
            val accepted = events.filter { it.generation == head.generation && it.actor == uid &&
                it.eventId == "${head.operation}_${it.entryId}" }.associateBy { it.entryId }
            if (delta) {
                val stamps = binding.copy(stamps = binding.attemptedStamps.drop(1)).baseline()
                for ((key, digest) in stamps) if (key.startsWith("entries_")) {
                    val receipt = checkNotNull(accepted[key.removePrefix("entries_")])
                    check(receipt.afterJson.fields().fingerprint() == digest)
                }
            }
            if (receipts.isNotEmpty()) {
                val selected = db.journal().attempted(id, receipts)
                check(selected.size == receipts.size && selected.all {
                    accepted[it.entryId]?.afterJson?.fields() == it.afterJson.fields()
                })
            }
        }
        val compact = when {
            !delta -> binding.attemptedStamps // Existing pending attempt from an older installation
            plan != null && binding.attempted > 0L -> plan.compact()
            else -> null
        }
        return db.withTransaction {
            check(active() && binding.uid == uid && binding.progress() == links.metadata(id))
            check(head.operation == binding.pendingToken && head.generation == binding.generation + 1)
            receipts.chunked(500).forEach { db.journal().acknowledge(id, it) }
            events.forEach { db.journal().add(it) }
            links.commitAttempt(id, head.generation, compact, System.currentTimeMillis())
            // During an uninterrupted upload, the plan already owns the current baseline.
            checkNotNull(if (plan == null) links.binding(id) else links.metadata(id))
        }
    }

    private fun Binding.accepted(head: Head, snapshot: Snapshot, updated: String? = null) = copy(
        generation = head.generation, acknowledged = snapshot.row.audit.revision,
        stamps = updated ?: buildString {
            append(snapshot.records(includeEntries = false).fingerprints().encoded())
            for (entry in snapshot.entries) {
                append("\nentries_").append(entry.id).append(':').append(entry.fields().fingerprint())
            }
        }, pendingToken = null, attempted = 0,
        attemptedStamps = "", attemptedEvents = null, historyCursor = head.generation,
        successAt = System.currentTimeMillis(), conflictAt = null
    )

    suspend fun resolve(conflict: Conflict, keepLocal: Boolean) = writes.withLock {
        require(!conflict.renameRequired)
        require(!keepLocal || !conflict.committedSlot)
        val id = conflict.profileId
        val head = requireNotNull(remote.heads()[id])
        check(active() && head.generation == conflict.generation)
        val original = requireNotNull(links.binding(id))
        check(original.uid == uid && !original.blocked && original.conflictAt == head.generation)
        val prior = db.withTransaction { dao.read(requireNotNull(links.profile(id))) }
        val received = receive(id, head, original, prior)
        check(received.head == head)
        val server = received.snapshot
        db.withTransaction {
            check(original.uid == uid && !original.blocked && original.conflictAt == head.generation)
            val local = dao.read(requireNotNull(links.profile(id)))
            requireUnchanged(original, local)
            check(local.row.audit.revision == conflict.local.revision)
            val incoming = server.records()
            val merge = mergeRows(local.records(), incoming, original.baseline(), queued(id))
            merge.retireConverged(id)
            val combined = merge.rows.toMutableMap()
            received.publishHistory(db)
            for (key in conflict.keys) {
                val old = incoming[key]
                if (key.startsWith("entries_")) db.journal().supersede(id, key.substringAfter('_'))
                if (!keepLocal) {
                    if (old == null) combined.remove(key) else combined[key] = old
                } else if (old != null && key in combined) {
                    val chosen = combined.getValue(key) + mapOf("createdAt" to old["createdAt"], "createdBy" to old["createdBy"])
                    combined[key] = if (key.startsWith("entries_") && remote.journaled)
                        rebase(id, old, chosen)
                    else chosen + ("revision" to Math.incrementExact(maxOf(old["revision"] as Long, chosen["revision"] as Long)))
                }
            }
            // Shared data must never become a private copy that bypasses later revocation.
            if (original.sharedOwner == null) {
                val backup = (if (keepLocal) server else local).fork()
                install(backup)
                links.put(Binding(backup.row.id, uid))
            }
            val applied = combined.snapshot(id).after(local)
            install(applied, local)
            received.finish(db)
            val pending = applied.records().fingerprints() != incoming.fingerprints() ||
                db.journal().pending(id).isNotEmpty()
            links.put(original.accepted(head, server).copy(acknowledged = if (pending) 0 else applied.row.audit.revision))
            check(active())
        }
    }

    private suspend fun rebase(id: String, old: Fields, chosen: Fields): Fields {
        var current = old
        val entry = chosen.getValue("id") as String
        suspend fun stage(fields: Fields) {
            val next = fields + mapOf("revision" to Math.incrementExact(maxOf(
                current["revision"] as Long, chosen["revision"] as Long)),
                "updatedBy" to chosen["updatedBy"], "updatedAt" to System.currentTimeMillis())
            db.journal().add(LedgerEvent(newId(), id, entry, uid, "", System.currentTimeMillis(),
                current.json(), next.json(), 0))
            current = next
        }
        if (current["deletedAt"] != null) stage(current + ("deletedAt" to null))
        val activeVersion = chosen + ("deletedAt" to null)
        if (activeVersion.content() != current.content()) stage(activeVersion)
        if (chosen["deletedAt"] != null) stage(chosen)
        return current
    }

    private fun Snapshot.after(previous: Snapshot): Snapshot {
        if (row.audit.revision > previous.row.audit.revision) return this
        val audit = row.audit.copy(revision = Math.incrementExact(previous.row.audit.revision))
        return Snapshot(row.copy(audit = audit), accounts, members, categories, entries, budgets, favorites, plans, schedules, skips)
    }

    /** Full replacement occurs inside Room after validation and revision checks. Never upsert a foreign ID. */
    private suspend fun install(s: Snapshot, previous: Snapshot? = null) {
        val id = s.row.id
        check(active())
        if (previous == null) check(links.profile(id) == null)
        // All candidates passed Records.snapshot() validation before the transaction.
        // Most remote updates change only postings. The validated prior snapshot belongs
        // to this profile and its revision was rechecked in this same Room transaction.
        if (previous != null && s.accounts == previous.accounts && s.members == previous.members &&
            s.categories == previous.categories && s.favorites == previous.favorites &&
            s.budgets == previous.budgets && s.plans == previous.plans && s.schedules == previous.schedules &&
            s.skips == previous.skips) {
            val prior = previous.entries.associateBy { it.id }
            if (s.entries.count { it.id in prior } == prior.size) {
                dao.putProfile(s.row)
                for (row in s.entries) {
                    val old = prior[row.id]
                    // An insert must still fail on a collision with a different profile.
                    if (old == null) links.addEntry(row)
                    else if (old != row) dao.putEntry(row)
                }
                check(active())
                return
            }
        }
        for (identity in (s.members.mapNotNull { it.identityId } + s.row.ownerId).distinct()) {
            dao.ensureIdentity(IdentityRow(identity, null, s.row.audit.copy(deletedAt = null)))
        }
        dao.putProfile(s.row)
        if (previous != null) {
            dao.resetSkip(id)
            dao.resetSchedule(id)
            dao.resetPlan(id)
            links.resetEntry(id)
            links.resetFavorite(id)
            links.resetBudget(id)
            links.resetCategory(id)
            links.resetAccount(id)
            links.resetMember(id)
        }
        s.accounts.forEach { links.addAccount(it) }
        s.members.forEach { links.addMember(it) }
        s.categories.sortedBy { it.parentId != null }.forEach { links.addCategory(it) }
        s.plans.forEach { dao.addPlan(it) }
        s.schedules.forEach { dao.addSchedule(it) }
        s.skips.forEach { dao.addSkip(it) }
        s.entries.chunked(500).forEach { db.restores().addEntries(it) }
        s.budgets.forEach { links.addBudget(it) }
        s.favorites.forEach { links.addFavorite(it) }
        dao.read(s.row).domain()
        check(active())
    }

    companion object {
        private val writes = Mutex()
    }
}

private fun Snapshot.fork(): Snapshot {
    val records = records()
    val keys = records.values.associate { it.getValue("id") as String to newId() }.toMutableMap()
    for (plan in plans.sortedBy { it.version }) {
        val series = keys.getValue(plan.seriesId)
        keys[plan.id] = budgetPlanId(series, plan.version, plan.seriesId == plan.categoryId)
    }
    for (entry in entries) if (entry.scheduleId != null) {
        keys[entry.id] = occurrenceId(keys.getValue(entry.scheduleId), LocalDate.ofEpochDay(checkNotNull(entry.scheduledDay)))
    }
    for (skip in skips) {
        keys[skip.id] = occurrenceId(keys.getValue(skip.scheduleId), LocalDate.ofEpochDay(skip.localDay))
    }
    val id = keys.getValue(row.id)
    val refs = setOf("id", "scheduleId", "seriesId", "profileId", "parentId", "accountId", "payerId", "toAccountId", "categoryId")
    val remapped = records.entries.associate { (key, fields) ->
        val table = key.substringBefore('_')
        val data = fields.mapValues { (column, value) ->
            when {
                column in refs && value != null -> keys.getValue(value as String)
                table == "schedules" && column == "paused" -> true
                table == "profiles" && column == "name" -> "${row.name.textPrefix(25)} · ${id.take(8)}"
                table == "profiles" && column == "deletedAt" -> null
                else -> value
            }
        }
        "${table}_${data["id"]}" to data
    }
    return remapped.snapshot(id)
}
