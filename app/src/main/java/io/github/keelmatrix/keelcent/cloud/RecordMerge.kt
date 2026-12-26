package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.storage.*
import java.security.MessageDigest
import java.util.Base64

internal fun Binding.baseline() = stamps.lineSequence().filter { it.isNotBlank() }.associate {
    it.substringBefore(':') to it.substringAfter(':')
}

private val metadata = setOf("revision", "updatedBy", "updatedAt")
internal fun Fields.content() = this - metadata

/** Financial content, not a clock value, determines whether a row changed independently. */
internal fun Fields.fingerprint(): String {
    val sorted = content().toSortedMap().json()
    val digest = MessageDigest.getInstance("SHA-256").digest(sorted.toByteArray())
    return Base64.getEncoder().encodeToString(digest)
}

internal fun Fields.modifiedSince(prior: String?): Boolean {
    if (prior == null) return true
    if (',' in prior) return prior != "${getValue("revision")},${getValue("updatedAt")}"
    return fingerprint() != prior
}

internal fun Records.fingerprints() = mapValues { it.value.fingerprint() }
internal fun Map<String, String>.encoded() = entries.joinToString("\n") { (key, value) -> "$key:$value" }

internal data class Merge(val rows: Records, val conflicting: Set<String>, val converged: Set<String>)

/** A profile is also the change counter. Ignore audit-only changes to it. */
internal fun mergeRows(
    local: Records, cloud: Records, baseline: Map<String, String>, queued: Set<String> = emptySet()
): Merge {
    val result = cloud.toMutableMap()
    val conflicts = mutableSetOf<String>()
    val converged = mutableSetOf<String>()
    for ((key, localRow) in local) {
        val server = cloud[key]
        val changed = server?.modifiedSince(baseline[key]) ?: (key in baseline)
        if (localRow.content() == server?.content()) {
            if (key in queued && changed) converged += key
            continue
        }
        // An offline edit followed by a revert still has queued receipts. Never replay
        // that sequence on top of another person's incompatible edit without asking.
        if (key !in queued && !localRow.modifiedSince(baseline[key])) continue
        if (changed) conflicts += key
        result[key] = localRow
    }
    // Two simultaneous limits for the same category cannot both be active.
    for (prefix in listOf("budgets_", "favorites_")) {
        val duplicates = result.filterKeys { it.startsWith(prefix) }.entries.groupBy { it.value["categoryId"] }
        for (group in duplicates.values.filter { it.size > 1 }) {
            val canonical = group.first { it.key in cloud }
            val extra = group.first { it.key != canonical.key }
            result.remove(extra.key)
            val keep = listOf("id", "createdBy", "createdAt").associateWith { canonical.value.getValue(it) }
            result[canonical.key] = extra.value + keep
            conflicts += canonical.key
        }
    }
    return Merge(result, conflicts, converged)
}

internal fun Binding.withGrant(grant: Participant?): Binding {
    if (grant == null) {
        require(sharedOwner == null)
        return this
    }
    require(grant.uid == uid && grant.profile == profileId && grant.active && Right.VIEW in grant.rights)
    require((sharedOwner == null || sharedOwner == grant.owner) && grant.changed >= grantVersion)
    require(!blocked || grant.changed > grantVersion)
    return copy(sharedOwner = grant.owner, rights = grant.rights.sortedBy { it.name }.joinToString(",") { it.name },
        payerId = grant.payerId, blocked = false, grantVersion = grant.changed)
}
