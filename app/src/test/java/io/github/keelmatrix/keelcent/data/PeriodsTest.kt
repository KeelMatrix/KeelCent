package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeriodsTest {
    private fun day(value: String) = LocalDate.parse(value)
    private val leap = day("2024-02-29")
    private fun check(span: DateSpan, first: String, last: String) {
        assertEquals(day(first), span.start)
        assertEquals(day(last), span.end)
    }

    @Test
    fun currentAndPreviousCalendarPeriodsUseElapsedOrFullIntervals() {
        val expected = mapOf(
            PeriodPreset.TODAY to ("2024-02-29" to "2024-02-29"),
            PeriodPreset.YESTERDAY to ("2024-02-28" to "2024-02-28"),
            PeriodPreset.WEEK to ("2024-02-26" to "2024-02-29"),
            PeriodPreset.LAST_WEEK to ("2024-02-19" to "2024-02-25"),
            PeriodPreset.MONTH to ("2024-02-01" to "2024-02-29"),
            PeriodPreset.LAST_MONTH to ("2024-01-01" to "2024-01-31"),
            PeriodPreset.QUARTER to ("2024-01-01" to "2024-02-29"),
            PeriodPreset.LAST_QUARTER to ("2023-10-01" to "2023-12-31"),
            PeriodPreset.YEAR to ("2024-01-01" to "2024-02-29"),
            PeriodPreset.LAST_YEAR to ("2023-01-01" to "2023-12-31")
        )
        expected.forEach { (preset, dates) -> check(preset.span(leap, emptyList()), dates.first, dates.second) }
        check(PeriodPreset.WEEK.span(leap, emptyList()).previous(), "2024-02-19", "2024-02-22")
        check(PeriodPreset.MONTH.span(leap, emptyList()).previous(), "2024-01-01", "2024-01-31")
        check(PeriodPreset.QUARTER.span(leap, emptyList()).previous(), "2023-10-01", "2023-11-29")
        check(PeriodPreset.YEAR.span(leap, emptyList()).previous(), "2023-01-01", "2023-02-28")
    }

    @Test
    fun arrowsWalkCompleteCalendarPagesAndRestorePartialMonth() {
        val now = day("2023-03-30")
        fun page(offset: Int) = PeriodPreset.MONTH.span(now, emptyList(), offset)
        check(page(-2), "2023-01-01", "2023-01-31")
        check(page(-1), "2023-02-01", "2023-02-28")
        check(page(0), "2023-03-01", "2023-03-30")
        check(page(1), "2023-04-01", "2023-04-30")
        check(page(0).previous(), "2023-02-01", "2023-02-28")
        check(PeriodPreset.LAST_QUARTER.span(now, emptyList(), 1), "2023-01-01", "2023-03-30")
    }

    @Test
    fun rollingAndArbitraryRangesAreInclusiveWithoutGapsOrOverlap() {
        val rolling = mapOf(
            PeriodPreset.DAYS_7 to 7L, PeriodPreset.DAYS_30 to 30L,
            PeriodPreset.DAYS_90 to 90L, PeriodPreset.DAYS_365 to 365L
        )
        rolling.forEach { (preset, length) ->
            val current = preset.span(leap, emptyList())
            assertEquals(length, current.days)
            assertEquals(leap, current.end)
            assertEquals(length, current.previous().days)
            assertEquals(current.start.minusDays(1), current.previous().end)
            assertEquals(current.previous(), preset.span(leap, emptyList(), -1))
        }
        val custom = DateSpan(day("2024-02-28"), day("2024-03-01"))
        check(custom.previous(), "2024-02-25", "2024-02-27")
        assertEquals(custom, custom.shift(1).previous())
        check(PeriodPreset.ALL.span(leap, emptyList()), "2024-02-29", "2024-02-29")
    }

    @Test
    fun allGrainsPartitionInclusiveRangeIntoContiguousBuckets() {
        val span = DateSpan(day("2023-12-31"), day("2024-03-05"))
        for (grain in Grain.entries) {
            val points = grain.buckets(span)
            assertEquals(grain.count(span), points.size.toLong())
            assertEquals(span.start, points.first().start)
            assertEquals(span.end, points.last().end)
            assertEquals(span.days, points.sumOf { it.days })
            assertTrue(points.zipWithNext().all { (left, right) -> left.end.plusDays(1) == right.start })
        }
        check(Grain.WEEK.buckets(span).first(), "2023-12-31", "2023-12-31")
        check(Grain.WEEK.buckets(span).last(), "2024-03-04", "2024-03-05")
        val full = DateSpan(day("1900-01-01"), day("9999-12-31"))
        assertEquals(listOf(Grain.YEAR), full.grains())
        assertEquals(Grain.YEAR, full.recommendedGrain())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectReversedBoundaries() {
        DateSpan(leap, leap.minusDays(1))
    }
}
