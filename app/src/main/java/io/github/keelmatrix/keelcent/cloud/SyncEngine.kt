package io.github.keelmatrix.keelcent.cloud

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.data.newId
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
        require(active() && !profile.deleted && remote.admin())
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
        val local = links.observe(uid).first().map { it.binding.profileId }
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
            val row = links.profile(id)
            val binding = links.binding(id)
            if (row == null) null else {
                require(binding != null && binding.uid == uid && binding.linked)
                binding to dao.read(row)
            }
        }
        if (current == null) {
            val server = requireNotNull(head)
            val full = remote.rows(id, server, 0).filterValues { it.isNotEmpty() }
            require(full.size == server.count)
            val incoming = full.snapshot(id)
            db.withTransaction {
                check(active() && links.profile(id) == null)
                install(incoming)
                links.put(Binding(id, uid, true).accepted(server, incoming))
            }
            return null
        }
        var (binding, snapshot) = current
        val generation = head?.generation ?: 0L
        if (generation < binding.generation) return null // late listener callback
        if (head != null && head.operation == binding.pendingToken && generation == binding.generation + 1) {
            // The previous commit reached the server but its acknowledgement did not reach Room.
            binding = acknowledge(binding, head)
        }
        val dirty = snapshot.row.audit.revision != binding.acknowledged
        if (head != null && generation > binding.generation) {
            val delta = remote.rows(id, head, if (dirty) 0 else binding.generation)
            val remoteRows = if (dirty) delta else snapshot.records() + delta
            val latest = remoteRows.filterValues { it.isNotEmpty() }
            check(latest.size == head.count)
            val incoming = latest.snapshot(id)
            db.withTransaction {
                requireUnchanged(binding, snapshot)
                if (dirty) {
                    if (binding.conflictAt != generation) links.put(binding.copy(conflictAt = generation))
                } else {
                    val applied = incoming.after(snapshot)
                    install(applied, snapshot)
                    links.put(binding.accepted(head, applied))
                }
            }
            if (dirty) return Conflict(id, snapshot.domain(), incoming.domain(), generation)
        } else if (dirty) {
            val records = snapshot.records()
            val stamps = records.stamps()
            val prior = binding.stamps.lines().filter(String::isNotEmpty).associate {
                it.substringBefore(':') to it.substringAfter(':')
            }
            val changes = records.filter { (key, row) ->
                key.startsWith("profiles_") || prior[key] != row.stamp()
            } + (prior.keys - records.keys).associateWith { emptyMap<String, Any?>() }
            val uploading = binding.copy(
                pendingToken = if (binding.attempted == snapshot.row.audit.revision)
                    binding.pendingToken ?: newId() else newId(),
                attempted = snapshot.row.audit.revision, attemptedStamps = stamps
            )
            db.withTransaction {
                requireUnchanged(binding, snapshot)
                if (binding != uploading) links.put(uploading)
            }
            check(active())
            val next = remote.push(id, generation, checkNotNull(uploading.pendingToken), records.size, changes)
            acknowledge(uploading, next)
        }
        return null
    }

    private suspend fun requireUnchanged(binding: Binding, snapshot: Snapshot) {
        check(active() && links.binding(binding.profileId) == binding)
        check(links.profile(binding.profileId)?.audit?.revision == snapshot.row.audit.revision)
    }

    private suspend fun acknowledge(binding: Binding, head: Head): Binding = db.withTransaction {
        check(binding.uid == uid && binding == links.binding(binding.profileId))
        check(head.operation == binding.pendingToken && head.generation == binding.generation + 1)
        binding.copy(generation = head.generation, acknowledged = binding.attempted,
            stamps = binding.attemptedStamps, pendingToken = null, attempted = 0, attemptedStamps = "",
            conflictAt = null, successAt = System.currentTimeMillis()).also { links.put(it) }
    }

    private fun Binding.accepted(head: Head, snapshot: Snapshot) = copy(
        generation = head.generation, acknowledged = snapshot.row.audit.revision,
        stamps = snapshot.records().stamps(), pendingToken = null, attempted = 0,
        attemptedStamps = "", successAt = System.currentTimeMillis(), conflictAt = null
    )

    suspend fun resolve(conflict: Conflict, keepLocal: Boolean) = writes.withLock {
        val id = conflict.profileId
        val head = requireNotNull(remote.heads()[id])
        check(active() && head.generation == conflict.generation)
        val records = remote.rows(id, head, 0).filterValues { it.isNotEmpty() }
        check(records.size == head.count)
        val server = records.snapshot(id)
        db.withTransaction {
            val binding = requireNotNull(links.binding(id))
            check(binding.uid == uid && binding.conflictAt == head.generation)
            val local = dao.read(requireNotNull(links.profile(id)))
            requireUnchanged(binding, local)
            check(local.row.audit.revision == conflict.local.revision)
            // Always retain the other version in the same user's private offline space.
            val backup = (if (keepLocal) server else local).fork()
            install(backup)
            links.put(Binding(backup.row.id, uid))
            if (keepLocal) {
                links.put(binding.accepted(head, server).copy(acknowledged = 0, successAt = binding.successAt,
                    stamps = records.keys.joinToString("\n") { "$it:rewrite" }))
            } else {
                val applied = server.after(local)
                install(applied, local)
                links.put(binding.accepted(head, applied))
            }
        }
    }

    private fun Snapshot.after(previous: Snapshot): Snapshot {
        if (row.audit.revision > previous.row.audit.revision) return this
        val audit = row.audit.copy(revision = Math.incrementExact(previous.row.audit.revision))
        return Snapshot(row.copy(audit = audit), accounts, members, categories, entries, budgets, favorites)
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

private fun Fields.stamp() = "${getValue("revision")},${getValue("updatedAt")}"
private fun Records.stamps() = entries.joinToString("\n") { (key, row) -> "$key:${row.stamp()}" }

private fun Snapshot.fork(): Snapshot {
    val records = records()
    val keys = records.values.associate { it.getValue("id") as String to newId() }
    val id = keys.getValue(row.id)
    val refs = setOf("id", "profileId", "parentId", "accountId", "payerId", "toAccountId", "categoryId")
    val remapped = records.entries.associate { (key, fields) ->
        val table = key.substringBefore('_')
        val data = fields.mapValues { (column, value) ->
            when {
                column in refs && value != null -> keys.getValue(value as String)
                table == "profiles" && column == "name" -> "${row.name.take(25)} · ${id.take(8)}"
                table == "profiles" && column == "deletedAt" -> null
                else -> value
            }
        }
        "${table}_${data["id"]}" to data
    }
    return remapped.snapshot(id)
}
