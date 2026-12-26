package io.github.keelmatrix.keelcent.cloud

import android.content.Context
import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.Profile
import io.github.keelmatrix.keelcent.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

/** A member uses their own cache and the owner's wire IDs. Only confirmed grants open a route. */
internal class SyncGroup(
    context: Context, private val db: KeelDatabase, private val uid: String,
    private val remote: Remote, private val active: () -> Boolean
) {
    private val personal = SyncEngine(db, uid, remote, active)
    private val service = remote as? FirestoreRemote
    val sharing get() = service?.sharing
    private val cache = if (service == null) null else KeelDatabase.shared(context, uid)
    private val grants = MutableStateFlow<Map<String, Participant>>(emptyMap())
    private val own = db.sync().observe(uid)

    val checkpoints = if (cache == null) own else combine(own, cache.sync().observe(uid)) { a, b ->
        a + b.filterNot { it.binding.blocked }
    }

    private suspend fun reauthorize(list: List<Participant>): Map<String, Participant> {
        val valid = requireNotNull(cache).authorizeMemberships(uid, list, active)
        grants.value = valid
        return valid
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun watch(paused: Boolean): Flow<Map<String, Head>> {
        val ownerFlow = if (paused) flowOf(emptyMap()) else remote.watch()
        val backend = service ?: return ownerFlow
        val joined = backend.sharing.joined(includeRevoked = true).flatMapLatest { participants ->
            val valid = reauthorize(participants)
            if (valid.isEmpty() || paused) flowOf(emptyMap())
            else combine(valid.values.map { backend.forMember(it).watch() }) { rows ->
                rows.fold(emptyMap<String, Head>()) { a, b -> a + b }
            }
        }
        return combine(ownerFlow, joined) { a, b ->
            require(a.keys.intersect(b.keys).isEmpty())
            a + b
        }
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
                error = e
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
    check(active())
    allowed
}
