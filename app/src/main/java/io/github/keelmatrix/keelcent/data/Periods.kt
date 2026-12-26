package io.github.keelmatrix.keelcent.data

import java.io.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

enum class Grain {
    DAY, WEEK, MONTH, YEAR;

    internal fun floor(date: LocalDate): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        MONTH -> date.withDayOfMonth(1)
        YEAR -> date.withDayOfYear(1)
    }

    /** Dense ordinal without allocating a calendar date for every posting.
     * 1970-01-01 was Thursday, three days after the Monday anchoring week zero. */
    internal fun index(date: LocalDate): Long = when (this) {
        DAY -> date.toEpochDay()
        WEEK -> Math.floorDiv(date.toEpochDay() + 3L, 7L)
        MONTH -> date.year * 12L + date.monthValue - 1L
        YEAR -> date.year.toLong()
    }

    internal fun count(span: DateSpan): Long = index(span.end) - index(span.start) + 1

    private fun next(start: LocalDate) = when (this) {
        DAY -> start.plusDays(1)
        WEEK -> start.plusWeeks(1)
        MONTH -> start.plusMonths(1)
        YEAR -> start.plusYears(1)
    }

    internal fun buckets(span: DateSpan): List<DateSpan> = buildList {
        var cursor = floor(span.start)
        while (cursor <= span.end) {
            val next = next(cursor)
            add(DateSpan(maxOf(cursor, span.start), minOf(next.minusDays(1), span.end)))
            cursor = next
        }
    }
}

enum class PeriodPreset(internal val months: Int = 0) {
    TODAY, YESTERDAY, WEEK, LAST_WEEK, MONTH(1), LAST_MONTH(1), QUARTER(3), LAST_QUARTER(3),
    YEAR(12), LAST_YEAR(12), DAYS_7, DAYS_30, DAYS_90, DAYS_365, ALL, CUSTOM;

    /** Use the active profile's visible entries only. Recompute from today on each arrow press. */
    fun span(today: LocalDate, entries: List<Entry>, offset: Int = 0): DateSpan {
        val step = offset.toLong()
        fun rolling(length: Long, delta: Long = step): DateSpan {
            val end = today.plusDays(length * delta)
            return DateSpan(end.minusDays(length - 1), end, this)
        }
        if (months != 0) {
            val index = if (this == LAST_MONTH || this == LAST_QUARTER || this == LAST_YEAR) step - 1 else step
            val start = today.withDayOfMonth(1)
                .minusMonths(((today.monthValue - 1) % months).toLong())
                .plusMonths(index * months)
            val end = if (index == 0L) today else start.plusMonths(months.toLong()).minusDays(1)
            return DateSpan(start, end, this)
        }
        return when (this) {
            WEEK, LAST_WEEK -> {
                val index = if (this == LAST_WEEK) step - 1 else step
                val start = Grain.WEEK.floor(today).plusWeeks(index)
                DateSpan(start, if (index == 0L) today else start.plusDays(6), this)
            }
            YESTERDAY -> rolling(1, step - 1)
            DAYS_7 -> rolling(7)
            DAYS_30 -> rolling(30)
            DAYS_90 -> rolling(90)
            DAYS_365 -> rolling(365)
            ALL -> {
                val first = entries.minOfOrNull { it.date } ?: today
                val last = entries.maxOfOrNull { it.date } ?: today
                DateSpan(first, last, this).shift(offset)
            }
            else -> rolling(1)
        }
    }
}

/** Both boundaries use the stored local posting date. No device-zone reconstruction. */
data class DateSpan(
    val start: LocalDate,
    val end: LocalDate,
    val preset: PeriodPreset = PeriodPreset.CUSTOM
) : Serializable {
    init { require(!end.isBefore(start)) }

    val days: Long get() = end.toEpochDay() - start.toEpochDay() + 1

    fun previous(): DateSpan = shift(-1)

    /** Complete calendar intervals stay complete. Elapsed intervals keep the same elapsed calendar endpoint. */
    fun shift(step: Int): DateSpan {
        val months = preset.months.toLong()
        if (months > 0) {
            val first = start.plusMonths(months * step)
            val complete = end == start.plusMonths(months).minusDays(1)
            val last = if (complete) first.plusMonths(months).minusDays(1) else end.plusMonths(months * step)
            return DateSpan(first, last, preset)
        }
        val offset = step * if (preset == PeriodPreset.WEEK || preset == PeriodPreset.LAST_WEEK) 7L else days
        return DateSpan(start.plusDays(offset), end.plusDays(offset), preset)
    }

    fun grains(): List<Grain> = Grain.entries.filter { it == Grain.YEAR || it.count(this) <= 400 }

    fun recommendedGrain(): Grain = grains().firstOrNull { it.count(this) <= 32 } ?: Grain.YEAR

    internal fun applyTo(filter: HistoryFilter): HistoryFilter =
        filter.copy(month = null, from = start, through = end)
}
