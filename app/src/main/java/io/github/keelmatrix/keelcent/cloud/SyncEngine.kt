package io.github.keelmatrix.keelcent.cloud

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.data.newId
import io.github.keelmatrix.keelcent.data.budgetPlanId
import io.github.keelmatrix.keelcent.data.occurrenceId
import java.time.LocalDate
import io.github.keelmatrix.keelcent.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PartialSync(val conflicts: List<Conflict>, cause: Exception) : Exception(cause)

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
                // One unavailable profile must not block other profiles.
                error = e
            }
        }
        if (error != null) {
            if (conflicts.isNotEmpty()) throw PartialSync(conflicts, error)
            throw error
        }
        conflicts
    }

    private suspend fun exchange(id: String, head: Head?): Conflict? {
        val current = db.withTransaction {
            val row = links.profile(id) ?: return@withTransaction null
            val binding = requireNotNull(links.binding(id))
            require(binding.uid == uid && binding.linked && binding.sharedOwner == remote.member?.owner)
            binding to dao.read(row)
        }
        if (current == null) {
            val server = requireNotNull(head)
            val incoming = download(id, server)
            val log = remote.events(id, 0, server.generation)
            db.withTransaction {
                check(active() && links.profile(id) == null)
                install(incoming)
                log.forEach { db.journal().add(it) }
                links.put(Binding(id, uid, true).withGrant(server.member).accepted(server, incoming))
            }
            return null
        }
        var (binding, snapshot) = current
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
            val server = if (dirty) download(id, head) else {
                val delta = remote.rows(id, head, binding.generation)
                val rows = (snapshot.records() + delta).filterValues { it.isNotEmpty() }
                require(rows.size == head.count)
                rows.snapshot(id)
            }
            val log = remote.events(id, binding.historyCursor, generation)
            val incoming = server.records()
            val merge = if (dirty) mergeRows(snapshot.records(), incoming, binding.baseline(), queued(id)) else null
            var conflicts = merge?.conflicting.orEmpty()
            val candidate = if (merge == null) server else try {
                merge.rows.snapshot(id)
            } catch (_: IllegalArgumentException) {
                // Cross-record incompatibilities (e.g. two archives of the last accounts)
                // must never replace the valid local ledger.
                conflicts = merge.rows.keys.filterTo(merge.conflicting.toMutableSet()) { merge.rows[it] != incoming[it] }
                null
            }
            db.withTransaction {
                requireUnchanged(binding, snapshot)
                if (conflicts.isNotEmpty() || candidate == null) {
                    if (binding.conflictAt != generation) links.put(binding.copy(conflictAt = generation))
                } else {
                    log.forEach { db.journal().add(it) }
                    merge?.retireConverged(id)
                    val applied = candidate.after(snapshot)
                    install(applied, snapshot)
                    val accepted = binding.accepted(head, server)
                    val outstanding = applied.records().fingerprints() != server.records().fingerprints() ||
                        db.journal().pending(id).isNotEmpty()
                    binding = accepted.copy(acknowledged = if (outstanding) 0 else applied.row.audit.revision)
                    links.put(binding)
                    snapshot = applied
                }
            }
            if (conflicts.isNotEmpty() || candidate == null) return Conflict(id, snapshot.domain(),
                server.domain(), generation, conflicts, binding.sharedOwner != null)
        }
        while (snapshot.row.audit.revision != binding.acknowledged) {
            binding = upload(binding, snapshot)
        }
        return null
    }

    private suspend fun download(id: String, head: Head): Snapshot {
        val full = remote.rows(id, head, 0).filterValues { it.isNotEmpty() }
        check(full.size == head.count)
        return full.snapshot(id)
    }

    private suspend fun upload(binding: Binding, snapshot: Snapshot): Binding {
        val id = binding.profileId
        val records = snapshot.records()
        val prior = binding.baseline()
        val changes = records.filter { (key, row) ->
            key.startsWith("profiles_") || row.modifiedSince(prior[key])
        }.toMutableMap()
        val pending = db.journal().pending(id)
        // Each intermediate offline edit is committed separately from the next edit to that
        // entry. Three receipts per transaction fit the rules' cross-document access budget.
        val generated = changes.values.any { it["scheduleId"] != null }
        val batchSize = if (generated) 2 else 3
        val take = if (remote.journaled) pending.distinctBy { it.entryId }.take(batchSize) else pending
        val partial = if (remote.journaled) {
            val selected = take.mapTo(mutableSetOf()) { "entries_${it.entryId}" }
            val keys = changes.keys.filter { it.startsWith("entries_") }
            selected.addAll(keys.filterNot { it in selected }.take(batchSize - selected.size))
            for (key in keys) if (key !in selected) changes.remove(key)
            take.forEach { changes["entries_${it.entryId}"] = it.afterJson.fields() }
            // A skip checks two other documents. Keep skip-only batches small and
            // reserve the entire access budget for receipts when posting transactions.
            val deferred = changes.keys.filter { it.startsWith("skips_") }
                .drop(if (selected.isEmpty()) 4 else 0)
            deferred.forEach(changes::remove)
            keys.any { it !in selected } || take.size != pending.size || deferred.isNotEmpty()
        } else false
        val stamps = prior + changes.fingerprints()
        val uploading = binding.copy(
            pendingToken = if (binding.pendingToken != null && binding.attemptedStamps == stamps.encoded())
                binding.pendingToken else newId(),
            attempted = if (partial) 0 else snapshot.row.audit.revision, attemptedStamps = stamps.encoded(),
            attemptedEvents = take.joinToString(",") { it.seq.toString() }
        )
        db.withTransaction {
            requireUnchanged(binding, snapshot)
            if (binding != uploading) links.put(uploading)
        }
        check(active())
        val next = remote.push(id, binding.generation, checkNotNull(uploading.pendingToken), stamps.size, changes)
        return acknowledge(uploading, next)
    }

    private suspend fun requireUnchanged(binding: Binding, snapshot: Snapshot) {
        check(active() && links.binding(binding.profileId) == binding)
        check(links.profile(binding.profileId)?.audit?.revision == snapshot.row.audit.revision)
    }

    private suspend fun queued(id: String): Set<String> =
        db.journal().pending(id).mapTo(mutableSetOf()) { "entries_${it.entryId}" }

    private suspend fun Merge.retireConverged(id: String) {
        for (key in converged) db.journal().supersede(id, key.removePrefix("entries_"))
    }

    private suspend fun acknowledge(binding: Binding, head: Head, received: List<LedgerEvent>? = null): Binding {
        val events = received ?: remote.events(binding.profileId, binding.historyCursor, head.generation)
        return db.withTransaction {
            check(active() && binding.uid == uid && binding == links.binding(binding.profileId))
            check(head.operation == binding.pendingToken && head.generation == binding.generation + 1)
            val receipts = binding.attemptedEvents.orEmpty().split(',').mapNotNull(String::toLongOrNull)
            if (remote.journaled) check(events.size >= receipts.size)
            receipts.chunked(500).forEach { db.journal().acknowledge(binding.profileId, it) }
            events.forEach { db.journal().add(it) }
            binding.copy(generation = head.generation, acknowledged = binding.attempted,
                stamps = binding.attemptedStamps, pendingToken = null, attempted = 0, attemptedStamps = "",
                attemptedEvents = null, historyCursor = head.generation,
                conflictAt = null, successAt = System.currentTimeMillis()).also { links.put(it) }
        }
    }

    private fun Binding.accepted(head: Head, snapshot: Snapshot) = copy(
        generation = head.generation, acknowledged = snapshot.row.audit.revision,
        stamps = snapshot.records().fingerprints().encoded(), pendingToken = null, attempted = 0,
        attemptedStamps = "", attemptedEvents = null, historyCursor = head.generation,
        successAt = System.currentTimeMillis(), conflictAt = null
    )

    suspend fun resolve(conflict: Conflict, keepLocal: Boolean) = writes.withLock {
        require(!keepLocal || !conflict.committedSlot)
        val id = conflict.profileId
        val head = requireNotNull(remote.heads()[id])
        check(active() && head.generation == conflict.generation)
        val server = download(id, head)
        val original = requireNotNull(links.binding(id))
        val events = remote.events(id, original.historyCursor, head.generation)
        db.withTransaction {
            check(original.uid == uid && !original.blocked && original.conflictAt == head.generation)
            val local = dao.read(requireNotNull(links.profile(id)))
            requireUnchanged(original, local)
            check(local.row.audit.revision == conflict.local.revision)
            val incoming = server.records()
            val merge = mergeRows(local.records(), incoming, original.baseline(), queued(id))
            merge.retireConverged(id)
            val combined = merge.rows.toMutableMap()
            events.forEach { db.journal().add(it) }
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
            val pending = applied.records().fingerprints() != incoming.fingerprints() ||
                db.journal().pending(id).isNotEmpty()
            links.put(original.accepted(head, server).copy(acknowledged = if (pending) 0 else applied.row.audit.revision))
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
        s.domain()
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
        s.entries.forEach { links.addEntry(it) }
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
                table == "profiles" && column == "name" -> "${row.name.take(25)} · ${id.take(8)}"
                table == "profiles" && column == "deletedAt" -> null
                else -> value
            }
        }
        "${table}_${data["id"]}" to data
    }
    return remapped.snapshot(id)
}
