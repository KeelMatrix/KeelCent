package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.storage.Binding
import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.storage.fields

// Positive reserved count on initial owner uploads. Old readers reject the incomplete
// count. New readers can wait for the last generation without fetching partial rows.
internal const val INITIAL_UPLOAD_COUNT = Int.MAX_VALUE

internal data class UploadBatch(
    val changes: Records,
    val events: List<LedgerEvent>,
    val count: Int,
    val attemptedRevision: Long,
    val delta: String,
    val fresh: Boolean
)

/** Prepare one immutable revision once. Firestore's rules limit distinct receipts per commit.
 * Preserve per-entry ordering even for an edit followed by deletion, restoration or a revert. */
internal class UploadPlan(
    binding: Binding, private val records: Records, pending: List<LedgerEvent>,
    private val journaled: Boolean, private val revision: Long, private val paged: Boolean = false
) {
    private val header = "profiles_${binding.profileId}"
    private val baseline = binding.baseline().toMutableMap()
    private val metadata = ArrayDeque<String>()
    private val skips = ArrayDeque<String>()
    private val entries = ArrayDeque<String>()
    private val queues = linkedMapOf<String, ArrayDeque<LedgerEvent>>()
    private val privateEvents = if (journaled) emptyList() else pending
    private var first = binding.generation == 0L
    private val initial = binding.generation == 0L || binding.acknowledged == INCOMPLETE

    init {
        if (journaled) for (event in pending) {
            val key = "entries_${event.entryId}"
            require(key in records)
            queues.getOrPut(key) { ArrayDeque() }.addLast(event)
        }
        for ((key, fields) in records) {
            if (key == header || key in queues || !fields.modifiedSince(baseline[key])) continue
            when {
                key.startsWith("entries_") -> entries.add(key)
                key.startsWith("skips_") -> skips.add(key)
                else -> metadata.add(key)
            }
        }
        // Existing profiles must remain readable if a contributor loses access between
        // commits. Publish new/reopened accounts and root categories before archives.
        if (!initial && metadata.size > METADATA_LIMIT) metadata.sortBy { key ->
            val fields = records.getValue(key)
            when {
                key.startsWith("accounts_") -> if (fields["archivedAt"] == null) 0 else 3
                key.startsWith("categories_") && fields["parentId"] == null ->
                    if (fields["archivedAt"] == null) 0 else if (key in baseline) 3 else 1
                else -> 2
            }
        }
    }

    fun next(): UploadBatch {
        val batch = linkedMapOf(header to records.getValue(header))
        val selected = mutableListOf<LedgerEvent>()
        fun add(keys: ArrayDeque<String>, limit: Int) {
            repeat(minOf(limit, keys.size)) {
                val key = keys.removeFirst()
                batch[key] = records.getValue(key)
            }
        }
        add(metadata, if (journaled) METADATA_LIMIT else Int.MAX_VALUE)
        if (metadata.isEmpty()) {
            // Skip rows use two additional rules document checks. Keep them separate.
            add(skips, if (journaled) 4 else Int.MAX_VALUE)
            if (!journaled) {
                add(entries, Int.MAX_VALUE)
                selected += privateEvents
            } else if (batch.keys.none { it.startsWith("skips_") }) {
                // Only creation in the owner's incomplete ledger has the lower rules cost.
                var slots = if (paged && initial) (if (first) 4 else 5) else 3
                var used = 0
                fun reserve(key: String): Boolean {
                    if (key in baseline) slots = minOf(slots, 3)
                    if (records.getValue(key)["scheduleId"] != null) slots = 2
                    if (used >= slots) return false
                    used++
                    return true
                }
                val iterator = queues.iterator()
                while (iterator.hasNext() && used < slots) {
                    val (key, queue) = iterator.next()
                    if (!reserve(key)) break
                    val event = queue.removeFirst()
                    selected += event
                    batch[key] = event.afterJson.fields()
                    if (queue.isEmpty()) iterator.remove()
                }
                while (entries.isNotEmpty() && reserve(entries.first())) add(entries, 1)
            }
        }
        val partial = metadata.isNotEmpty() || skips.isNotEmpty() || queues.isNotEmpty() || entries.isNotEmpty()
        val fresh = paged && initial && batch.keys.none { it.startsWith("entries_") && it in baseline }
        first = false
        val delta = batch.fingerprints()
        baseline.putAll(delta)
        val attempted = if (!partial) revision else if (initial) INCOMPLETE else 0L
        val count = if (initial && partial) INITIAL_UPLOAD_COUNT else baseline.size
        return UploadBatch(batch, selected, count,
            attempted, "+" + delta.encoded(), fresh)
    }

    fun compact(): String = baseline.encoded()

    private companion object {
        // 64 metadata rows plus a header, profile and at most five row/receipt pairs.
        // A schedule's quote field is capped by the rules at 16 KiB of ASCII.
        const val METADATA_LIMIT = 64
        const val INCOMPLETE = -1L
    }
}
