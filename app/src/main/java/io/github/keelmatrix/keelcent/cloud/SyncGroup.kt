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
        val valid = list.filter { it.active && it.uid == uid && Right.VIEW in it.rights }.associateBy { it.profile }
        val local = requireNotNull(cache)
        val rows = local.sync().observe(uid).first()
        local.withTransaction {
            check(active())
            for (state in rows) {
                val b = local.sync().binding(state.binding.profileId) ?: continue
                val grant = valid[b.profileId]
                val next = if (grant == null || grant.owner != b.sharedOwner) b.copy(blocked = true)
                    else b.withGrant(grant)
                if (next != b) local.sync().put(next)
            }
        }
        grants.value = valid
        return valid
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun watch(paused: Boolean): Flow<Map<String, Head>> {
        val ownerFlow = if (paused) flowOf(emptyMap()) else remote.watch()
        val backend = service ?: return ownerFlow
        val joined = backend.sharing.joined().flatMapLatest { participants ->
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
        for ((id, member) in reauthorize(backend.sharing.joined().first())) {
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
