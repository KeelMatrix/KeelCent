package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import java.time.LocalDate

/** A compact cursor for a plan over a date selection. Avoid enumerating years of empty weeks. */
class BudgetWindow internal constructor(
    private val versions: List<BudgetPlan>, val first: LocalDate, val last: LocalDate
) {
    val seriesId = versions.first().seriesId
    val categoryId = versions.first().categoryId
    val period = versions.first().period
    fun before(date: LocalDate): LocalDate? = date.minusDays(1).takeIf { it >= first }
    fun after(date: LocalDate): LocalDate? = date.plusDays(1).takeIf { it <= last }
}

/** Return each series only once. Its window includes ended versions intersecting the report. */
fun Profile.budgetWindows(span: DateSpan): List<BudgetWindow> {
    if (deleted || Right.VIEW !in rights) return emptyList()
    return budgetHistory().groupBy { it.seriesId }.values.mapNotNull { group ->
        val versions = group.sortedBy { it.revision }.associateBy { it.start }.values.toList()
        val first = maxOf(span.start, versions.first().start)
        val latest = versions.last()
        val last = minOf(span.end, when {
            latest.amount == 0L -> latest.start.minusDays(1)
            !latest.repeating -> latest.end
            else -> span.end
        })
        if (last < first) null else BudgetWindow(versions, first, last)
    }
}
