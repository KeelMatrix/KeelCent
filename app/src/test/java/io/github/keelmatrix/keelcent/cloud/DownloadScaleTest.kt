package io.github.keelmatrix.keelcent.cloud

import android.content.Context
import com.google.firebase.firestore.FirebaseFirestoreException
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.lang.management.ManagementFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Four fresh Room files. The fake serves each page from its cursor, never a stored list of payloads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadScaleTest {
    @Test fun oneThousand() = exercise(1_000)
    @Test fun tenThousand() = exercise(10_000)
    @Test fun twentyFiveThousand() = exercise(25_000)
    @Test fun fiftyThousand() = exercise(50_000)

    private fun exercise(size: Int) = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication()
        val name = "download-$size"
        val remote = Stream(size)
        val uid = remote.member.uid
        val id = remote.member.profile
        val timer = ManagementFactory.getRuntimeMXBean()
        val start = timer.uptime
        try {
            var day = 0
            while (true) {
                check(++day <= 6) { "No forward progress" }
                val clock = Clock.fixed(Instant.parse("2024-03-08T18:00:00Z").plusSeconds(day * 86400L), ZoneOffset.UTC)
                val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                val capacity = SyncCapacity(prefs, clock)
                assertNull(capacity.retryAt)
                val db = KeelDatabase.open(context, name)
                try {
                    remote.renew()
                    val outcome = runCatching { SyncEngine(db, uid, remote).sync() }
                    val failure = outcome.exceptionOrNull()
                    if (failure == null) {
                        assertTrue(outcome.getOrThrow().isEmpty())
                        break
                    }
                    if (!failure.isQuotaFailure()) throw failure
                    val retry = capacity.defer()
                    assertEquals(retry, SyncCapacity(prefs, clock).retryAt)
                    val progress = requireNotNull(db.downloads().get(uid, id))
                    assertEquals(remote.rowsRead, progress.rows)
                    assertEquals(remote.eventsRead, progress.events)
                    assertEquals(remote.eventsRead > 0, progress.rowsDone)
                    assertNull(db.sync().profile(id))
                    assertTrue(LedgerStore(db, uid).profiles.first().isEmpty())
                    assertEquals(0L, historyCount(db))
                } finally {
                    db.close()
                }
            }
            val initialMs = timer.uptime - start
            assertTrue(remote.rowStops > 0 && remote.eventStops > 0)
            assertEquals(size + 8, remote.rowsRead)
            assertEquals(size + size / 1_000, remote.eventsRead)
            val initialPages = remote.pages
            val db = KeelDatabase.open(context, name)
            try {
                verify(db, remote, size, 0)
                val engine = SyncEngine(db, uid, remote)
                assertTrue(engine.sync().isEmpty())
                assertEquals(initialPages, remote.pages)
                remote.renew()
                remote.advance()
                val tick = timer.uptime
                assertTrue(engine.sync().isEmpty())
                val deltaMs = timer.uptime - tick
                assertEquals(initialPages + 2, remote.pages)
                assertEquals(size + 10, remote.rowsRead)
                assertEquals(size + size / 1_000 + 1, remote.eventsRead)
                verify(db, remote, size, 1)
                println("DOWNLOAD size=$size days=$day rows=${remote.rowsRead - 2} events=${remote.eventsRead - 1}" +
                    " pages=$initialPages rowStops=${remote.rowStops} eventStops=${remote.eventStops}" +
                    " initialMs=$initialMs deltaMs=$deltaMs deltaRows=2 deltaEvents=1")
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
            context.deleteSharedPreferences(name)
        }
    }

    private fun historyCount(db: KeelDatabase) =
        db.openHelper.readableDatabase.query("SELECT count(*) FROM journal").use {
            check(it.moveToFirst())
            it.getLong(0)
        }

    private suspend fun verify(db: KeelDatabase, remote: Stream, size: Int, delta: Int) {
        val uid = remote.member.uid
        val profile = LedgerStore(db, uid).profiles.first().single()
        assertEquals(remote.member.owner, profile.ownerUid)
        assertEquals(2, profile.members.size)
        assertEquals(size, profile.entries.size)
        assertEquals(size, profile.creators.size)
        assertEquals(setOf(uid, remote.member.owner), profile.creators.values.toSet())
        assertEquals(size / 10, profile.entries.count { it.kind == Kind.TRANSFER })
        // Every block of ten has an income of 2000, eight expenses of 125 and a 500 -> 700 transfer.
        val blocks = size / 10
        val adjustments = 7L * (size / 1_000 + delta)
        assertEquals(5_000L + 500L * blocks - adjustments, profile.balances[MoneyUnit.USD])
        assertEquals(-100L + 700L * blocks, profile.balances[MoneyUnit.JPY])
        assertEquals(12, profile.entries.count { it.scheduleId != null })
        assertTrue(profile.due(Instant.parse("2025-01-01T00:00:00Z")).isEmpty())
        assertEquals((size + size / 1_000 + delta).toLong(), historyCount(db))
        val history = db.journal().history(profile.id, remote.editedId).first()
        assertEquals(2, history.size)
        assertEquals(history.last().afterJson.fields(), checkNotNull(history.first().beforeJson).fields())
        assertEquals(132L, history.first().afterJson.fields()["amount"])
        assertTrue(db.downloads().list(uid).isEmpty())
        val link = requireNotNull(db.sync().metadata(profile.id))
        assertEquals(remote.generation, link.generation)
        assertEquals(link.generation, link.historyCursor)
        assertEquals(profile.revision, link.acknowledged)
    }

    private class Stream(private val size: Int) : PagedRemote {
        private fun key(n: Int) = UUID(1L, n.toLong()).toString()
        private fun postingId(index: Int) = UUID(2L, index.toLong()).toString()
        private fun operation(g: Long) = UUID(3L, g).toString()
        private val profile = key(1)
        private val actor = key(2)
        private val month = LocalDate.of(2020, 1, 1)
        private val audit = Audit(1, actor, 1, actor, 1)
        private val lastCreate = size / 2 + 1L
        private val initial = lastCreate + size / 1_000
        val editedId = postingId(3)
        var generation = initial
            private set
        override val member = Participant("guest", "guest@example.invalid", "owner", profile,
            setOf(Right.VIEW, Right.CREATE, Right.RECURRING), true, key(6), "synthetic", 1)
        override val journaled = true

        private fun metadata(): Records = Snapshot(
            ProfileRow(profile, "Shared", "USD", actor, audit.copy(revision = generation, updatedAt = generation), 2),
            listOf(AccountRow(key(3), profile, "Cash", 5000, "USD", null, audit, 2),
                AccountRow(key(4), profile, "Travel", -100, "JPY", null, audit, 0)),
            listOf(MemberRow(key(5), profile, "A", "A", actor, null, audit),
                MemberRow(key(6), profile, "B", "B", null, null, audit)),
            listOf(CategoryRow(key(7), profile, "Food", "Food", "EXPENSE", null, "DINING", "DINING", null, audit),
                CategoryRow(key(8), profile, "Pay", "Pay", "INCOME", null, "SALARY", "SALARY", null, audit)),
            emptyList(), emptyList(), emptyList(),
            schedules = listOf(ScheduleRow(key(9), profile, "EXPENSE", 125, "USD", 2, key(7), key(3),
                key(5), month.toEpochDay(), 0, "UTC", "Grocery", "", "MONTHLY", 1, "", "1", null,
                12, false, month.toEpochDay(), audit))
        ).records()

        private fun posting(index: Int, edit: Long? = null): EntryRow {
            val transfer = index % 10 == 1
            val income = index % 10 == 2
            val due = if (index % 10 == 0 && index < 120) month.plusMonths(index / 10L) else null
            val created = index / 2 + 2L
            return EntryRow(due?.let { occurrenceId(key(9), it) } ?: postingId(index), profile,
                when {
                    transfer -> "TRANSFER"
                    income -> "INCOME"
                    else -> "EXPENSE"
                },
                when {
                    transfer -> 500L
                    income -> 2000L
                    edit != null -> 132L
                    else -> 125L
                }, "USD",
                when {
                    transfer -> null
                    income -> key(8)
                    else -> key(7)
                },
                key(3), if (transfer) key(4) else null, key(5 + index % 2),
                (due ?: month.plusDays(index % 1500L)).toEpochDay(), 0, "UTC", "Grocery",
                Audit(created, actor, edit ?: created, actor, if (edit == null) 1L else 2L), 2,
                if (transfer) "JPY:0:700:140" else "", due?.let { key(9) }, due?.toEpochDay())
        }

        private fun indices(g: Long): IntRange = when {
            g == 1L -> IntRange.EMPTY
            g <= lastCreate -> ((g - 2) * 2).toInt().let { it..it + 1 }
            g > initial -> 4..4
            else -> ((g - lastCreate - 1) * 1_000 + 3).toInt().let { it..it }
        }

        private var remaining = 0
        private var rowCursor: Cursor? = null
        private var eventCursor: Cursor? = null
        var rowsRead = 0
        var eventsRead = 0
        var pages = 0
        var rowStops = 0
        var eventStops = 0
        fun renew() { remaining = size / 2 }
        fun advance() { generation++ }

        // Generate only the requested interval. Cursor assertions catch any replay after reopening.
        private fun <T> page(
            rows: Boolean, since: Long, through: Long, after: Cursor?, limit: Int,
            documents: (Long) -> List<Pair<String, T>>
        ): Page<List<Pair<String, T>>> {
            check(limit in 1..PAGE_SIZE && through == generation)
            check(since == if (generation == initial) 0L else initial)
            check(after == if (rows) rowCursor else eventCursor)
            if (remaining < limit) {
                if (rows) rowStops++ else eventStops++
                throw FirebaseFirestoreException("Synthetic daily budget", FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED)
            }
            val items = ArrayList<Pair<String, T>>(limit)
            var next: Cursor? = null
            outer@ for (g in (after?.generation ?: (since + 1))..through) {
                for (doc in documents(g).sortedBy { it.first }) {
                    if (after != null && g == after.generation && doc.first <= after.key) continue
                    items += doc
                    if (items.size == limit) {
                        next = Cursor(g, doc.first)
                        break@outer
                    }
                }
            }
            remaining -= items.size
            pages++
            if (rows) {
                rowsRead += items.size
                rowCursor = next
            } else {
                eventsRead += items.size
                eventCursor = next
            }
            return Page(items, next)
        }

        override suspend fun rowPage(id: String, head: Head, since: Long, after: Cursor?, limit: Int): Page<Records> {
            check(id == profile)
            val page = page(true, since, head.generation, after, limit) { g ->
                if (g == 1L) metadata().filterKeys { !it.startsWith("profiles_") }.toList()
                else buildList {
                    for (index in indices(g)) {
                        // The server retains only the current version of each financial row.
                        if (g <= lastCreate && index % 1_000 == 3) continue
                        val entry = posting(index, g.takeIf { it > lastCreate })
                        add("entries_" + entry.id to entry.fields())
                    }
                    if (g == generation) add("profiles_$profile" to metadata().getValue("profiles_$profile"))
                }
            }
            return Page(page.items.toMap(), page.next)
        }

        override suspend fun eventPage(id: String, since: Long, through: Long, after: Cursor?, limit: Int):
            Page<List<LedgerEvent>> {
            check(id == profile)
            val page = page(false, since, through, after, limit) { g ->
                indices(g).map { index ->
                    val original = posting(index)
                    val edit = g > lastCreate
                    val event = operation(g) + "_" + original.id
                    val user = if (g % 2 == 0L) "guest" else "owner"
                    event to LedgerEvent(event, profile, original.id, user, user, g,
                        if (edit) original.fields().json() else null,
                        (if (edit) posting(index, g) else original).fields().json(), g)
                }
            }
            return Page(page.items.map { it.second }, page.next)
        }

        override suspend fun admin() = false
        override fun watch() = flowOf(mapOf(profile to current()))
        override suspend fun heads() = mapOf(profile to current())
        override suspend fun head(id: String) = current().also { check(id == profile) }
        private fun current() = Head(generation, operation(generation), size + 8, member)
        override suspend fun rows(id: String, head: Head, since: Long): Records = error("Unpaged rows")
        override suspend fun events(id: String, since: Long, through: Long): List<LedgerEvent> = error("Unpaged history")
        override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head =
            error("Unexpected upload")
    }
}
