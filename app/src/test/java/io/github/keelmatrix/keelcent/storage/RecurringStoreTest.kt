package io.github.keelmatrix.keelcent.storage

import io.github.keelmatrix.keelcent.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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

/** The foreground and the worker can independently reopen this on-disk SQLite ledger. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecurringStoreTest {
    private val file = "recurring.db"
    private val start = LocalDate.of(2024, 1, 31)
    private val late = Instant.parse("2024-10-01T00:00:00Z")
    private lateinit var db: KeelDatabase
    private val store get() = LedgerStore(db)

    @Before
    fun open() {
        db = KeelDatabase.open(RuntimeEnvironment.getApplication(), file)
    }

    private fun restart() {
        db.close()
        open()
    }

    @After
    fun close() {
        db.close()
        RuntimeEnvironment.getApplication().deleteDatabase(file)
    }

    private suspend fun LedgerStore.read() = profiles.first().single()

    private suspend fun schedule(
        count: Int?, cadence: Frequency = Frequency.DAILY, source: LedgerStore = store
    ): Profile {
        source.create("Household", MoneyUnit.USD, "Card", 100_000L)
        val profile = source.read()
        val template = Entry(
            "", Kind.EXPENSE, 6_250L, profile.categories.first(), profile.accounts.single().id,
            null, profile.members.single().id, start, LocalName("Обед"), LocalTime.of(18, 40, 3, 456),
            "Asia/Almaty", unit = MoneyUnit.KWD, quotes = mapOf(MoneyUnit.USD to Quote(750L, "1.2"))
        )
        val rule = Schedule("", template, cadence, count = count,
            monthDays = if (cadence == Frequency.MONTHLY) setOf(30, 31) else emptySet())
        source.change(profile, Change.Schedule(rule))
        return source.read()
    }

    @Test
    fun catchUpAcrossBatchBoundaryPersistsAllIdentitiesAndReceiptsExactlyOnce() = runBlocking(Dispatchers.IO) {
        val initial = schedule(131)
        val plan = initial.schedules.single()
        restart()
        assertEquals(131, store.postDue(late))
        restart()
        assertEquals(0, store.postDue(late))
        val result = store.read()
        assertEquals(plan, result.schedules.single())
        assertEquals(131, result.entries.size)
        val expected = (0L..130L).map { occurrenceId(plan.id, start.plusDays(it)) }.toSet()
        assertEquals(expected, result.entries.map { it.id }.toSet())
        assertEquals(1_750L, result.balances.getValue(MoneyUnit.USD))
        assertTrue(result.upcoming(late).isEmpty())
        for (entry in listOf(result.entries.first(), result.entries[2], result.entries.last())) {
            assertEquals(plan.id, entry.scheduleId)
            assertEquals(entry.date, entry.scheduledDate)
            assertEquals(plan.template.time, entry.time)
            assertEquals(plan.template.quotes, entry.quotes)
            assertEquals(MoneyUnit.KWD, entry.unit)
            val event = db.journal().history(result.id, entry.id).first().single()
            assertEquals(-1L, event.generation)
            assertNull(event.beforeJson)
            assertEquals(entry.id, event.afterJson.fields()["id"])
        }
    }

    @Test
    fun skippedEditedAndTrashedDatesStayConsumedAfterRestartAndRestoration() = runBlocking(Dispatchers.IO) {
        val initial = schedule(4, Frequency.MONTHLY)
        val plan = initial.schedules.single()
        store.change(initial, Change.Skip(plan.id, start))
        restart()
        assertEquals(3, store.postDue(late))
        val posted = store.read()
        assertEquals(Skip(occurrenceId(plan.id, start), plan.id, start), posted.skips.single())
        val leapDay = LocalDate.of(2024, 2, 29)
        val edited = posted.entries.single { it.scheduledDate == leapDay }
        // A normal editor submits editable values. The store must retain the immutable source keys.
        store.change(posted, Change.Save(edited.copy(
            scheduleId = null, scheduledDate = null, date = LocalDate.of(2024, 4, 11), amount = 5_000L,
            quotes = mapOf(MoneyUnit.USD to Quote(600L, "1.2")), note = LocalName("Changed once")
        )))
        val changed = store.read()
        val deleted = changed.entries.single { it.date == LocalDate.of(2024, 3, 30) }
        store.change(changed, Change.Trash(deleted, true))
        restart()
        assertEquals(0, store.postDue(late))
        val current = store.read()
        val moved = current.entries.single { it.id == edited.id }
        assertEquals(leapDay, moved.scheduledDate)
        assertEquals(plan.id, moved.scheduleId)
        assertEquals("Changed once", moved.note.en)
        assertEquals(plan, current.schedules.single())
        assertEquals(deleted.id, current.trash.single().id)
        assertEquals(98_650L, current.balances.getValue(MoneyUnit.USD))
        store.change(current, Change.Trash(current.trash.single(), false))
        restart()
        assertEquals(0, store.postDue(late))
        assertEquals(97_900L, store.read().balances.getValue(MoneyUnit.USD))
        assertEquals(3, db.journal().history(initial.id, deleted.id).first().size)
    }

    @Test
    fun pauseAndCancelPersistAndResumeAdvancesPastInactiveDates() = runBlocking(Dispatchers.IO) {
        val initial = schedule(null, Frequency.MONTHLY)
        val original = initial.schedules.single()
        store.change(initial, Change.Schedule(original.copy(paused = true)))
        restart()
        assertEquals(0, store.postDue(late))
        val paused = store.read()
        assertTrue(paused.schedules.single().paused)
        store.change(paused, Change.Schedule(paused.schedules.single().copy(paused = false)))
        restart()
        val resumed = store.read().schedules.single()
        assertEquals(original.id, resumed.id)
        val firstDate = checkNotNull(resumed.next())
        assertTrue(firstDate >= resumed.effective)
        val instant = resumed.instant(firstDate)
        assertEquals(0, store.postDue(instant.minusNanos(1)))
        assertEquals(1, store.postDue(instant))
        val beforeCancel = store.read()
        store.change(beforeCancel, Change.Schedule(resumed.copy(deleted = true)))
        restart()
        assertTrue(store.read().schedules.single().deleted)
        assertEquals(0, store.postDue(instant.plusSeconds(400L * 86_400)))
        assertEquals(beforeCancel.entries, store.read().entries)
    }

    @Test
    fun simultaneousWorkerAndForegroundRunsShareOneReceiptPerOccurrence() = runBlocking(Dispatchers.IO) {
        val initial = schedule(6)
        val foreground = async { store.postDue(late) }
        val worker = async { store.postDue(late) }
        assertEquals(6, foreground.await() + worker.await())
        val result = store.read()
        assertEquals(6, result.entries.size)
        for (entry in result.entries) assertEquals(1, db.journal().history(initial.id, entry.id).first().size)
    }

    @Test
    fun memberCatchUpRequiresLiveSessionUnblockedGrantAndBothRights() = runBlocking(Dispatchers.IO) {
        val uid = "member"
        val shared = LedgerStore(db, uid)
        val initial = schedule(2, source = shared)
        val binding = Binding(initial.id, uid, linked = true, sharedOwner = "owner", rights = "VIEW,CREATE,RECURRING")
        for (forbidden in listOf(
            binding.copy(blocked = true), binding.copy(conflictAt = 1),
            binding.copy(rights = "VIEW,CREATE"), binding.copy(rights = "VIEW,RECURRING")
        )) {
            db.sync().put(forbidden)
            assertEquals(0, shared.postDue(late))
            assertTrue(db.journal().pending(initial.id).isEmpty())
        }
        db.sync().put(binding)
        assertEquals(0, shared.postDue(late) { false })
        assertEquals(0, store.postDue(late))
        assertEquals(0, LedgerStore(db, "another").postDue(late))
        assertEquals(2, shared.postDue(late))
        restart()
        assertEquals(0, LedgerStore(db, uid).postDue(late))
        val queued = db.journal().pending(initial.id)
        assertEquals(2, queued.size)
        assertTrue(queued.all { it.actor == uid && it.generation == 0L })
        assertTrue(store.profiles.first().isEmpty())
    }
}
