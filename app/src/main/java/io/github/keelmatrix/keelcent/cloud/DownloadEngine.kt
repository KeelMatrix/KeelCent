package io.github.keelmatrix.keelcent.cloud

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.storage.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val PAGE_SIZE = 250

/** Install the journal and consume its checkpoint in the same transaction as the validated ledger. */
internal class Incoming(
    val head: Head, val snapshot: Snapshot,
    private val events: List<LedgerEvent> = emptyList(), private val stage: Download? = null,
    val acceptedStamps: String? = null
) {
    suspend fun publishHistory(db: KeelDatabase) {
        if (stage == null) {
            events.forEach { db.journal().add(it) }
            return
        }
        val dao = db.downloads()
        check(dao.get(stage.uid, stage.profileId) == stage)
        dao.activateEvents(stage.uid, stage.profileId)
    }

    // Some resolutions include a new remote posting and a locally rebased edit.
    // Publish server receipts before rebasing, but verify references after installing both.
    suspend fun finish(db: KeelDatabase) {
        if (stage == null) return
        val dao = db.downloads()
        check(!dao.orphan(stage.uid, stage.profileId))
        dao.discard(stage.uid, stage.profileId)
    }
}

/** An unlinked first download has no profile row. No ledger or journal observer reads staging. */
internal class DownloadEngine(
    private val db: KeelDatabase, private val uid: String, private val remote: PagedRemote,
    private val active: () -> Boolean
) {
    private val dao = db.downloads()

    private suspend fun guard() {
        currentCoroutineContext().ensureActive()
        check(active())
    }

    private fun authorize(id: String, head: Head) {
        check(head.generation > 0 && head.count in 1 until INITIAL_UPLOAD_COUNT && head.member == remote.member)
        head.member?.let {
            check(it.uid == uid && it.profile == id && it.active && Right.VIEW in it.rights)
        }
    }

    suspend fun fetch(id: String, head: Head, binding: Binding?, local: Snapshot?): Incoming {
        authorize(id, head)
        val owner = head.member?.owner ?: uid
        val grant = head.member?.changed ?: 0L
        val base = local?.let { base(it, checkNotNull(binding)) }
        val since = if (base == null) 0L else checkNotNull(binding).generation
        val historySince = binding?.historyCursor ?: 0L
        var state = db.withTransaction {
            guard()
            val saved = dao.get(uid, id)
            if (saved != null && saved.owner == owner && saved.grantVersion == grant &&
                (saved.since == since || saved.since == 0L) && saved.historySince == historySince) {
                if (saved.target == head.generation) check(saved.operation == head.operation && saved.expected == head.count)
                saved
            } else {
                if (saved != null) dao.discard(uid, id)
                Download(uid, id, owner, grant, since, historySince, head.generation, head.operation, head.count)
                    .also { dao.put(it) }
            }
        }
        // A row edited while paging moves above the frozen generation. Finish the existing
        // ranges first, then overlay only the newer generations, including tombstones.
        while (true) {
            val target = Head(state.target, state.operation, state.expected, head.member)
            while (!state.rowsDone) state = rows(state, target)
            while (!state.eventsDone) state = events(state)
            guard()
            val current = checkNotNull(remote.head(id))
            authorize(id, current)
            check(current.generation >= state.target)
            if (current.generation == state.target) {
                check(current == target)
                val source = if (state.since == 0L) Base() else checkNotNull(base)
                val stamps = if (state.since > 0) checkNotNull(binding).baseline().toMutableMap() else null
                val result = assemble(id, state, source, stamps)
                guard()
                return Incoming(current, result, stage = state,
                    acceptedStamps = stamps?.takeIf { it.size == state.expected }?.encoded())
            }
            state = update(state) {
                state.copy(target = current.generation, operation = current.operation, expected = current.count,
                    rowAfter = state.target, rowKey = "", eventAfter = state.target, eventKey = "",
                    rowsDone = false, eventsDone = false)
            }
        }
    }

    private suspend fun update(previous: Download, change: suspend () -> Download): Download = db.withTransaction {
        guard()
        check(dao.get(uid, previous.profileId) == previous)
        change().also { dao.put(it); guard() }
    }

    private fun verify(after: Cursor?, next: Cursor?, last: String?, lower: Long, target: Long) {
        if (next == null) return
        check(next.key == last && next.key.isNotEmpty() && next.generation > lower && next.generation <= target)
        check(after == null || next.generation > after.generation ||
            next.generation == after.generation && next.key > after.key)
    }

    private suspend fun rows(s: Download, target: Head): Download {
        guard()
        val after = s.rowKey.takeIf { it.isNotEmpty() }?.let { Cursor(s.rowAfter, it) }
        val lower = if (after == null) s.rowAfter else s.since
        val page = remote.rowPage(s.profileId, target, lower, after, PAGE_SIZE)
        val next = page.next
        check(page.items.size <= PAGE_SIZE)
        verify(after, next, page.items.keys.lastOrNull(), lower, s.target)
        val rows = page.items.map { (key, value) ->
            require(key.isNotBlank() && (value.isEmpty() || value["id"] == key.substringAfter('_')))
            DownloadRow(uid, s.profileId, key, value.json())
        }
        return update(s) {
            dao.putRows(rows)
            s.copy(rowAfter = next?.generation ?: s.target, rowKey = next?.key.orEmpty(),
                rows = dao.count(uid, s.profileId), rowsDone = next == null)
        }
    }

    private suspend fun events(s: Download): Download {
        guard()
        val after = s.eventKey.takeIf { it.isNotEmpty() }?.let { Cursor(s.eventAfter, it) }
        val lower = if (after == null) s.eventAfter else s.historySince
        val page = remote.eventPage(s.profileId, lower, s.target, after, PAGE_SIZE)
        val next = page.next
        check(page.items.size <= PAGE_SIZE)
        verify(after, next, page.items.lastOrNull()?.eventId, lower, s.target)
        val rows = page.items.map { event ->
            require(event.profileId == s.profileId && event.generation > lower && event.generation <= s.target)
            require(event.actor.isNotBlank() && event.eventId.endsWith("_" + event.entryId))
            fun validate(payload: String) {
                val row = payload.fields()
                require(row["id"] == event.entryId && row["profileId"] == s.profileId)
            }
            validate(event.afterJson)
            event.beforeJson?.let(::validate)
            DownloadEvent(uid, s.profileId, event.eventId, event.entryId, event.actor, event.label,
                event.at, event.beforeJson, event.afterJson, event.generation)
        }
        return update(s) {
            dao.putEvents(rows)
            s.copy(eventAfter = next?.generation ?: s.target, eventKey = next?.key.orEmpty(),
                events = Math.addExact(s.events, rows.size), eventsDone = next == null)
        }
    }

    // Reconstruct the accepted base for ordinary offline posting edits from the first
    // queued before-image. A metadata conflict without an exact base requires a full pull.
    private class Base(
        val metadata: MutableMap<String, Fields> = linkedMapOf(),
        val entries: MutableMap<String, EntryRow> = linkedMapOf()
    )

    private suspend fun base(local: Snapshot, binding: Binding): Base? {
        if (binding.generation == 0L) return null
        val metadata = local.records(includeEntries = false).toMutableMap()
        metadata.remove("profiles_" + binding.profileId) // Every generation writes the profile.
        if (local.row.audit.revision == binding.acknowledged)
            return Base(metadata, local.entries.associateByTo(linkedMapOf()) { it.id })
        val baseline = binding.baseline()
        metadata.keys.retainAll(baseline.keys)
        if (metadata.any { (key, fields) -> fields.modifiedSince(baseline[key]) }) return null
        val pending = mutableMapOf<String, LedgerEvent>()
        for (event in db.journal().pending(binding.profileId)) pending.putIfAbsent(event.entryId, event)
        val entries = linkedMapOf<String, EntryRow>()
        for (row in local.entries) {
            val fingerprint = baseline["entries_" + row.id] ?: continue
            val original = pending[row.id]?.beforeJson?.fields()?.entryRow() ?: row
            if (original.fields().modifiedSince(fingerprint)) return null
            entries[row.id] = original
        }
        return if (entries.size + metadata.size + 1 == baseline.size) Base(metadata, entries) else null
    }

    // Materialize typed entries one page at a time. Retaining tens of thousands of raw
    // Firestore maps and all journal payloads alongside the Room snapshot can exhaust RAM.
    private suspend fun assemble(
        id: String, progress: Download, base: Base, stamps: MutableMap<String, String>?
    ): Snapshot {
        var key = ""
        var seen = 0
        do {
            guard()
            val page = dao.page(uid, id, key, PAGE_SIZE)
            for (row in page) {
                key = row.rowKey
                val fields = row.payload.fields()
                if (stamps != null) {
                    if (fields.isEmpty()) stamps.remove(key) else stamps[key] = fields.fingerprint()
                }
                if (key.startsWith("entries_")) {
                    val entry = key.removePrefix("entries_")
                    if (fields.isEmpty()) base.entries.remove(entry) else {
                        val decoded = fields.entryRow()
                        require(decoded.profileId == id && decoded.id == entry && decoded.fields() == fields)
                        base.entries[entry] = decoded
                    }
                } else if (fields.isEmpty()) base.metadata.remove(key) else base.metadata[key] = fields
            }
            seen += page.size
        } while (page.size == PAGE_SIZE)
        require(seen == progress.rows && base.entries.size + base.metadata.size == progress.expected)
        return base.metadata.snapshot(id, base.entries.values.toList())
    }
}
