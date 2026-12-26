package io.github.keelmatrix.keelcent.cloud

import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Two independent installs, one authenticated owner, and deterministic remote failures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncTest {
    private val owner = "owner-A"
    private val remote = RecordingRemote()
    private lateinit var a: Device
    private lateinit var b: Device

    private inner class Device(private val file: String) {
        private val context = RuntimeEnvironment.getApplication()
        private var db = KeelDatabase.open(context, file)
        val local get() = LedgerStore(db)
        val other get() = LedgerStore(db, "other-B")
        val signedIn get() = LedgerStore(db, owner)
        var engine = SyncEngine(db, owner, remote)
            private set

        fun restart() {
            db.close()
            db = KeelDatabase.open(context, file)
            engine = SyncEngine(db, owner, remote)
        }

        fun dispose() {
            db.close()
            context.deleteDatabase(file)
        }

        suspend fun profile(id: String) = signedIn.profiles.first().single { it.id == id }

        suspend fun update(id: String, change: Change): Profile {
            signedIn.change(profile(id), change)
            return profile(id)
        }

        suspend fun sync() {
            assertTrue(engine.sync().isEmpty())
        }
    }

    @Before
    fun start() {
        a = Device("a.db")
        b = Device("b.db")
    }

    @After
    fun finish() {
        a.dispose()
        b.dispose()
    }

    private suspend fun localExpense(): Profile {
        val id = a.local.create("Holiday", MoneyUnit.USD, "Card", 10_000L)
        val p = a.local.profiles.first().single { it.id == id }
        val expense = Entry(
            id = "", kind = Kind.EXPENSE, amount = 625L, unit = MoneyUnit.EUR,
            quotes = mapOf(MoneyUnit.USD to Quote(750L, "1.2")),
            accountId = p.accounts.single().id, toAccountId = null,
            memberId = p.members.single().id, category = p.categories.first { it.icon == Symbol.GROCERIES },
            date = LocalDate.of(2026, 4, 4), time = LocalTime.of(22, 5), zone = "Asia/Almaty",
            note = LocalName("Хлеб")
        )
        a.local.change(p, Change.Save(expense))
        return a.local.profiles.first().single { it.id == id }
    }

    private suspend fun paired(): String {
        val origin = localExpense()
        a.signedIn.claim(origin)
        a.engine.link(origin)
        a.sync()
        b.sync()
        val received = b.profile(origin.id)
        assertEquals(origin.entries.single(), received.entries.single())
        assertEquals(9_250L, received.balances.getValue(MoneyUnit.USD))
        return origin.id
    }

    @Test
    fun associationAndVisibility() = runBlocking(Dispatchers.IO) {
        val local = localExpense()
        val privateId = a.signedIn.create("Private", MoneyUnit.KZT, "Wallet", 90L)
        a.sync()
        assertTrue(remote.heads().isEmpty())
        assertEquals(listOf(privateId), a.signedIn.profiles.first().map { it.id })
        assertTrue(a.other.profiles.first().isEmpty())
        assertTrue(runCatching { a.engine.link(local) }.isFailure)
        assertTrue(runCatching { a.signedIn.change(local, Change.Delete(true)) }.isFailure)
        assertEquals(listOf(local.id), a.local.profiles.first().map { it.id })
        a.signedIn.claim(local)
        assertTrue(runCatching { a.other.claim(local) }.isFailure)
        assertTrue(a.local.profiles.first().isEmpty())
        assertEquals(setOf(local.id, privateId), a.signedIn.profiles.first().map { it.id }.toSet())
        a.sync()
        assertTrue(remote.heads().isEmpty())
        a.engine.link(local)
        a.sync()
        assertEquals(setOf(local.id), remote.heads().keys)
        a.restart()
        assertTrue(a.other.profiles.first().isEmpty())
        assertTrue(a.local.profiles.first().isEmpty())
        val linked = a.profile(local.id)
        assertTrue(runCatching { a.other.change(linked, Change.Rename("Unauthorized")) }.isFailure)
        assertTrue(runCatching { a.local.change(linked, Change.Delete(true)) }.isFailure)
        assertEquals(linked, a.profile(local.id))
        b.sync()
        assertEquals(listOf(local.id), b.signedIn.profiles.first().map { it.id })
        assertTrue(b.local.profiles.first().isEmpty())
        assertTrue(b.other.profiles.first().isEmpty())
    }

    @Test
    fun lostAckAfterOfflineRestart() = runBlocking(Dispatchers.IO) {
        val id = paired()
        val before = remote.heads().getValue(id)
        val pending = a.update(id, Change.Rename("Offline title"))
        a.restart() // no chance to enqueue another foreground change
        remote.dropNextAck = true
        runCatching { a.engine.sync() }
        assertFalse(remote.dropNextAck)
        val accepted = remote.heads().getValue(id)
        assertEquals(before.generation + 1, accepted.generation)
        a.restart()
        a.sync()
        a.sync()
        b.sync()
        assertEquals(accepted, remote.heads().getValue(id))
        assertEquals(2, remote.commits.size)
        assertEquals(pending.name, b.profile(id).name)
        assertEquals(pending.entries, b.profile(id).entries)
    }

    @Test
    fun incrementalChangesAndRecovery() = runBlocking(Dispatchers.IO) {
        val id = paired()
        val start = remote.heads().getValue(id)
        val original = a.profile(id).entries.single()
        val adjusted = original.copy(amount = 1_000, quotes = mapOf(MoneyUnit.USD to Quote(1_200L, "1.2")))
        a.update(id, Change.Save(adjusted))
        a.sync()
        val delta = remote.commits.last()
        assertTrue("Changed entry missing", "entries_${original.id}" in delta)
        assertFalse(delta.any { it.startsWith("categories_") })
        remote.pulls.clear()
        b.sync()
        assertEquals(listOf(start.generation), remote.pulls.map { it.since })
        assertEquals(delta, remote.pulls.single().keys)
        val updated = b.profile(id)
        assertEquals(8_800L, updated.balances.getValue(MoneyUnit.USD))
        assertEquals(original.id, updated.entries.single().id)

        b.update(id, Change.Trash(updated.entries.single(), true))
        b.sync()
        a.sync()
        val inTrash = a.profile(id)
        assertTrue(inTrash.entries.isEmpty())
        assertEquals(10_000L, inTrash.balances.getValue(MoneyUnit.USD))
        a.update(id, Change.Trash(inTrash.trash.single(), false))
        a.update(id, Change.Group(original.category.copy(archived = true)))
        a.sync()
        b.restart()
        b.sync()
        val restored = b.profile(id)
        assertTrue(restored.entries.single().category.archived)
        assertTrue(restored.trash.isEmpty())
        assertEquals(8_800L, restored.balances.getValue(MoneyUnit.USD))
    }

    @Test
    fun corruptDownloadRollsBack() = runBlocking(Dispatchers.IO) {
        val id = paired()
        val initial = b.profile(id)
        val cursor = remote.heads().getValue(id).generation
        a.update(id, Change.Rename("Changed on A"))
        val note = initial.entries.single().copy(note = LocalName("Updated"))
        val latest = a.update(id, Change.Save(note))
        a.sync()
        remote.breakAccountLink = true
        runCatching { b.engine.sync() }
        assertTrue(remote.corrupted)
        b.restart()
        assertEquals(initial, b.profile(id))
        remote.breakAccountLink = false
        b.sync()
        assertEquals(cursor, remote.pulls.last().since)
        assertEquals(latest.name, b.profile(id).name)
        assertEquals(latest.entries, b.profile(id).entries)
    }

    @Test
    fun oneFailedDownloadDoesNotMaskAnotherConflict() = runBlocking(Dispatchers.IO) {
        val id = paired()
        a.update(id, Change.Rename("New server title"))
        b.update(id, Change.Rename("Keep my edits"))
        a.sync()
        val unavailable = UUID.randomUUID().toString()
        val heads = remote.heads() + (unavailable to Head(1, UUID.randomUUID().toString(), 2))
        val failure = runCatching { b.engine.reconcile(heads) }.exceptionOrNull()
        assertEquals(id, (failure as PartialSync).conflicts.single().profileId)
        assertEquals("Keep my edits", b.profile(id).name.en)
        assertEquals(id, b.engine.sync().single().profileId)
    }

    @Test
    fun keepLocalConflict() = runBlocking(Dispatchers.IO) { verifyConflict(keepLocal = true) }

    @Test
    fun keepServerConflict() = runBlocking(Dispatchers.IO) { verifyConflict(keepLocal = false) }

    private suspend fun verifyConflict(keepLocal: Boolean) {
        val id = paired()
        suspend fun edit(device: Device, note: String, value: Long) {
            val entry = device.profile(id).entries.single()
            device.update(id, Change.Save(entry.copy(note = LocalName(note), amount = value,
                quotes = mapOf(MoneyUnit.USD to Quote(value + 100L)))))
        }
        edit(a, "A", 800L)
        edit(b, "B", 900L)
        a.sync()
        assertEquals(1, b.engine.sync().size)
        assertEquals("B", b.profile(id).entries.single().note.en)
        b.restart()
        val engine = b.engine
        val conflict = engine.sync().single()
        assertEquals(id, conflict.profileId)
        assertEquals("B", conflict.local.entries.single().note.en)
        assertEquals("A", conflict.remote.entries.single().note.en)
        engine.resolve(conflict, keepLocal)
        b.sync()
        a.sync()
        val winningNote = if (keepLocal) "B" else "A"
        assertEquals(winningNote, a.profile(id).entries.single().note.en)
        assertEquals(winningNote, b.profile(id).entries.single().note.en)
        b.restart()
        val copies = b.signedIn.profiles.first()
        assertEquals(2, copies.size)
        assertEquals(setOf("A" to 800L, "B" to 900L), copies.map {
            val retained = it.entries.single()
            retained.note.en to retained.amount
        }.toSet())
        assertEquals(setOf(9_000L, 9_100L), copies.map { it.balances.getValue(MoneyUnit.USD) }.toSet())
        assertEquals(1, a.signedIn.profiles.first().size)
        assertEquals(setOf(id), remote.heads().keys)
        assertTrue(b.local.profiles.first().isEmpty())
        assertTrue(b.other.profiles.first().isEmpty())
    }
}

/** Models per-row generations, compare-and-set and a lost response *after* an atomic commit. */
private class RecordingRemote : Remote {
    data class Pull(val since: Long, val keys: Set<String>)
    private val heads = MutableStateFlow<Map<String, Head>>(emptyMap())
    private val records = mutableMapOf<String, MutableMap<String, Pair<Long, Fields>>>()
    val commits = mutableListOf<Set<String>>()
    val pulls = mutableListOf<Pull>()
    var dropNextAck = false
    var breakAccountLink = false
    var corrupted = false

    override fun watch(): Flow<Map<String, Head>> = heads
    override suspend fun heads() = heads.value
    override suspend fun admin() = true

    override suspend fun rows(id: String, head: Head, since: Long): Map<String, Fields> {
        check(heads.value[id] == head)
        val result = records.getValue(id).filterValues { it.first > since }.mapValues { (key, row) ->
            if (breakAccountLink && key.startsWith("entries_") && row.second.isNotEmpty()) {
                corrupted = true
                row.second + ("accountId" to UUID.randomUUID().toString())
            } else row.second
        }
        pulls.add(Pull(since, result.keys.toSet()))
        return result
    }

    override suspend fun push(
        id: String, base: Long, operation: String, count: Int, changes: Map<String, Fields>
    ): Head {
        val previous = heads.value[id]
        val next = Head(base + 1, operation, count)
        if (previous == next) return next
        check((previous?.generation ?: 0L) == base)
        check(changes["profiles_$id"]?.isNotEmpty() == true)
        val rows = records[id].orEmpty().toMutableMap()
        changes.forEach { (key, data) -> rows[key] = next.generation to data.toMap() }
        check(count == rows.values.count { it.second.isNotEmpty() })
        records[id] = rows
        commits.add(changes.keys.toSet())
        heads.value = heads.value + (id to next)
        if (dropNextAck) {
            dropNextAck = false
            throw IOException("Injected disconnect after commit")
        }
        return next
    }
}
