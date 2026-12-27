package io.github.keelmatrix.keelcent.portability

import android.content.Intent
import android.net.Uri
import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.Binding
import io.github.keelmatrix.keelcent.storage.Download
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** File-backed Room and simulated server decisions. No Firebase project or personal data involved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PortableStoreTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var db: KeelDatabase
    private val database = "portable-store.db"
    private val viewer = "synthetic-viewer"
    private val owner = "synthetic-owner"
    private val filter = HistoryFilter()
    private val target = Uri.parse("content://test.documents/selected/file")
    private val date = Instant.parse("2026-05-02T09:00:00Z")

    @Before fun open() { db = KeelDatabase.open(app, database) }

    @After fun close() {
        db.close()
        app.deleteDatabase(database)
    }

    private suspend fun create(uid: String? = viewer, name: String = "One"): Profile {
        val ledger = LedgerStore(db, uid, "Ledger author")
        val id = ledger.create(name, MoneyUnit.USD, "Wallet", 0L)
        val p = ledger.profiles.first().single { it.id == id }
        ledger.change(p, Change.Save(Entry("", Kind.EXPENSE, 137L, p.categories.first { it.kind == Kind.EXPENSE },
            p.accounts.single().id, null, p.members.single().id, LocalDate.of(2024, 6, 10), LocalName("Entry $name"),
            zone = "UTC", unit = p.unit)))
        return ledger.profiles.first().single { it.id == id }
    }

    private suspend fun shared(): Pair<Profile, Binding> {
        val source = create()
        val grant = Binding(source.id, viewer, linked = true, generation = 7, historyCursor = 7,
            acknowledged = source.revision, sharedOwner = owner, rights = "VIEW,EXPORT", grantVersion = 4)
        db.sync().put(grant)
        return LedgerStore(db, viewer).profiles.first().single() to grant
    }

    private suspend fun blocked(expected: FileState, block: suspend () -> Unit) {
        try {
            block()
            fail("Unauthorized file operation succeeded")
        } catch (e: FileBlocked) {
            assertEquals(expected, e.state)
        }
    }

    @Test fun workspaceAndLiveRevisionAreRequiredEvenWhenCallerProvidesAProfile() = runBlocking(Dispatchers.IO) {
        val p = create()
        val store = PortableStore(db, viewer, p, { true })
        assertEquals(FileState.LOCAL, store.status())
        val output = ByteArrayOutputStream()
        val attempts = listOf(
            PortableStore(db, null, p, { true }),
            PortableStore(db, "intruder", p.copy(viewerKey = "user:intruder"), { true }),
            PortableStore(db, viewer, p.copy(ownerUid = owner), { true }),
            PortableStore(db, viewer, p.copy(deleted = true), { true }),
            PortableStore(db, viewer, p.copy(rights = setOf(Right.VIEW)), { true }),
            PortableStore(db, viewer, p, { false })
        )
        for (access in attempts) blocked(FileState.DENIED) { access.write(output, filter, ExportFormat.JSON) }
        LedgerStore(db, viewer).change(p, Change.Rename("Renamed"))
        blocked(FileState.STALE) { store.write(output, filter, null) }
        assertEquals(0, output.size())
    }

    @Test fun historyArrivingAfterPreviewCannotChangeAFilteredSelection() = runBlocking(Dispatchers.IO) {
        val p = create()
        val stale = p.copy(creators = emptyMap(), creatorLabels = emptyMap())
        val target = ByteArrayOutputStream()
        blocked(FileState.STALE) {
            PortableStore(db, viewer, stale, { true }).write(target, HistoryFilter(search = "author"), ExportFormat.JSON)
        }
        assertEquals(0, target.size())
    }

    @Test fun liveGrantRequiredForBothExportsAndBackups() = runBlocking(Dispatchers.IO) {
        val (p, grant) = shared()
        assertTrue(p.mayExport())
        assertFalse(p.copy(rights = setOf(Right.EXPORT)).mayExport())
        assertFalse(p.copy(rights = setOf(Right.VIEW)).mayExport())
        val output = ByteArrayOutputStream()
        val denied = PortableStore(db, viewer, p, { true }) { false }
        assertEquals(FileState.SYNCED, denied.status())
        for (format in listOf(null, ExportFormat.CSV_COMMA, ExportFormat.JSON)) {
            blocked(FileState.DENIED) { denied.write(output, filter, format) }
        }
        val offline = PortableStore(db, viewer, p, { true }) { throw IOException() }
        blocked(FileState.INCOMPLETE) { offline.authorize() }
        var calls = 0
        val store = PortableStore(db, viewer, p, { true }) { calls++; it == grant }
        for (invalid in listOf(grant.copy(rights = "VIEW"), grant.copy(rights = "EXPORT"),
            grant.copy(linked = false), grant.copy(sharedOwner = "other"), grant.copy(blocked = true))) {
            db.sync().put(invalid)
            blocked(FileState.DENIED) { store.write(output, filter, null) }
        }
        assertEquals(0, calls)
        assertEquals(0, output.size())
        db.sync().put(grant)
        store.write(output, filter, ExportFormat.JSON)
        assertTrue(calls > 0)
        assertEquals(1, JSONObject(output.toString("UTF-8")).getInt("count"))
    }

    @Test fun sharedBackupCannotClaimCompletionDuringADurableDownload() = runBlocking(Dispatchers.IO) {
        val (p, grant) = shared()
        val store = PortableStore(db, viewer, p, { true }) { true }
        db.downloads().put(Download(viewer, p.id, owner, grant.grantVersion, 7L, 7L, 9L, "next", 20))
        assertEquals(FileState.INCOMPLETE, store.status())
        blocked(FileState.INCOMPLETE) { store.authorize() }
        db.downloads().discard(viewer, p.id)
        assertEquals(FileState.SYNCED, store.status())
    }

    @Test fun staleOrRevokedGrantWhileCheckingServerCannotReleaseData() = runBlocking(Dispatchers.IO) {
        val (p, grant) = shared()
        val output = ByteArrayOutputStream()
        for (next in listOf(grant.copy(grantVersion = 5), grant.copy(generation = 8, historyCursor = 8))) {
            db.sync().put(grant)
            val raced = PortableStore(db, viewer, p, { true }) { db.sync().put(next); true }
            blocked(FileState.STALE) { raced.write(output, filter, ExportFormat.JSON) }
        }
        db.sync().put(grant)
        val revoked = PortableStore(db, viewer, p, { true }) { db.sync().block(viewer, owner, p.id); true }
        blocked(FileState.DENIED) { revoked.write(output, filter, null) }
        assertEquals(0, output.size())
    }

    @Test fun sharedPendingReceiptsIncompleteDownloadsAndConflictsStayPrivate() = runBlocking(Dispatchers.IO) {
        val (p, grant) = shared()
        val store = PortableStore(db, viewer, p, { true }) { error("Must reject locally first") }
        val output = ByteArrayOutputStream()
        for ((link, state) in listOf(
            grant.copy(historyCursor = 3) to FileState.INCOMPLETE,
            grant.copy(generation = 0L, historyCursor = 0L) to FileState.INCOMPLETE,
            grant.copy(acknowledged = p.revision - 1) to FileState.PENDING,
            grant.copy(pendingToken = "unacknowledged") to FileState.PENDING,
            grant.copy(conflictAt = 123L) to FileState.CONFLICT
        )) {
            db.sync().put(link)
            assertEquals(state, store.status())
            blocked(state) { store.write(output, filter, null) }
        }
        db.sync().put(grant)
        val creation = db.journal().portableHistory(p.id).single()
        db.journal().add(creation.copy(seq = 0, eventId = UUID.randomUUID().toString(), generation = 0L))
        assertEquals(FileState.PENDING, store.status())
        blocked(FileState.PENDING) { store.write(output, filter, ExportFormat.CSV_SEMICOLON) }
        assertEquals(0, output.size())
    }

    @Test fun backupAndExportReadOnlyCurrentRoomRowsAndExcludeRejectedJournalEvents() = runBlocking(Dispatchers.IO) {
        val p = create(null)
        val unrelated = create(null, "Two")
        val creation = db.journal().portableHistory(p.id).single()
        db.journal().add(creation.copy(seq = 0, eventId = UUID.randomUUID().toString(), label = "Rejected",
            afterJson = "never serialize this", generation = -2L))
        assertEquals(2, db.journal().history(p.id, creation.entryId).first().size)
        assertEquals(listOf(creation), db.journal().portableHistory(p.id))
        val store = PortableStore(db, null, p.copy(entries = unrelated.entries), { true })
        val bytes = ByteArrayOutputStream()
        store.write(bytes, HistoryFilter(search = "no matches"), null, date)
        val archive = BackupJson.read(bytes.toByteArray().inputStream())
        assertEquals("Entry One", archive.snapshot.entries.single().note)
        assertEquals(creation.label, archive.events.single().label)
        assertFalse(bytes.toString("UTF-8").contains("Rejected"))
        assertFalse(bytes.toString("UTF-8").contains(unrelated.id))
        bytes.reset()
        store.write(bytes, filter, ExportFormat.JSON)
        val row = JSONObject(bytes.toString("UTF-8")).getJSONArray("transactions").getJSONObject(0)
        assertEquals("Entry One", row.getString("note"))
        assertEquals("Ledger author", row.getJSONObject("creator").getString("label"))
    }

    @Test fun cancellationAndSecondAuthorizationFailureLeaveStagingEmpty() = runBlocking(Dispatchers.IO) {
        val (p, _) = shared()
        val cache = File(app.cacheDir, "stage-test").apply { mkdirs() }
        val io = DocumentIO(app.contentResolver, cache)
        var calls = 0
        val revoked = PortableStore(db, viewer, p, { true }) { ++calls == 1 }
        blocked(FileState.DENIED) { io.save(target, revoked, filter, ExportFormat.JSON) { true } }
        assertEquals(2, calls)
        val allowed = PortableStore(db, viewer, p, { true }) { true }
        blocked(FileState.DENIED) { io.save(target, allowed, filter, null) { false } }
        val cancelled = PortableStore(db, viewer, p, { true }) { throw CancellationException("cancelled") }
        try {
            io.save(target, cancelled, filter, ExportFormat.CSV_COMMA) { true }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertTrue(cache.listFiles()!!.isEmpty())
        }
    }

    @Test fun restoreNameMatchesCaseInsensitiveConfirmationAndPreservesWholeEmoji() {
        // Unicode lowercasing expands the dotted capital I but ignoreCase compares it as one character.
        val names = listOf("istanbul", "ISTANBUL (2)")
        assertEquals("İstanbul (3)", suggestRestoreName("İstanbul", names))
        val stem = "Я".repeat(31)
        val name = stem + "💰"
        assertEquals(stem + " (2)", suggestRestoreName(name, listOf(name)))
    }

    @Test fun membershipChangeWhileProviderOpensStopsReleaseBeforeFirstByte() = runBlocking(Dispatchers.IO) {
        val (p, grant) = shared()
        val cache = File(app.cacheDir, "provider-delay").apply { mkdirs() }
        val io = DocumentIO(app.contentResolver, cache) { 0L }
        val bytes = ByteArrayOutputStream()
        var checks = 0
        val store = PortableStore(db, viewer, p, { true }) { checks++; true }
        val resolver = shadowOf(app.contentResolver)
        for ((next, expected) in listOf(
            grant.copy(grantVersion = grant.grantVersion + 1) to FileState.STALE,
            grant.copy(blocked = true) to FileState.DENIED
        )) {
            db.sync().put(grant)
            resolver.registerOutputStreamSupplier(target) {
                // A listener updates Room before the screen has seen the change.
                runBlocking { db.sync().put(next) }
                bytes
            }
            blocked(expected) { io.save(target, store, filter, ExportFormat.JSON) { true } }
            assertEquals(0, bytes.size())
            assertTrue(cache.listFiles()!!.isEmpty())
        }
        db.sync().put(grant)
        resolver.registerOutputStreamSupplier(target) { bytes }
        io.save(target, store, filter, ExportFormat.JSON) { true }
        assertEquals(1, JSONObject(bytes.toString("UTF-8")).getInt("count"))
        assertEquals(6, checks) // local denial takes precedence, and a fast open needs no extra network check
    }

    @Test fun delayedOpenRechecksTheOriginalServerGrantEvenWhenRoomLooksCurrent() = runBlocking(Dispatchers.IO) {
        val (p, grant) = shared()
        val cache = File(app.cacheDir, "slow-provider").apply { mkdirs() }
        var now = 0L
        val io = DocumentIO(app.contentResolver, cache) { now }

        suspend fun attempt(wait: Long, decision: FileState?, current: Binding?, format: ExportFormat?) {
            val bytes = ByteArrayOutputStream()
            var checks = 0
            var opened = false
            val store = PortableStore(db, viewer, p, { true }) { checked ->
                checks++
                assertEquals(grant, checked)
                when {
                    !opened -> true
                    current == null -> throw IOException()
                    else -> current == checked
                }
            }
            shadowOf(app.contentResolver).registerOutputStreamSupplier(target) {
                opened = true
                now += wait
                bytes
            }
            suspend fun save() = io.save(target, store, filter, format) { true }
            if (decision == null) {
                save()
                assertTrue(bytes.size() > 0)
            } else {
                blocked(decision) { save() }
                assertEquals(0, bytes.size())
            }
            assertEquals(if (wait >= 1_000L) 3 else 2, checks)
            assertTrue(cache.listFiles()!!.isEmpty())
        }

        attempt(999L, null, grant, ExportFormat.JSON)
        attempt(1_000L, null, grant, null)
        attempt(1_000L, FileState.DENIED, grant.copy(rights = "VIEW"), ExportFormat.JSON)
        attempt(30_000L, FileState.DENIED, grant.copy(grantVersion = 8L), null)
        attempt(1_500L, FileState.DENIED, grant.copy(generation = 8L), ExportFormat.CSV_COMMA)
        attempt(1_500L, FileState.INCOMPLETE, null, ExportFormat.CSV_SEMICOLON)
    }

    @Test fun accountSwitchCancellationAndWriteFailureLeaveNoPrivateStaging() = runBlocking(Dispatchers.IO) {
        val (p, _) = shared()
        val cache = File(app.cacheDir, "provider-failure").apply { mkdirs() }
        var now = 0L
        val io = DocumentIO(app.contentResolver, cache) { now }
        val bytes = ByteArrayOutputStream()
        var uid = viewer
        var checks = 0
        val store = PortableStore(db, viewer, p, { uid == viewer }) { checks++; true }
        val resolver = shadowOf(app.contentResolver)
        resolver.registerOutputStreamSupplier(target) {
            uid = "another-user"
            now += 5_000L
            bytes
        }
        blocked(FileState.DENIED) { io.save(target, store, filter, ExportFormat.JSON) { true } }
        assertEquals(2, checks)

        uid = viewer
        var opened = false
        val cancelled = PortableStore(db, viewer, p, { true }) {
            if (opened) throw CancellationException("cancelled")
            true
        }
        resolver.registerOutputStreamSupplier(target) { now += 2_000L; opened = true; bytes }
        try {
            io.save(target, cancelled, filter, ExportFormat.JSON) { true }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(0, bytes.size())
        }

        var closed = false
        resolver.registerOutputStreamSupplier(target) {
            object : java.io.OutputStream() {
                override fun write(value: Int) { throw IOException("provider failed") }
                override fun close() { closed = true }
            }
        }
        try {
            io.save(target, store, filter, ExportFormat.JSON) { true }
            fail("Provider failure must propagate")
        } catch (_: IOException) {
            assertTrue(closed)
        }
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test fun longCopyStopsAfterObservedRevocationWithoutPollingFirestore() = runBlocking(Dispatchers.IO) {
        val (profile, _) = shared()
        db.withTransaction {
            val sample = db.ledger().entries(profile.id).single()
            repeat(180) { i ->
                db.ledger().putEntry(sample.copy(id = UUID(0L, i.toLong()).toString(), note = "X".repeat(500)))
            }
        }
        val p = LedgerStore(db, viewer).profiles.first().single()
        val cache = File(app.cacheDir, "long-copy").apply { mkdirs() }
        var now = 0L
        val io = DocumentIO(app.contentResolver, cache) { now }
        var checks = 0
        val store = PortableStore(db, viewer, p, { true }) { checks++; true }
        val written = object : ByteArrayOutputStream() {
            override fun write(data: ByteArray, offset: Int, count: Int) {
                super.write(data, offset, count)
                now += 1_000L
                runBlocking { db.sync().block(viewer, owner, p.id) }
            }
        }
        shadowOf(app.contentResolver).registerOutputStreamSupplier(target) { written }
        blocked(FileState.DENIED) { io.save(target, store, filter, ExportFormat.JSON) { true } }
        assertEquals(2, checks)
        assertTrue(written.size() in 1..65_536) // the first accepted block cannot be recalled
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Suppress("DEPRECATION")
    @Test fun documentPickerAndShareUseContentUrisAndReadOnlyGrants() {
        for (format in listOf(null, ExportFormat.JSON, ExportFormat.CSV_COMMA, ExportFormat.CSV_SEMICOLON)) {
            val mime = if (format == null || format == ExportFormat.JSON) "application/json" else "text/csv"
            val name = format?.let { TransactionExport.filename(it, filter, date) } ?: backupName(date)
            val create = createFileIntent(name, format)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, create.action)
            assertTrue(create.hasCategory(Intent.CATEGORY_OPENABLE))
            assertEquals(name, create.getStringExtra(Intent.EXTRA_TITLE))
            assertEquals(mime, create.type)
            val chooser = shareFileIntent(target, format)
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals(mime, send.type)
            assertEquals(target, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals(target, send.clipData!!.getItemAt(0).uri)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
        }
        assertThrows(IllegalArgumentException::class.java) {
            shareFileIntent(Uri.parse("file:///storage/blocked"), ExportFormat.JSON)
        }
    }
}
