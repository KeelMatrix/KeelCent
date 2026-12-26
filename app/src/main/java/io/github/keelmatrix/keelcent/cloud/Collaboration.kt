package io.github.keelmatrix.keelcent.cloud

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await

private val uuidPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
private fun profileKey(value: String) = value.also { require(uuidPattern.matches(it)) }
private fun userKey(value: String) = value.also {
    require(it.isNotBlank() && it.length <= 128 && '/' !in it && it != "." && it != "..")
}

private fun DocumentSnapshot.text(field: String) = checkNotNull(getString(field))

/** A missing grant is different from an invalid document. Never infer permissions on parse errors. */
fun parseParticipant(doc: DocumentSnapshot): Participant? {
    if (!doc.exists()) return null
    val ledger = checkNotNull(doc.reference.parent.parent)
    val owner = userKey(doc.text("owner"))
    val profile = profileKey(doc.text("profile"))
    val uid = userKey(doc.text("uid"))
    check(ledger.path == "users/$owner/ledgers/$profile" && uid == doc.id && uid != owner)
    val values = doc.get("rights") as List<*>
    val rights = Right.entries.filterTo(linkedSetOf()) { it.name in values }
    check(rights.size == values.size)
    return Participant(
        uid, inviteEmail(doc.text("email")), owner, profile, rights, checkNotNull(doc.getBoolean("active")),
        doc.getString("payerId")?.let(::profileKey), inviteCode(doc.text("token")),
        checkNotNull(doc.getTimestamp("changed")).toDate().time
    )
}

private fun DocumentSnapshot.invitation(): Invitation {
    if (!exists()) throw SharingException(SharingError.INVALID_CODE)
    return Invitation(
        inviteCode(id), userKey(text("owner")), profileKey(text("profile")), inviteEmail(text("email")),
        userKey(text("by")), checkNotNull(getTimestamp("created")).toDate().time,
        InviteStatus.valueOf(text("status").uppercase(Locale.ROOT))
    )
}

/** All access changes require a live server transaction. No optimistic local ACL or offline grant. */
class Collaboration(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val uid: String
) {
    private val self = db.collection("users").document(userKey(uid))
    private val invites = db.collection("invites")
    private val creators = db.collection("creators")

    private fun session() = checkNotNull(auth.currentUser).also { user ->
        check(user.uid == uid && user.isEmailVerified)
        check(user.providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID })
    }

    private fun participants(owner: String, profile: String) = db.collection("users")
        .document(userKey(owner)).collection("ledgers").document(profileKey(profile)).collection("participants")

    private suspend fun <T> atomic(block: (Transaction) -> T): T {
        session()
        try {
            val result = db.runTransaction { tx ->
                session()
                block(tx).also { session() }
            }.await()
            session()
            return result
        } catch (error: FirebaseFirestoreException) {
            // Preserve typed domain failures even if the Firebase SDK wraps the callback error.
            throw (error.cause as? SharingException ?: error)
        }
    }

    /** A stale grant or a partial replica cannot release a file. No offline grant fallback. */
    internal suspend fun exportAllowed(owner: String, profile: String, version: Long, generation: Long): Boolean {
        val ref = participants(owner, profile).document(uid)
        return atomic { tx ->
            val participant = parseParticipant(tx.get(ref)) ?: return@atomic false
            if (!participant.active || Right.VIEW !in participant.rights || Right.EXPORT !in participant.rights ||
                participant.changed != version) return@atomic false
            val head = tx.get(checkNotNull(ref.parent.parent))
            head.exists() && head.getString("ownerId") == owner && head.getLong("generation") == generation
        }
    }

    suspend fun invite(owner: String, profile: String, email: String): String {
        val address = inviteEmail(email)
        if (address == inviteEmail(checkNotNull(session().email))) throw SharingException(SharingError.ALREADY_JOINED)
        val token = newInviteToken()
        val ref = invites.document(token)
        atomic { tx ->
            check(!tx.get(ref).exists())
            tx.set(ref, mapOf(
                "owner" to userKey(owner), "profile" to profileKey(profile), "email" to address,
                "by" to uid, "status" to "pending", "created" to FieldValue.serverTimestamp()
            ))
        }
        return token
    }

    private fun recipient(invitation: Invitation) {
        if (invitation.email != inviteEmail(checkNotNull(session().email))) {
            throw SharingException(SharingError.INVALID_CODE)
        }
        invitation.requirePending()
        if (invitation.owner == uid) throw SharingException(SharingError.ALREADY_JOINED)
    }

    suspend fun inspect(token: String): Invitation {
        session()
        val snapshot = try {
            invites.document(inviteCode(token)).get(Source.SERVER).await()
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                throw SharingException(SharingError.INVALID_CODE)
            }
            throw error
        }
        session()
        return snapshot.invitation().also(::recipient)
    }

    /** Redeem exactly once and install both directions of membership in the same transaction. */
    suspend fun accept(token: String) {
        val ref = invites.document(inviteCode(token))
        atomic { tx ->
            val invite = tx.get(ref).invitation()
            recipient(invite)
            val grant = participants(invite.owner, invite.profile).document(uid)
            val previous = tx.get(grant)
            val prior = parseParticipant(previous)
            if (prior?.active == true) throw SharingException(SharingError.ALREADY_JOINED)
            if (prior != null && invite.created <= prior.changed) throw SharingException(SharingError.REVOKED)
            val index = self.collection("joined").document(invite.profile)
            val reverse = tx.get(index)
            if (reverse.exists() && reverse.getString("owner") != invite.owner) {
                throw SharingException(SharingError.STALE)
            }
            tx.update(ref, "status", "accepted")
            tx.set(grant, mapOf(
                "uid" to uid, "email" to invite.email, "owner" to invite.owner, "profile" to invite.profile,
                "rights" to listOf(Right.VIEW.name), "active" to true, "payerId" to null,
                "token" to invite.token, "changed" to FieldValue.serverTimestamp()
            ))
            tx.set(index, mapOf("owner" to invite.owner, "profile" to invite.profile))
        }
    }

    suspend fun reject(token: String) = closeInvite(token, revoke = false)
    suspend fun revoke(token: String) = closeInvite(token, revoke = true)

    private suspend fun closeInvite(token: String, revoke: Boolean) {
        val ref = invites.document(inviteCode(token))
        atomic { tx ->
            val invite = tx.get(ref).invitation()
            if (revoke) invite.requirePending(checkAge = false) else recipient(invite)
            tx.update(ref, "status", if (revoke) "revoked" else "rejected")
        }
    }

    suspend fun delegate(email: String, enabled: Boolean) {
        val ref = creators.document(inviteEmail(email))
        atomic { it.set(ref, mapOf("enabled" to enabled)) }
    }

    suspend fun delegated(email: String): Boolean {
        session()
        val doc = creators.document(inviteEmail(email)).get(Source.SERVER).await()
        session()
        return doc.getBoolean("enabled") == true
    }

    suspend fun permissions(member: Participant, rights: Set<Right>) {
        require(member.uid != uid)
        val requested = Right.entries.filter { it in rights }.map { it.name }
        edit(member.owner, member.profile, member.uid, member, "rights", requested)
    }

    suspend fun link(member: Participant, payerId: String?) {
        edit(member.owner, member.profile, member.uid, member, "payerId", payerId?.let(::profileKey))
    }

    suspend fun remove(member: Participant) {
        require(member.uid != uid)
        edit(member.owner, member.profile, member.uid, member, "active", false)
    }

    suspend fun leave(owner: String, profile: String) {
        edit(owner, profile, uid, null, "active", false)
    }

    private suspend fun edit(
        owner: String, profile: String, target: String, expected: Participant?, field: String, value: Any?
    ) {
        require(owner != target)
        val ref = participants(owner, profile).document(userKey(target))
        atomic { tx ->
            val current = parseParticipant(tx.get(ref))
            if (current == null || !current.active || expected != null && current != expected) {
                throw SharingException(SharingError.STALE)
            }
            tx.update(ref, field, value, "changed", FieldValue.serverTimestamp())
        }
    }

    fun roster(owner: String, profile: String): Flow<List<Participant>> =
        participants(owner, profile).live().map { snapshot ->
            snapshot.documents.mapNotNull(::parseParticipant)
                .sortedWith(compareByDescending<Participant> { it.active }.thenBy { it.email })
        }.distinctUntilChanged()

    fun invitations(owner: String, profile: String): Flow<List<Invitation>> =
        invites.whereEqualTo("owner", userKey(owner)).whereEqualTo("profile", profileKey(profile)).live()
            .map { snapshot -> snapshot.documents.map { it.invitation() }.sortedByDescending { it.created } }
            .distinctUntilChanged()

    /** The reverse record is a discovery pointer only. Observe each actual grant, including revocations. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun joined(includeRevoked: Boolean = false): Flow<List<Participant>> = self.collection("joined").live().map { snapshot ->
        snapshot.documents.map { doc ->
            check(doc.text("profile") == doc.id)
            userKey(doc.text("owner")) to profileKey(doc.id)
        }
    }.distinctUntilChanged().flatMapLatest { pointers ->
        val grants = pointers.map { (owner, profile) ->
            participants(owner, profile).document(uid).live().map(::parseParticipant)
        }
        if (grants.isEmpty()) flowOf(emptyList())
        else combine(grants) { rows -> rows.filterNotNull().filter { includeRevoked || it.active } }
    }.distinctUntilChanged()

    private fun Query.live(): Flow<QuerySnapshot> = live<QuerySnapshot> { listener ->
        addSnapshotListener(MetadataChanges.INCLUDE, listener)
    }.filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }

    private fun DocumentReference.live(): Flow<DocumentSnapshot> = live<DocumentSnapshot> { listener ->
        addSnapshotListener(MetadataChanges.INCLUDE, listener)
    }.filter { !it.metadata.isFromCache && !it.metadata.hasPendingWrites() }

    private fun <T> live(register: (EventListener<T>) -> ListenerRegistration): Flow<T> = callbackFlow<T> {
        session()
        val user = FirebaseAuth.AuthStateListener { if (it.currentUser?.uid != uid) close() }
        val subscription = register(EventListener { result, error ->
            if (error != null) close(error)
            else if (result != null && auth.currentUser?.uid == uid) trySend(result)
        })
        auth.addAuthStateListener(user)
        awaitClose {
            subscription.remove()
            auth.removeAuthStateListener(user)
        }
    }.conflate().onEach { session() }
}
