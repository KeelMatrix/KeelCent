package io.github.keelmatrix.keelcent.storage

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.*
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Comparative host measurements, not a device SLA. No wall-clock assertion on a shared machine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerScaleTest {
    @Test fun reportSearchAndAuditedWriteOnLargeRoomLedger() = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication()
        val file = "scale.db"
        val db = KeelDatabase.open(context, file)
        try {
            val store = LedgerStore(db)
            val unit = MoneyUnit.USD
            val id = store.create("Scale test", unit, "Wallet", 0)
            val seed = store.profiles.first().single()
            val actor = checkNotNull(db.ledger().actor())
            val first = LocalDate.of(2016, 1, 1)
            val total = 50_000
            val base = EntryRow("", id, "EXPENSE", 125, "USD", seed.categories.first().id,
                seed.accounts.single().id, null, seed.members.single().id, 0, 0, "UTC", "Coffee Кофе",
                Audit(1, actor, 1, actor, 1), 2, "")
            db.withTransaction {
                repeat(total / 500) { batch ->
                    db.restores().addEntries(List(500) { i ->
                        val index = batch * 500 + i
                        base.copy(id = UUID(0L, 1L + index).toString(), localDay = first.toEpochDay() + index / 15)
                    })
                }
            }
            val clock = ManagementFactory.getRuntimeMXBean()
            val heap = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }
            heap.forEach { it.resetPeakUsage() }
            val read = mutableListOf<Long>()
            val filter = mutableListOf<Long>()
            val report = mutableListOf<Long>()
            val write = mutableListOf<Long>()
            val query = HistoryFilter(search = "Кофе 1.25", accountIds = setOf(base.accountId))
            val span = DateSpan(first, first.plusDays(3500))
            repeat(4) { iteration ->
                val start = clock.uptime
                val p = store.profiles.first().single()
                val loaded = clock.uptime
                val found = query.entries(p)
                val filtered = clock.uptime
                assertEquals(total, found.size)
                val expected = 125L * total + 25L * iteration
                val result = p.analytics(span)
                assertEquals(expected, result.flow.expenses.known)
                assertEquals(expected, result.breakdown(Breakdown.CATEGORY).single().amount.known)
                assertEquals(-expected, result.balances.values.single().last().balance.known)
                val reported = clock.uptime
                val draft = p.entries.first().copy(id = "", revision = 0, amount = 25, note = LocalName("Test"))
                store.change(p, Change.Save(draft))
                val saved = clock.uptime
                if (iteration > 0) {
                    read += loaded - start
                    filter += filtered - loaded
                    report += reported - filtered
                    write += saved - reported
                }
            }
            val peak = heap.sumOf { it.peakUsage.used } / (1024 * 1024)
            println("SCALE_50K readMs=$read filterMs=$filter reportMs=$report writeMs=$write heapPoolPeaksMiB=$peak")
            val final = store.profiles.first().single()
            assertEquals(total + 4, final.entries.size)
            assertEquals(4, final.creators.size)
            assertEquals(4, db.journal().portableHistory(id).size)
            assertEquals(-(125L * total + 100L), final.balances.getValue(unit))

            // A foreground minute tick with a future schedule must leave the history untouched.
            val template = final.entries.first().copy(id = "", revision = 0, date = LocalDate.of(2030, 2, 1))
            store.change(final, Change.Schedule(Schedule("", template, Frequency.MONTHLY)))
            val before = db.sync().profile(id)
            val idle = List(4) {
                val start = clock.uptime
                assertEquals(0, store.postDue(java.time.Instant.parse("2030-01-31T12:00:00Z")))
                clock.uptime - start
            }
            assertEquals(before, db.sync().profile(id))
            assertEquals(4, db.journal().portableHistory(id).size)
            println("IDLE_50K elapsedMs=${idle.drop(1)}")
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
    }
}
