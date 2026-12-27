package io.github.keelmatrix.keelcent.portability

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.io.OutputStream
import java.time.Instant
import kotlinx.coroutines.*

internal enum class FileState {
    LOCAL, SYNCED, PENDING, INCOMPLETE, CONFLICT, DENIED, STALE
}

internal fun Profile.mayExport() = !deleted && Right.VIEW in rights && Right.EXPORT in rights
internal class FileBlocked(val state: FileState) : IllegalStateException(state.name)

/** An authorization decision refers to one viewer, profile, revision and observed membership. */
internal class PortableStore(
    private val db: KeelDatabase,
    private val uid: String?,
    private val expected: Profile,
    private val active: () -> Boolean,
    private val verify: suspend (Binding) -> Boolean = { false }
) {
    private val id = expected.id
    private val member = expected.ownerUid != null

    internal fun requireActive() {
        if (!active() || !expected.mayExport() ||
            expected.viewerKey != (uid?.let { "user:$it" } ?: "device")) throw FileBlocked(FileState.DENIED)
    }

    private suspend fun state(row: ProfileRow?, link: Binding?): FileState {
        requireActive()
        if (row == null || row.audit.deletedAt != null || link?.uid != uid || link?.blocked == true ||
            link?.sharedOwner != expected.ownerUid) return FileState.DENIED
        if (member && (link == null || !link.linked || !link.permissions().containsAll(setOf(Right.VIEW, Right.EXPORT))))
            return FileState.DENIED
        if (row.audit.revision != expected.revision) return FileState.STALE
        if (link?.linked != true) return FileState.LOCAL
        if (link.conflictAt != null) return FileState.CONFLICT
        if (link.acknowledged != row.audit.revision || link.pendingToken != null || db.journal().hasPending(id))
            return FileState.PENDING
        if (link.generation <= 0 || link.historyCursor != link.generation ||
            db.downloads().get(link.uid, id) != null) return FileState.INCOMPLETE
        return FileState.SYNCED
    }

    suspend fun status(): FileState = db.withTransaction {
        state(db.sync().profile(id), db.sync().metadata(id))
    }

    private suspend fun authorizeLocal(): Binding? {
        val link = db.sync().metadata(id)
        val status = state(db.sync().profile(id), link)
        if (status == FileState.DENIED || status == FileState.STALE || status == FileState.CONFLICT ||
            (member && status != FileState.SYNCED)) throw FileBlocked(status)
        return link
    }

    // Also used immediately before releasing the private staging file and before invoking Share.
    suspend fun authorize(): Binding? {
        val link = db.withTransaction { authorizeLocal() }
        if (!member) return null
        val grant = checkNotNull(link)
        confirmGrant(grant)
        return grant
    }

    /** Reuse the exact grant checked before the provider opened, even if Room has not
     * received a revocation or a newer grant yet. Never hold a Room transaction on the network. */
    suspend fun confirmGrant(grant: Binding) {
        val confirmed = try {
            verify(grant)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw FileBlocked(FileState.INCOMPLETE)
        }
        if (!confirmed) throw FileBlocked(FileState.DENIED)
        checkRelease(grant)
    }

    /** A document provider may block while opening. Recheck Room without another server read. */
    suspend fun checkRelease(grant: Binding?): Unit = db.withTransaction {
        val current = authorizeLocal()
        if (member && (grant == null || current == null || current.grantVersion != grant.grantVersion ||
                current.generation != grant.generation)) throw FileBlocked(FileState.STALE)
    }

    /** Read all required tables together. Encode only after releasing the SQLite transaction. */
    suspend fun write(
        output: OutputStream, filter: HistoryFilter, format: ExportFormat?, at: Instant = Instant.now()
    ) = withContext(Dispatchers.IO) {
        authorize()
        val job = coroutineContext.job
        val guard = { job.ensureActive(); requireActive() }
        val (snapshot, history, creators) = db.withTransaction {
            authorizeLocal()
            val snapshot = db.ledger().read(checkNotNull(db.sync().profile(id)))
            val events = if (format == null) db.journal().portableHistory(id) else emptyList()
            val creators = if (format != null) db.journal().creations(id) else emptyList()
            Triple(snapshot, events, creators)
        }
        guard()
        if (format == null) {
            BackupJson.write(output, snapshot, history, at, guard)
        } else {
            val actors = mutableMapOf<String, String>()
            val labels = mutableMapOf<String, String>()
            for (receipt in creators) if (actors.putIfAbsent(receipt.entryId, receipt.actor) == null)
                labels[receipt.actor] = receipt.label
            // A history download can change creator filters and text matches without editing the profile.
            if (actors != expected.creators || labels != expected.creatorLabels) throw FileBlocked(FileState.STALE)
            val profile = snapshot.domain().copy(creators = actors, creatorLabels = labels, rights = expected.rights)
            TransactionExport.write(output, profile, filter, format, at, guard)
        }
        guard()
        db.withTransaction { authorizeLocal() }
        Unit
    }
}
