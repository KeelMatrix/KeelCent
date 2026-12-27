package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class RecurrenceTest {
    private val ledger = Finance.create("Personal", MoneyUnit.USD, "Card", 10_000L)
    private val anchor = LocalDate.of(2024, 1, 31)
    private val draft = Entry(
        "", Kind.EXPENSE, 625L, ledger.categories.first(), ledger.accounts.single().id,
        null, ledger.members.single().id, anchor, LocalName("Lunch"), LocalTime.NOON,
        "Europe/Berlin", unit = MoneyUnit.EUR, quotes = mapOf(MoneyUnit.USD to Quote(750L, "1.2"))
    )
    private val monthly = Schedule("", draft, Frequency.MONTHLY)
    private val january = Instant.parse("2024-01-31T11:00:00Z")
    private fun create(schedule: Schedule = monthly) = ledger.applyChange(Change.Schedule(schedule), january)

    @Test
    fun lastDayClampingDoesNotDriftOrDoubleCharge() {
        val dates = monthly.copy(monthDays = setOf(29, 30, 31), count = 6).dates().toList()
        assertEquals(listOf("2024-01-31", "2024-02-29", "2024-03-29", "2024-03-30", "2024-03-31", "2024-04-29"),
            dates.map { it.toString() })
        val annual = monthly.copy(template = draft.copy(date = LocalDate.of(2024, 2, 29)), frequency = Frequency.YEARLY)
        assertEquals(listOf(29, 28, 28, 28, 29), annual.dates().take(5).map { it.dayOfMonth }.toList())
        assertEquals(LocalDate.of(2025, 1, 31), monthly.copy(interval = 3).next(LocalDate.of(2024, 11, 1)))
        assertNull(monthly.copy(interval = Int.MAX_VALUE).next(anchor.plusDays(1)))
    }

    @Test
    fun isoWeeksAnchorToMondayAndEndIsInclusive() {
        val rule = monthly.copy(frequency = Frequency.WEEKLY, interval = 2, weekdays = setOf(1, 3, 7),
            end = LocalDate.of(2024, 2, 14))
        assertEquals(listOf("2024-01-31", "2024-02-04", "2024-02-12", "2024-02-14"),
            rule.dates().map { it.toString() }.toList())
        assertFalse(rule.includes(anchor.minusDays(2)))
        assertFalse(rule.includes(LocalDate.of(2024, 2, 7)))
        assertTrue(rule.includes(checkNotNull(rule.end)))
    }

    @Test
    fun previewIsNonFinancialAndRestartReconciliationIsIdempotent() {
        val initial = create(monthly.copy(frequency = Frequency.DAILY, interval = 2, count = 40))
        val future = initial.upcoming(january.minusSeconds(1), 3)
        assertEquals(listOf(anchor, anchor.plusDays(2), anchor.plusDays(4)), future.map { it.date })
        assertEquals(10_000L, initial.balances.getValue(MoneyUnit.USD))
        assertTrue(initial.due(january.minusSeconds(1)).isEmpty())
        assertEquals(1, initial.due(january).size)
        val late = Instant.parse("2025-01-01T00:00:00Z")
        val missed = initial.due(late)
        assertEquals(40, missed.size)
        val posted = missed.fold(initial) { current, post -> current.applyChange(post, late) }
        assertEquals(-20_000L, posted.balances.getValue(MoneyUnit.USD))
        assertTrue(posted.copy().due(late).isEmpty())
        assertEquals(40, posted.entries.map { it.id }.distinct().size)
        assertEquals(future.first().id, posted.entries.single { it.date == anchor }.id)
        assertThrows(IllegalArgumentException::class.java) { posted.applyChange(missed.first(), late) }
    }

    @Test
    fun skippedDeletedAndIndependentlyEditedEntriesStayConsumed() {
        val profile = create(monthly.copy(count = 3))
        val now = Instant.parse("2024-06-01T00:00:00Z")
        val (one, two, three) = profile.due(now)
        var next = profile.applyChange(Change.Skip(one.scheduleId, one.date), now)
        next = next.applyChange(two, now)
        val original = next.entries.single()
        next = next.applyChange(Change.Save(original.copy(date = anchor.plusDays(4), note = LocalName("Moved"))), now)
        val moved = next.entries.single()
        assertEquals(original.id, moved.id)
        assertEquals(two.date, moved.scheduledDate)
        assertEquals(draft.note, next.schedules.single().template.note)
        next = next.applyChange(three, now)
        next = next.applyChange(Change.Trash(next.entries.single { it.scheduledDate == three.date }, true), now)
        assertTrue(next.due(now).isEmpty())
        assertTrue(next.upcoming(now).isEmpty())
        assertEquals(9_250L, next.balances.getValue(MoneyUnit.USD))
        assertEquals(occurrenceId(one.scheduleId, one.date), next.skips.single().id)
        assertThrows(IllegalArgumentException::class.java) { next.applyChange(one, now) }
        assertThrows(IllegalArgumentException::class.java) { next.applyChange(three, now) }
        val restored = next.applyChange(Change.Trash(next.trash.single(), false), now)
        assertEquals(8_500L, restored.balances.getValue(MoneyUnit.USD))
        assertTrue(restored.due(now).isEmpty())
    }

    @Test
    fun pauseResumeEditCancelKeepPriorPostingsAndCadence() {
        val initial = create()
        val januaryOnly = initial.applyChange(initial.due(january).single(), january)
        val pause = januaryOnly.schedules.single().copy(paused = true)
        val paused = januaryOnly.applyChange(Change.Schedule(pause), january)
        val march = Instant.parse("2024-03-01T10:00:00Z")
        val april = Instant.parse("2024-04-01T10:00:00Z")
        assertTrue(paused.due(march).isEmpty())
        val resume = paused.schedules.single().copy(paused = false)
        val resumed = paused.applyChange(Change.Schedule(resume), march)
        assertEquals(LocalDate.of(2024, 3, 31), resumed.due(april).single().date)
        val income = draft.copy(kind = Kind.INCOME, category = ledger.categories.first { it.kind == Kind.INCOME })
        val updated = resumed.applyChange(Change.Schedule(resumed.schedules.single().copy(template = income)), march)
        assertThrows(IllegalArgumentException::class.java) { updated.applyChange(Change.Schedule(resume), april) }
        val result = updated.applyChange(updated.due(april).single(), april)
        assertEquals(januaryOnly.entries.single(), result.entries.single { it.date == anchor })
        assertEquals(10_000L, result.balances.getValue(MoneyUnit.USD))
        val cancelled = result.applyChange(Change.Schedule(result.schedules.single().copy(deleted = true)), april)
        assertTrue(cancelled.upcoming(april).isEmpty())
        assertEquals(result.entries, cancelled.entries)
    }

    @Test
    fun springGapAndAutumnOverlapUseScheduleZoneAndPostOnce() {
        val early = draft.copy(time = LocalTime.of(2, 30))
        val rule = monthly.copy(id = newId(), template = early, frequency = Frequency.DAILY)
        val gap = LocalDate.of(2024, 3, 31)
        val overlap = LocalDate.of(2024, 10, 27)
        assertEquals(Instant.parse("2024-03-31T01:30:00Z"), rule.instant(gap))
        assertEquals(LocalTime.of(3, 30), rule.posting(gap).time)
        assertEquals(Instant.parse("2024-10-27T00:30:00Z"), rule.instant(overlap))
        val same = rule.copy(template = early.copy(time = LocalTime.NOON))
        assertEquals(same.posting(overlap).id, rule.posting(overlap).id)
        assertNotEquals(rule.copy(id = newId()).posting(overlap).id, rule.posting(overlap).id)
    }

    @Test
    fun previewRequiresViewButDoesNotRequireGenerationRights() {
        val member = create().copy(ownerUid = "owner", rights = setOf(Right.VIEW))
        assertTrue(member.upcoming(january).isNotEmpty())
        assertTrue(member.due(january).isEmpty())
        val revoked = member.copy(rights = emptySet())
        assertTrue(revoked.upcoming(january).isEmpty())
        assertTrue(revoked.due(january).isEmpty())
    }

    @Test
    fun noStaleEstimatesAndNoUnauthorizedOrArchivedGeneration() {
        val estimate = Quote(750L, "1.2", Quote.FRANKFURTER, anchor)
        val profile = create(monthly.copy(template = draft.copy(quotes = mapOf(MoneyUnit.USD to estimate))))
        val due = profile.due(january).single()
        assertTrue(profile.applyChange(due, january).entries.single().quotes.isEmpty())
        val shared = profile.copy(ownerUid = "owner", rights = setOf(Right.VIEW, Right.CREATE))
        assertTrue(shared.due(january).isEmpty())
        assertTrue(shared.copy(rights = setOf(Right.VIEW, Right.RECURRING)).due(january).isEmpty())
        val archived = profile.applyChange(Change.Group(draft.category.copy(archived = true)))
        assertTrue(archived.due(january).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { archived.applyChange(due, january) }
        assertThrows(IllegalArgumentException::class.java) { profile.applyChange(due, january.minusSeconds(1)) }
        assertThrows(IllegalArgumentException::class.java) { monthly.copy(interval = 0) }
        assertThrows(IllegalArgumentException::class.java) { monthly.copy(monthDays = setOf(0)) }
        assertThrows(IllegalArgumentException::class.java) { monthly.copy(count = 1, end = anchor) }
    }
}
