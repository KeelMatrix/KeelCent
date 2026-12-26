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

/**
 * The full contractual limit and rollover stay unchanged. This second measure shows only
 * the portion of this budget attributable to the current report, in the budget's own unit.
 */
fun BudgetResult.contribution(profile: Profile, report: Analytics): Measure? {
    val selected = report.flow.expenses.filter
    val prior = selected.category
    val intersection = when {
        category == null || prior?.id == category.id || prior?.parentId == category.id -> prior
        prior == null || category.parentId == prior.id -> category
        else -> return null
    }
    val first = maxOf(report.span.start, from)
    val last = minOf(report.span.end, through)
    if (first > last) return null
    val query = selected.copy(category = intersection, from = first, through = last)
    return query.entries(profile).flow(plan.unit, query).expenses
}
