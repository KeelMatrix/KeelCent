package io.github.keelmatrix.keelcent.cloud

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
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
    private val uid: String
) : Remote {
    init {
        require(uid.isNotBlank() && '/' !in uid)
    }

    private val ledgers = db.collection("users").document(uid).collection("ledgers")

    private fun checkSession() {
        check(auth.currentUser?.uid == uid) { "Session changed" }
    }

    override fun watch(): Flow<Map<String, Head>> = callbackFlow<Map<String, Head>> {
        checkSession()
        val session = FirebaseAuth.AuthStateListener { if (it.currentUser?.uid != uid) close() }
        auth.addAuthStateListener(session)
        val registration = ledgers.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, failure ->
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

    override suspend fun rows(id: String, head: Head, since: Long): Map<String, Fields> {
        checkSession()
        require(uuid.matches(id) && since in 0..head.generation && head.generation > 0)
        val ledger = ledgers.document(id)
        val changes = linkedMapOf<String, Fields>()
        if (since < head.generation) {
            val snapshot = ledger.collection("rows").whereGreaterThan("generation", since)
                .get(Source.SERVER).await()
            checkSession()
            check(!snapshot.metadata.isFromCache && !snapshot.metadata.hasPendingWrites())
            for (row in snapshot.documents) {
                val fields = checkNotNull(row.data)
                val generation = fields.getValue("generation") as Long
                val operation = fields.getValue("operation") as String
                val removed = fields.getValue("removed") as Boolean
                val data = fields.getValue("data") as Map<*, *>
                check(generation > since && generation <= head.generation && uuid.matches(operation))
                if (generation == head.generation) check(operation == head.operation)
                if (row.id == "profiles_$id") check(!removed && generation == head.generation)
                check(removed == data.isEmpty())
                val flat = data.mapKeys { (key, _) -> key as String }
                val (kind, rowId) = validateRow(id, row.id, flat)
                check(fields["kind"] == kind && fields["rowId"] == rowId)
                changes[row.id] = flat
            }
            check("profiles_$id" in changes)
            if (since == 0L) check(changes.values.count { it.isNotEmpty() } == head.count)
        }
        // Never apply a set of rows read across two distinct server revisions.
        checkSession()
        val latest = ledger.get(Source.SERVER).await()
        checkSession()
        check(!latest.metadata.isFromCache && !latest.metadata.hasPendingWrites())
        check(latest.readHead() == head) { "Remote revision changed" }
        return changes
    }

    override suspend fun push(
        id: String, base: Long, operation: String, count: Int, changes: Map<String, Fields>
    ): Head {
        checkSession()
        require(uuid.matches(id) && uuid.matches(operation) && base >= 0 && count > 0)
        check(!changes["profiles_$id"].isNullOrEmpty())
        if (base == 0L) check(changes.values.count { it.isNotEmpty() } == count)
        val next = Head(Math.incrementExact(base), operation, count)
        val ledger = ledgers.document(id)
        val rows = changes.map { (key, data) ->
            val (kind, rowId) = validateRow(id, key, data)
            ledger.collection("rows").document(key) to mapOf(
                "kind" to kind, "rowId" to rowId, "generation" to next.generation,
                "operation" to operation, "removed" to data.isEmpty(), "data" to data.toMap()
            )
        }
        val accepted = db.runTransaction { tx ->
            checkSession()
            val snapshot = tx.get(ledger)
            val current = if (snapshot.exists()) snapshot.readHead() else null
            checkSession()
            if (current == next) return@runTransaction next
            check((current?.generation ?: 0L) == base) { "Remote revision changed" }
            tx.set(ledger, mapOf(
                "ownerId" to uid, "generation" to next.generation, "operation" to operation,
                "count" to count.toLong(), "format" to 1L, "updatedAt" to FieldValue.serverTimestamp()
            ))
            rows.forEach { (ref, value) -> tx.set(ref, value) }
            checkSession()
            next
        }.await()
        checkSession()
        return accepted
    }

    private fun QuerySnapshot.readHeads() = documents.associate { it.id to it.readHead() }

    private fun DocumentSnapshot.readHead(): Head {
        val fields = checkNotNull(data)
        check(uuid.matches(id) && fields["ownerId"] == uid && fields["format"] == 1L)
        val generation = fields.getValue("generation") as Long
        val operation = fields.getValue("operation") as String
        val count = fields.getValue("count") as Long
        check(generation > 0 && uuid.matches(operation) && count in 1L..Int.MAX_VALUE.toLong())
        return Head(generation, operation, count.toInt())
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
        val tables = setOf("profiles", "accounts", "members", "categories", "entries", "budgets", "favorites")
    }
}
