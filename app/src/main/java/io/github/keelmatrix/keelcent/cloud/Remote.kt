package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.data.Profile
import kotlinx.coroutines.flow.Flow

typealias Fields = Map<String, Any?>
typealias Records = Map<String, Fields>

data class Head(val generation: Long, val operation: String, val count: Int, val member: Participant? = null)

interface Remote {
    fun watch(): Flow<Map<String, Head>>
    suspend fun heads(): Map<String, Head>
    suspend fun admin(): Boolean
    suspend fun canCreate(): Boolean = admin()
    suspend fun events(id: String, since: Long, through: Long): List<io.github.keelmatrix.keelcent.storage.LedgerEvent> = emptyList()
    val journaled: Boolean get() = false
    val member: Participant? get() = null
    suspend fun rows(id: String, head: Head, since: Long): Records
    suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head
}

/** Exclusive Firestore boundary. Equal-generation documents are ordered by document ID. */
data class Cursor(val generation: Long, val key: String)
data class Page<T>(val items: T, val next: Cursor?)

interface PagedRemote : Remote {
    suspend fun head(id: String): Head?
    suspend fun rowPage(id: String, head: Head, since: Long, after: Cursor?, limit: Int): Page<Records>
    suspend fun eventPage(id: String, since: Long, through: Long, after: Cursor?, limit: Int):
        Page<List<io.github.keelmatrix.keelcent.storage.LedgerEvent>>

    suspend fun pushFresh(id: String, base: Long, operation: String, count: Int, changes: Records): Head =
        push(id, base, operation, count, changes)
}

data class Conflict(val profileId: String, val local: Profile, val remote: Profile, val generation: Long,
    val keys: Set<String> = emptySet(), val shared: Boolean = false, val renameRequired: Boolean = false) {
    val committedSlot: Boolean get() = keys.any { key ->
        val id = key.substringAfter('_')
        when (key.substringBefore('_')) {
            "skips" -> remote.entries.any { it.id == id } || remote.trash.any { it.id == id }
            "entries" -> remote.skips.any { it.id == id }
            else -> false
        }
    }
}

internal fun List<io.github.keelmatrix.keelcent.storage.Checkpoint>.pendingRevisions() =
    filter { it.revision != it.binding.acknowledged }.associate { it.binding.profileId to it.revision }

data class DownloadProgress(
    val profiles: Int, val rows: Long, val total: Long?, val events: Long, val rowsDone: Boolean
)

data class CloudStatus(
    val email: String? = null, val admin: Boolean = false, val enabled: Boolean = true,
    val syncing: Boolean = false, val paused: Boolean = false, val failed: Boolean = false,
    val lastSuccess: Long? = null, val linked: Set<String> = emptySet(), val pending: Int = 0,
    val conflicts: List<Conflict> = emptyList(), val loginFailed: Boolean = false,
    val signingIn: Boolean = false, val offline: Boolean = false, val noAccount: Boolean = false,
    val storedConflicts: Int = 0, val uid: String? = null, val canCreate: Boolean = false,
    val download: DownloadProgress? = null, val retryAt: Long? = null, val waitingForSource: Boolean = false
)
