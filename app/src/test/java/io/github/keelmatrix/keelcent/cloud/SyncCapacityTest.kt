package io.github.keelmatrix.keelcent.cloud

import android.content.Context
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import io.github.keelmatrix.keelcent.storage.Download
import io.github.keelmatrix.keelcent.storage.DownloadEvent
import io.github.keelmatrix.keelcent.storage.DownloadRow
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncCapacityTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun capacity(instant: String) = SyncCapacity(
        app.getSharedPreferences("quota-test", Context.MODE_PRIVATE),
        Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)
    )

    @Test fun onlyResourceExhaustionDefersTheDatabase() {
        val exhausted = FirebaseFirestoreException("Busy", Code.RESOURCE_EXHAUSTED)
        assertTrue(exhausted.isQuotaFailure())
        assertTrue(PartialSync(emptyList(), PartialSync(emptyList(), exhausted)).isQuotaFailure())
        for (other in listOf(Code.PERMISSION_DENIED, Code.UNAVAILABLE, Code.DEADLINE_EXCEEDED, Code.ABORTED)) {
            assertFalse(FirebaseFirestoreException("RESOURCE_EXHAUSTED", other).isQuotaFailure())
        }
        assertFalse(IOException("RESOURCE_EXHAUSTED").isQuotaFailure())
    }

    @Test fun deadlinePersistsThroughReopenAndRespectsPacificCalendar() = runBlocking {
        val first = capacity("2024-03-10T08:01:00Z").defer()
        assertEquals(Instant.parse("2024-03-11T07:10:00Z").toEpochMilli(), first)
        val reopened = capacity("2024-03-11T07:05:00Z")
        assertEquals(first, reopened.observe().first())
        assertEquals(first, reopened.defer())
        assertNull(capacity("2024-03-11T07:10:00Z").observe().first())
        val later = capacity("2024-11-03T07:01:00Z").defer()
        assertEquals(Instant.parse("2024-11-04T08:10:00Z").toEpochMilli(), later)
        val retry = capacity("2024-11-03T20:00:00Z")
        retry.retryNow(first)
        assertEquals(later, retry.retryAt)
        retry.retryNow(later)
        assertNull(capacity("2024-11-03T20:01:00Z").retryAt)
    }

    private val transfer = Download("viewer", "trip", "owner", 31, 0, 0, 6, "operation", 10_000,
        rows = 500, events = 125)

    @Test fun progressNeverTreatsADeltaAsAnEntireProfile() {
        assertNull(emptyList<Download>().progress())
        assertEquals(DownloadProgress(1, 500, 10_000, 125, false), listOf(transfer).progress())
        val delta = transfer.copy(profileId = "second", since = 5, rows = 7, events = 1, rowsDone = true)
        assertEquals(DownloadProgress(2, 507, null, 126, false), listOf(transfer, delta).progress())
        assertEquals(DownloadProgress(1, 7, null, 1, true), listOf(delta).progress())
        assertNull(listOf(transfer.copy(expected = INITIAL_UPLOAD_COUNT)).progress()?.total)
    }

    @Test fun refusedListenerWaitsForRecoveryAndWorkerFindsUnboundStage() = runBlocking(Dispatchers.IO) {
        val name = "quota-watch.db"
        val db = KeelDatabase.open(app, name)
        try {
            val refusal = CompletableDeferred<Unit>()
            var calls = 0
            val headers = mapOf("trip" to Head(5, "next", 12))
            val remote = object : Remote {
                override fun watch() = flow {
                    if (++calls == 1) throw FirebaseFirestoreException("Busy", Code.RESOURCE_EXHAUSTED)
                    emit(headers)
                }
                override suspend fun heads() = error("Unexpected duplicate discovery")
                override suspend fun admin() = false
                override suspend fun rows(id: String, head: Head, since: Long) = error("Unexpected pull")
                override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records) =
                    error("Unexpected push")
            }
            val group = SyncGroup(app, db, "viewer", remote, { true })
            db.downloads().put(transfer.copy(uid = "other"))
            assertFalse(group.hasWork())
            db.downloads().put(transfer.copy(owner = "viewer", grantVersion = 0))
            assertTrue(group.hasWork())
            assertEquals(listOf(transfer).progress(), group.progress.first())
            val enabled = flow {
                emit(false)
                assertEquals(0, calls)
                emit(true)
                refusal.await()
                emit(false)
                assertEquals(1, calls)
                emit(true)
            }
            val received = withTimeout(10_000) {
                group.watch(enabled) { refusal.complete(Unit) }.first()
            }
            assertEquals(headers, received)
            assertEquals(2, calls)
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun revocationDiscardsPartialHistoryBeforeAnyLocalProfileExists() = runBlocking(Dispatchers.IO) {
        val name = "quota-membership.db"
        val db = KeelDatabase.open(app, name)
        try {
            val grant = Participant("viewer", "viewer@example.org", "owner", "trip",
                setOf(Right.VIEW), true, null, "test", 31)
            val downloads = db.downloads()
            downloads.put(transfer)
            downloads.putRows(listOf(DownloadRow("viewer", "trip", "row", "{}")))
            downloads.putEvents(listOf(DownloadEvent("viewer", "trip", "event", "record",
                "actor", "creator", 1, null, "{}", 1)))
            downloads.put(transfer.copy(uid = "other"))
            downloads.put(transfer.copy(owner = "viewer", profileId = "personal"))
            assertNull(db.sync().metadata("trip"))
            assertTrue(db.authorizeMemberships("viewer", listOf(grant.copy(changed = 30))) { true }.isEmpty())
            assertEquals(1, downloads.count("viewer", "trip"))
            assertTrue(downloads.orphan("viewer", "trip"))
            assertEquals(grant, db.authorizeMemberships("viewer", listOf(grant)) { true }["trip"])
            val revoked = grant.copy(changed = 32, rights = emptySet())
            assertTrue(db.authorizeMemberships("viewer", listOf(revoked)) { true }.isEmpty())
            assertNull(downloads.get("viewer", "trip"))
            assertEquals(0, downloads.count("viewer", "trip"))
            assertFalse(downloads.orphan("viewer", "trip"))
            assertNotNull(downloads.get("other", "trip"))
            assertNotNull(downloads.get("viewer", "personal"))
            downloads.put(transfer)
            db.authorizeMemberships("viewer", emptyList()) { true }
            assertNull(downloads.get("viewer", "trip"))
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }
}
