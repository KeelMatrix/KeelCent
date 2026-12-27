package io.github.keelmatrix.keelcent.cloud

import android.content.Context
import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun List<Download>.progress(): DownloadProgress? {
    if (isEmpty()) return null
    // Incremental pulls only contain changed rows. The header counts a full ledger.
    val total = if (all { it.since == 0L && it.expected in it.rows until INITIAL_UPLOAD_COUNT })
        sumOf { it.expected.toLong() } else null
    return DownloadProgress(size, sumOf { it.rows.toLong() }, total, sumOf { it.events.toLong() },
        all { it.rowsDone })
}

/** A member uses their own cache and the owner's wire IDs. Only confirmed grants open a route. */
internal class SyncGroup(
    context: Context, private val db: KeelDatabase, private val uid: String,
    private val remote: Remote, private val active: () -> Boolean,
    private val sessionActive: () -> Boolean = active
) {
    private val personal = SyncEngine(db, uid, remote, active)
    private val service = remote as? FirestoreRemote
    val sharing get() = service?.sharing
    private val cache = if (service == null) null else KeelDatabase.shared(context, uid)
    private val grants = MutableStateFlow<Map<String, Participant>>(emptyMap())
    private val membership = Mutex()
    private val own = db.sync().observe(uid)

    val checkpoints = if (cache == null) own else combine(own, cache.sync().observe(uid)) { a, b ->
        a + b.filterNot { it.binding.blocked }
    }

    private val personalDownloads = db.downloads().observe(uid)
    val progress = (if (cache == null) personalDownloads else
        combine(personalDownloads, cache.downloads().observe(uid)) { a, b -> a + b })
        .map { it.progress() }.distinctUntilChanged()

    suspend fun hasWork() = db.downloads().list(uid).isNotEmpty() ||
        cache?.downloads()?.list(uid)?.isNotEmpty() == true ||
        checkpoints.first().any { it.revision != it.binding.acknowledged }

    private suspend fun reauthorize(list: List<Participant>): Map<String, Participant> = membership.withLock {
        // Deny stale in-flight routes before waiting on another writer's Room transaction.
        val incoming = list.associateBy { it.profile }
        grants.value = grants.value.filter { (id, grant) -> incoming[id] == grant }
        val valid = requireNotNull(cache).authorizeMemberships(uid, list, sessionActive)
        grants.value = valid
        valid
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun watch(enabled: Flow<Boolean>, onLimit: suspend () -> Unit): Flow<Map<String, Head>> {
        fun Flow<Map<String, Head>>.guarded() = catch { failure ->
            if (!failure.isQuotaFailure()) throw failure
            onLimit()
        }
        val ownerFlow = enabled.flatMapLatest { allow ->
            if (allow) remote.watch().guarded() else flowOf(null)
        }
        val backend = service ?: return ownerFlow.filterNotNull()
        // A write limit may leave reads available. Keep an existing revocation listener
        // while the financial subscriptions are parked. Its own refusal ends the watch.
        val memberships = backend.sharing.joined(includeRevoked = true).map { reauthorize(it) }
        val joined = combine(enabled, memberships) { allow, valid -> if (allow) valid else null }
            .flatMapLatest { valid ->
                when {
                    valid == null -> flowOf(null)
                    valid.isEmpty() -> flowOf(emptyMap<String, Head>())
                    else -> combine(valid.values.map { backend.forMember(it).watch() }) { rows ->
                        rows.fold(emptyMap<String, Head>()) { a, b -> a + b }
                    }.guarded()
                }
            }
        return combine(ownerFlow, joined) { a, b ->
            if (a == null || b == null) return@combine null
            require(a.keys.intersect(b.keys).isEmpty())
            a + b
        }.filterNotNull()
    }

    suspend fun heads(): Map<String, Head> {
        val result = remote.heads().toMutableMap()
        val backend = service ?: return result
        for ((id, member) in reauthorize(backend.sharing.joined(includeRevoked = true).first())) {
            require(id !in result)
            result.putAll(backend.forMember(member).heads())
        }
        return result
    }

    suspend fun link(p: Profile) = personal.link(p)

    private fun engine(member: Participant) = SyncEngine(requireNotNull(cache), uid,
        requireNotNull(service).forMember(member)) { active() && grants.value[member.profile] == member }

    suspend fun resolve(conflict: Conflict, keep: Boolean) {
        val target = if (conflict.shared) engine(grants.value.getValue(conflict.profileId)) else personal
        target.resolve(conflict, keep)
    }

    suspend fun reconcile(heads: Map<String, Head>): List<Conflict> {
        val conflicts = mutableListOf<Conflict>()
        var error: Exception? = null
        suspend fun process(engine: SyncEngine, source: Map<String, Head>) {
            try {
                conflicts += engine.reconcile(source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is PartialSync) conflicts += e.conflicts
                if (e.isQuotaFailure()) throw PartialSync(conflicts, e)
                if (!e.awaitingSource() || error == null) error = e
            }
        }
        process(personal, heads.filterValues { it.member == null })
        for ((id, head) in heads) {
            val member = head.member ?: continue
            if (grants.value[id] == member) process(engine(member), mapOf(id to head))
        }
        error?.let { throw PartialSync(conflicts, it) }
        return conflicts
    }
}

/** Confirm access per profile in a single transaction. An out-of-order grant must not
 * roll back revocations for unrelated ledgers or reopen a previously blocked cache. */
internal suspend fun KeelDatabase.authorizeMemberships(
    uid: String, list: List<Participant>, active: () -> Boolean
): Map<String, Participant> = withTransaction {
    check(active())
    val latest = list.filter { it.uid == uid }.associateBy { it.profile }
    val allowed = latest.filterValues { it.active && Right.VIEW in it.rights }.toMutableMap()
    val staged = downloads().list(uid).filter { it.owner != uid }
    for (transfer in staged) {
        val grant = latest[transfer.profileId] ?: continue
        if (grant.owner != transfer.owner || grant.changed < transfer.grantVersion)
            allowed.remove(transfer.profileId)
    }
    for (old in sync().shared(uid)) {
        val id = old.profileId
        val grant = latest[id]
        val next = when {
            grant == null || grant.owner != old.sharedOwner -> old.copy(blocked = true)
            grant.changed < old.grantVersion -> {
                allowed.remove(id)
                continue
            }
            id !in allowed -> old.copy(blocked = true, grantVersion = grant.changed)
            old.blocked && grant.changed == old.grantVersion -> old
            else -> old.withGrant(grant)
        }
        if (next.blocked) allowed.remove(id)
        if (next != old) {
            val full = checkNotNull(sync().binding(id))
            sync().put(next.copy(stamps = full.stamps, attemptedStamps = full.attemptedStamps))
        }
    }
    // A first download has no binding yet. Revocation must also invalidate its durable pages.
    for (transfer in staged) {
        val id = transfer.profileId
        val grant = latest[id]
        if (id !in allowed && (grant == null || grant.owner != transfer.owner ||
                grant.changed >= transfer.grantVersion)) downloads().discard(uid, id)
    }
    check(active())
    allowed
}
