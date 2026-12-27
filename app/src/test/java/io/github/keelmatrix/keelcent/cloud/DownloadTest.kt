package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val owner = "owner-A"
    private val cloud = RecordingRemote().apply { journaled = true }
    private lateinit var source: KeelDatabase
    private lateinit var db: KeelDatabase
    private lateinit var id: String
    private val transport = Pages(cloud)

    private inner class Pages(private val route: Remote) : PagedRemote, Remote by route {
        val reads = mutableListOf<Cursor>()
        val log = mutableListOf<String>()
        var beforeRows: suspend (Cursor?) -> Unit = {}
        var beforeEvents: suspend () -> Unit = {}
        var beforeCheck: suspend () -> Unit = {}
        var broken = false
        override suspend fun head(id: String): Head {
            beforeCheck()
            return route.heads().getValue(id)
        }

        override suspend fun rowPage(id: String, head: Head, since: Long, after: Cursor?, limit: Int): Page<Records> {
            beforeRows(after)
            val sorted = cloud.versioned(id).map { Cursor(it.value.first, it.key) to it.value.second }
                .filter { (key, _) -> key.generation in (since + 1)..head.generation &&
                    (after == null || key.generation > after.generation ||
                        key.generation == after.generation && key.key > after.key) }
                .sortedWith(compareBy({ it.first.generation }, { it.first.key })).take(minOf(limit, 4))
            reads.addAll(sorted.map { it.first })
            return Page(sorted.associate { (key, fields) ->
                val corrupt = broken && key.key.startsWith("entries_")
                key.key to if (corrupt) fields + ("payerId" to "gone") else fields
            }, sorted.lastOrNull()?.first)
        }

        override suspend fun eventPage(id: String, since: Long, through: Long, after: Cursor?, limit: Int):
            Page<List<LedgerEvent>> {
            beforeEvents()
            val rows = route.events(id, since, through).sortedWith(compareBy({ it.generation }, { it.eventId }))
                .filter { after == null || it.generation > after.generation ||
                    it.generation == after.generation && it.eventId > after.key }.take(1)
            log.addAll(rows.map { it.eventId })
            return Page(rows, rows.lastOrNull()?.let { Cursor(it.generation, it.eventId) })
        }
    }

    private suspend fun profile(database: KeelDatabase): Profile =
        LedgerStore(database, owner).profiles.first().single()

    private suspend fun edit(database: KeelDatabase, amount: Long) {
        val p = profile(database)
        LedgerStore(database, owner).change(p, Change.Save(p.entries.single().copy(amount = amount)))
    }

    @Before fun setup() = runBlocking(Dispatchers.IO) {
        source = KeelDatabase.open(context, "source.db")
        db = KeelDatabase.open(context, "cache.db")
        val store = LedgerStore(source, owner)
        id = store.create("Test", MoneyUnit.USD, "Wallet", 800)
        val p = profile(source)
        store.change(p, Change.Save(Entry("", Kind.EXPENSE, 125, p.categories.first { it.kind == Kind.EXPENSE },
            p.accounts.single().id, null, p.members.single().id, LocalDate.of(2024, 2, 29),
            LocalName("Test"), unit = MoneyUnit.USD)))
        val engine = SyncEngine(source, owner, cloud)
        engine.link(profile(source))
        check(engine.sync().isEmpty())
    }

    @After fun dispose() {
        db.close()
        source.close()
        context.deleteDatabase("cache.db")
        context.deleteDatabase("source.db")
    }

    @Test fun movedRowsAndReceiptsResumeAcrossGenerations() = runBlocking(Dispatchers.IO) {
        transport.beforeRows = { cursor -> if (cursor != null) throw IOException() }
        assertTrue(runCatching { SyncEngine(db, owner, transport).sync() }.exceptionOrNull() is IOException)
        assertEquals(4, db.downloads().get(owner, id)?.rows)
        assertTrue(LedgerStore(db, owner).profiles.first().isEmpty())
        edit(source, 155)
        SyncEngine(source, owner, cloud).sync()
        db.close()
        db = KeelDatabase.open(context, "cache.db")
        transport.beforeRows = {}
        transport.beforeEvents = { if (transport.log.isNotEmpty()) throw CancellationException() }
        assertTrue(runCatching { SyncEngine(db, owner, transport).sync() }.exceptionOrNull() is CancellationException)
        assertEquals(1, db.downloads().get(owner, id)?.events)
        assertNull(db.sync().profile(id))
        assertTrue(db.journal().portableHistory(id).isEmpty())
        transport.beforeEvents = {}
        val latest = cloud.heads().getValue(id)
        transport.beforeCheck = {
            transport.beforeCheck = {}
            val entry = profile(source).entries.single()
            val profile = checkNotNull(source.sync().profile(id))
            val rows = source.ledger().read(profile).records().toMutableMap()
            val key = "entries_" + entry.id
            val change = rows.getValue(key) + mapOf("amount" to 175L, "revision" to 3L)
            val header = "profiles_$id"
            cloud.push(id, latest.generation, newId(), rows.size,
                mapOf(header to (rows.getValue(header) + ("revision" to 4L)), key to change))
        }
        SyncEngine(db, owner, transport).sync()
        assertEquals(175L, profile(db).entries.single().amount)
        assertEquals(3, db.journal().portableHistory(id).size)
        assertEquals(transport.reads.distinct(), transport.reads)
        assertEquals(transport.log.distinct(), transport.log)
        assertNull(db.downloads().get(owner, id))
    }

    @Test fun revokedUnboundMemberCannotInstallOrResume() = runBlocking(Dispatchers.IO) {
        val member = Participant("reader", "member@example.invalid", owner, id, setOf(Right.VIEW),
            true, null, "invite", 2L)
        val route = Pages(cloud.asMember(member, false))
        route.beforeCheck = {
            db.authorizeMemberships(member.uid, listOf(member.copy(changed = 3L, active = false))) { true }
        }
        assertTrue(runCatching { SyncEngine(db, member.uid, route).sync() }.isFailure)
        assertNull(db.sync().profile(id))
        assertTrue(db.downloads().list(member.uid).isEmpty())
        assertEquals(0, db.downloads().count(member.uid, id))
        assertTrue(db.journal().portableHistory(id).isEmpty())
    }

    @Test fun badDeltaAndTransactionAbortLeaveExistingSnapshotIntact() = runBlocking(Dispatchers.IO) {
        val sync = SyncEngine(db, owner, transport)
        sync.sync()
        edit(source, 177)
        SyncEngine(source, owner, cloud).sync()
        transport.broken = true
        assertTrue(runCatching { sync.sync() }.isFailure)
        assertEquals(125L, profile(db).entries.single().amount)
        transport.broken = false
        edit(source, 181)
        SyncEngine(source, owner, cloud).sync()
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER interrupt BEFORE INSERT ON journal BEGIN SELECT RAISE(ABORT, 'test'); END")
        assertTrue(runCatching { sync.sync() }.isFailure)
        assertEquals(125L, profile(db).entries.single().amount)
        assertEquals(1, db.journal().portableHistory(id).size)
        assertEquals(1L, db.sync().metadata(id)?.generation)
        val reads = transport.reads.size
        sql.execSQL("DROP TRIGGER interrupt")
        sync.sync()
        assertEquals(reads, transport.reads.size)
        assertEquals(181L, profile(db).entries.single().amount)
        assertEquals(3, db.journal().portableHistory(id).size)
    }

    @Test fun keepLocalAlsoInstallsNewRemotePostingAndReceipt() = resolveWithNewPosting(true)
    @Test fun keepRemoteAlsoInstallsNewRemotePostingAndReceipt() = resolveWithNewPosting(false)

    private fun resolveWithNewPosting(keepLocal: Boolean) = runBlocking(Dispatchers.IO) {
        val sync = SyncEngine(db, owner, transport)
        sync.sync()
        edit(db, 150)
        edit(source, 180)
        val src = profile(source)
        LedgerStore(source, owner).change(src, Change.Save(src.entries.single().copy(
            id = "", revision = 0, amount = 25, note = LocalName("Independent"))))
        SyncEngine(source, owner, cloud).sync()
        val choice = sync.sync().single()
        sync.resolve(choice, keepLocal)
        val result = LedgerStore(db, owner).profiles.first().single { it.id == id }
        assertEquals(if (keepLocal) 625L else 595L, result.balances[MoneyUnit.USD])
        val other = result.entries.single { it.note.en == "Independent" }
        assertEquals(1, db.journal().history(id, other.id).first().size)
        assertTrue(db.downloads().list(owner).isEmpty())
    }

    @Test fun offlineConflictReusesDeltaAndDoesNotDiscardLocalEdits() = runBlocking(Dispatchers.IO) {
        val sync = SyncEngine(db, owner, transport)
        sync.sync()
        transport.reads.clear()
        edit(source, 155)
        SyncEngine(source, owner, cloud).sync()
        transport.beforeEvents = { throw IOException("Offline") }
        assertTrue(runCatching { sync.sync() }.isFailure)
        edit(db, 135)
        transport.beforeEvents = {}
        val conflict = sync.sync().single()
        assertEquals(135L, profile(db).entries.single().amount)
        assertEquals(155L, conflict.remote.entries.single().amount)
        assertEquals(2, transport.reads.size)
        sync.resolve(conflict, keepLocal = false)
        assertEquals(2, transport.reads.size)
        assertEquals(155L, LedgerStore(db, owner).profiles.first().single { it.id == id }.entries.single().amount)
        assertNull(db.downloads().get(owner, id))
    }
}
