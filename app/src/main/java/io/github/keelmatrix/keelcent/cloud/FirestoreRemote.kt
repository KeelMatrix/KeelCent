package io.github.keelmatrix.keelcent.cloud

import com.google.firebase.auth.FirebaseAuth
import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.storage.fields
import io.github.keelmatrix.keelcent.storage.json
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.tasks.await

/** One transport per authenticated session. Room owns the durable queue and accepted revisions. */
class FirestoreRemote(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val uid: String,
    private val grant: Participant? = null
) : PagedRemote {
    init {
        require(uid.isNotBlank() && '/' !in uid)
    }

    private val owner = grant?.owner ?: uid
    private val ledgers = db.collection("users").document(owner).collection("ledgers")
    internal val sharing = Collaboration(db, auth, uid)
    internal fun forMember(member: Participant): FirestoreRemote {
        require(member.uid == uid && member.active && Right.VIEW in member.rights)
        return FirestoreRemote(db, auth, uid, member)
    }
    override val journaled = true
    override val member get() = grant
    override suspend fun canCreate() = admin() || sharing.delegated(checkNotNull(auth.currentUser?.email))

    private fun ledger(id: String) = ledgers.document(id).also {
        require(grant == null || grant.profile == id)
    }

    private fun checkSession() {
        check(auth.currentUser?.uid == uid) { "Session changed" }
    }

    override fun watch(): Flow<Map<String, Head>> = callbackFlow<Map<String, Head>> {
        checkSession()
        val session = FirebaseAuth.AuthStateListener { if (it.currentUser?.uid != uid) close() }
        auth.addAuthStateListener(session)
        val registration = if (grant != null) {
            ledger(grant.profile).addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, failure ->
                if (failure != null) close(failure)
                else if (snapshot != null && !snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites()) {
                    try {
                        checkSession()
                        trySend(mapOf(grant.profile to snapshot.readHead()))
                    } catch (error: Exception) { close(error) }
                }
            }
        } else ledgers.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, failure ->
            if (failure != null) {
                close(failure)
            } else if (snapshot != null && !snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites()) {
                try {
                    checkSession()
                    trySend(snapshot.readHeads())
                } catch (error: Exception) {
                    close(error)
                }
            }
        }
        awaitClose {
            registration.remove()
            auth.removeAuthStateListener(session)
        }
    }.conflate().onEach { checkSession() }.distinctUntilChanged()

    override suspend fun heads(): Map<String, Head> {
        checkSession()
        if (grant != null) {
            val snapshot = ledger(grant.profile).get(Source.SERVER).await()
            checkSession()
            check(!snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites())
            return mapOf(grant.profile to snapshot.readHead())
        }
        val snapshot = ledgers.get(Source.SERVER).await()
        checkSession()
        check(!snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites())
        return snapshot.readHeads()
    }

    override suspend fun admin(): Boolean {
        checkSession()
        val granted = try {
            val result = db.collection("instance").document("administrator").get(Source.SERVER).await()
            check(!result.metadata.isFromCache && !result.metadata.hasPendingWrites())
            // Security rules restrict this read to the verified Google subject.
            !result.getString("googleSubject").isNullOrBlank()
        } catch (failure: FirebaseFirestoreException) {
            if (failure.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw failure
            false
        }
        checkSession()
        return granted
    }

    override suspend fun head(id: String): Head? {
        checkSession()
        val ref = ledger(id)
        // The page queries check VIEW on the server. Recheck the precise grant and head
        // together before activation, including permission-only changes during a long pull.
        val result = if (grant == null) {
            val snapshot = ref.get(Source.SERVER).await()
            check(!snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites())
            if (snapshot.exists()) snapshot.readHead() else null
        } else db.runTransaction { tx ->
            checkSession()
            val live = parseParticipant(tx.get(ref.collection("participants").document(uid)))
            if (live != grant) throw SecurityException("Membership changed")
            tx.get(ref).readHead()
        }.await()
        checkSession()
        return result
    }

    private suspend fun page(
        id: String, table: String, since: Long, through: Long, after: Cursor?, limit: Int
    ): Page<List<DocumentSnapshot>> {
        require(uuid.matches(id) && since in 0..through && limit in 1..1000)
        checkSession()
        if (since == through) return Page(emptyList(), null)
        // A generation can span an arbitrary page boundary. A document might move
        // to a later generation, so use saved field values, never fetch a cursor doc.
        var query = ledger(id).collection(table)
            .whereGreaterThan("generation", since).whereLessThanOrEqualTo("generation", through)
            .orderBy("generation").orderBy(FieldPath.documentId())
        if (after != null) {
            require(after.generation > since && after.generation <= through && after.key.isNotBlank() && '/' !in after.key)
            query = query.startAfter(after.generation, after.key)
        }
        val result = query.limit(limit.toLong()).get(Source.SERVER).await()
        checkSession()
        check(!result.metadata.isFromCache && !result.metadata.hasPendingWrites())
        val documents = result.documents
        var cursor = after
        for (document in documents) {
            val generation = checkNotNull(document.getLong("generation"))
            val previous = cursor
            check(generation > since && generation <= through)
            check(previous == null || generation > previous.generation ||
                generation == previous.generation && document.id > previous.key)
            cursor = Cursor(generation, document.id)
        }
        return Page(documents, cursor.takeIf { documents.size == limit })
    }

    override suspend fun rowPage(id: String, head: Head, since: Long, after: Cursor?, limit: Int): Page<Records> {
        val page = page(id, "rows", since, head.generation, after, limit)
        val changes = linkedMapOf<String, Fields>()
        for (row in page.items) {
            val fields = checkNotNull(row.data)
            val generation = fields.getValue("generation") as Long
            val operation = fields.getValue("operation") as String
            val removed = fields.getValue("removed") as Boolean
            val data = fields.getValue("data") as Map<*, *>
            check(uuid.matches(operation))
            if (generation == head.generation) check(operation == head.operation)
            if (row.id == "profiles_$id") check(!removed && generation == head.generation)
            check(removed == data.isEmpty())
            val flat = data.mapKeys { (key, _) -> key as String }
            val (kind, rowId) = validateRow(id, row.id, flat)
            check(fields["kind"] == kind && fields["rowId"] == rowId)
            changes[row.id] = flat
        }
        return Page(changes, page.next)
    }

    override suspend fun rows(id: String, head: Head, since: Long): Records {
        val changes = linkedMapOf<String, Fields>()
        var after: Cursor? = null
        do {
            val page = rowPage(id, head, since, after, 256)
            changes.putAll(page.items)
            after = page.next
        } while (after != null)
        check(this.head(id) == head) { "Remote revision changed" }
        if (since < head.generation) check("profiles_$id" in changes)
        if (since == 0L) check(changes.values.count { it.isNotEmpty() } == head.count)
        return changes
    }

    override suspend fun eventPage(
        id: String, since: Long, through: Long, after: Cursor?, limit: Int
    ): Page<List<LedgerEvent>> {
        val page = page(id, "events", since, through, after, limit)
        return Page(page.items.map { it.readEvent(id) }, page.next)
    }

    private fun DocumentSnapshot.readEvent(profileId: String): LedgerEvent {
        val entry = checkNotNull(getString("entry"))
        val operation = checkNotNull(getString("operation"))
        check(uuid.matches(entry) && uuid.matches(operation) && id == "${operation}_$entry")
        fun payload(field: String): String? {
            val data = get(field) as? Map<*, *> ?: return null
            check(data["profileId"] == profileId && data["id"] == entry)
            return data.mapKeys { it.key as String }.json()
        }
        return LedgerEvent(id, profileId, entry, checkNotNull(getString("actor")),
            checkNotNull(getString("email")), checkNotNull(getTimestamp("at")).toDate().time,
            payload("before"), checkNotNull(payload("after")), checkNotNull(getLong("generation")))
    }

    // Only a newly accepted transaction can supply a local copy of its immutable payloads.
    // An SDK retry which finds the operation already present must read server receipts.
    private val freshCommit = AtomicReference<FreshCommit?>()

    override suspend fun pushFresh(
        id: String, base: Long, operation: String, count: Int, changes: Records
    ): Head = commit(id, base, operation, count, changes, fresh = true)

    override suspend fun push(
        id: String, base: Long, operation: String, count: Int, changes: Records
    ): Head = commit(id, base, operation, count, changes, fresh = base == 0L)

    private suspend fun commit(
        id: String, base: Long, operation: String, count: Int, changes: Records, fresh: Boolean
    ): Head {
        checkSession()
        require(uuid.matches(id) && uuid.matches(operation) && base >= 0 && count > 0)
        check(!changes["profiles_$id"].isNullOrEmpty())
        if (base == 0L) check(changes.values.count { it.isNotEmpty() } <= count)
        val next = Head(Math.incrementExact(base), operation, count, grant)
        val ledger = ledger(id)
        val rows = changes.map { (key, data) ->
            val (kind, rowId) = validateRow(id, key, data)
            ledger.collection("rows").document(key) to mapOf(
                "kind" to kind, "rowId" to rowId, "generation" to next.generation,
                "operation" to operation, "removed" to data.isEmpty(), "data" to data.toMap()
            )
        }
        val email = checkNotNull(auth.currentUser?.email).lowercase()
        val entries = rows.filter { it.second["kind"] == "entries" }
        val written = db.runTransaction { tx ->
            checkSession()
            val snapshot = tx.get(ledger)
            val current = if (snapshot.exists()) snapshot.readHead() else null
            checkSession()
            if (current == next) return@runTransaction false
            check((current?.generation ?: 0L) == base) { "Remote revision changed" }
            // Initial inserts submit a null before-image. Firestore rules atomically
            // reject the whole commit if even one of these IDs already exists.
            val previous = if (fresh) emptyMap() else entries.associate { it.first.id to tx.get(it.first) }
            tx.set(ledger, mapOf(
                "ownerId" to owner, "generation" to next.generation, "operation" to operation,
                "count" to count.toLong(), "format" to 3L, "updatedAt" to FieldValue.serverTimestamp()
            ))
            rows.forEach { (ref, value) ->
                val old = previous[ref.id]
                if (value["kind"] != "entries") tx.set(ref, value)
                else {
                    val creator = if (old != null && old.exists()) old.getString("creator") ?: owner else uid
                    tx.set(ref, value + ("creator" to creator))
                    val entry = ref.id.removePrefix("entries_")
                    tx.set(ledger.collection("events").document("${operation}_$entry"), mapOf(
                        "entry" to entry, "actor" to uid,
                        "email" to email,
                        "at" to FieldValue.serverTimestamp(), "generation" to next.generation,
                        "operation" to operation, "before" to old?.get("data"), "after" to value["data"]
                    ))
                }
            }
            checkSession()
            true
        }.await()
        checkSession()
        freshCommit.set(if (written && (fresh || entries.isEmpty())) {
            val bodies = entries.associate { (ref, row) ->
                ref.id.removePrefix("entries_") to (row.getValue("data") as Map<*, *>).mapKeys { it.key as String }
            }
            FreshCommit(id, next, uid, email, bodies)
        } else null)
        return next
    }

    override suspend fun events(id: String, since: Long, through: Long): List<LedgerEvent> {
        checkSession()
        val commit = freshCommit.getAndSet(null)
        if (commit != null && commit.profile == id && commit.head.generation == through && since == through - 1) {
            if (commit.entries.isEmpty()) return emptyList()
            val entry = commit.entries.keys.first()
            val witness = ledger(id).collection("events").document("${commit.head.operation}_$entry")
                .get(Source.SERVER).await()
            checkSession()
            check(!witness.metadata.isFromCache && !witness.metadata.hasPendingWrites())
            return commit.confirm(witness.readEvent(id))
        }
        val events = mutableListOf<LedgerEvent>()
        var after: Cursor? = null
        do {
            val page = eventPage(id, since, through, after, 256)
            events.addAll(page.items)
            after = page.next
        } while (after != null)
        return events
    }

    private fun QuerySnapshot.readHeads() = documents.associate { it.id to it.readHead() }

    private fun DocumentSnapshot.readHead(): Head {
        val fields = checkNotNull(data)
        check(uuid.matches(id) && fields["ownerId"] == owner && fields["format"] in listOf(1L, 2L, 3L))
        val generation = fields.getValue("generation") as Long
        val operation = fields.getValue("operation") as String
        val count = fields.getValue("count") as Long
        check(generation > 0 && uuid.matches(operation) && count in 1L..Int.MAX_VALUE.toLong())
        return Head(generation, operation, count.toInt(), grant)
    }

    private fun validateRow(profileId: String, key: String, data: Fields): Pair<String, String> {
        val kind = key.substringBefore('_')
        val rowId = key.substringAfter('_')
        require(kind in tables && uuid.matches(rowId))
        if (kind == "profiles") require(rowId == profileId && data.isNotEmpty())
        if (data.isNotEmpty()) {
            require(data["id"] == rowId)
            if (kind != "profiles") require(data["profileId"] == profileId)
            require(data.values.all { it == null || it is String || it is Long || it is Int || it is Boolean })
        }
        return kind to rowId
    }

    private companion object {
        val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        val tables = setOf("profiles", "accounts", "members", "categories", "entries", "budgets", "favorites",
            "plans", "schedules", "skips")
    }
}

/**
 * Firestore serverTimestamp fields in one atomic transaction have the same value.
 * The rules require every receipt to use request.time, the authenticated actor and
 * exactly the submitted row. Confirm the first immutable receipt on the server
 * and reuse its time for the other inserts in that same successful transaction.
 */
internal class FreshCommit(
    val profile: String, val head: Head, private val actor: String, private val label: String,
    val entries: Records
) {
    fun confirm(witness: LedgerEvent): List<LedgerEvent> {
        val first = entries.keys.first()
        check(witness.profileId == profile && witness.generation == head.generation &&
            witness.eventId == "${head.operation}_$first" && witness.entryId == first &&
            witness.actor == actor && witness.label == label && witness.beforeJson == null &&
            witness.afterJson.fields() == entries.getValue(first))
        return entries.map { (entry, body) ->
            witness.copy(eventId = "${head.operation}_$entry", entryId = entry, afterJson = body.json())
        }
    }
}
