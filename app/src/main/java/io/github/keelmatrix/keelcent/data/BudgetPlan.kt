package io.github.keelmatrix.keelcent.data

import java.io.Serializable
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID

enum class BudgetPeriod { WEEKLY, MONTHLY, YEARLY, CUSTOM }

/**
 * An immutable effective-dated version. The first inclusive interval anchors later periods.
 * The series owns the scope and cadence. A zero limit closes it at a period boundary.
 */
data class BudgetPlan(
    val id: String,
    val seriesId: String,
    val categoryId: String?,
    val amount: Long,
    val unit: MoneyUnit,
    val period: BudgetPeriod,
    val start: LocalDate,
    val end: LocalDate,
    val repeating: Boolean,
    val rollover: Boolean,
    val revision: Long = 1
) : Serializable {
    private val days get() = ChronoUnit.DAYS.between(start, end) + 1
    private fun offset(date: LocalDate): Long = when (period) {
        BudgetPeriod.MONTHLY -> ChronoUnit.MONTHS.between(start, date.withDayOfMonth(1))
        BudgetPeriod.YEARLY -> (date.year - start.year).toLong()
        BudgetPeriod.WEEKLY, BudgetPeriod.CUSTOM -> ChronoUnit.DAYS.between(start, date) / days
    }

    internal fun boundary(index: Long): LocalDate = when (period) {
        BudgetPeriod.MONTHLY -> start.plusMonths(index)
        BudgetPeriod.YEARLY -> start.plusYears(index)
        BudgetPeriod.WEEKLY, BudgetPeriod.CUSTOM -> start.plusDays(index * days)
    }

    internal fun index(date: LocalDate) = offset(date)
    internal fun contains(date: LocalDate) = amount > 0 && date >= start && (repeating || date <= end)

    fun replace(
        from: LocalDate, limit: Long, currency: MoneyUnit, repeat: Boolean, carry: Boolean
    ): BudgetPlan {
        val next = Math.incrementExact(revision)
        val index = offset(from)
        require(from >= start && boundary(index) == from)
        return copy(
            id = budgetPlanId(seriesId, next, seriesId == categoryId), revision = next,
            start = from, end = boundary(index + 1).minusDays(1),
            amount = limit, unit = currency, repeating = repeat && limit > 0,
            rollover = carry && repeat && limit > 0
        )
    }
}

fun budgetPlanId(seriesId: String, revision: Long, legacy: Boolean): String =
    if (!legacy && revision == 1L) seriesId else
        UUID.nameUUIDFromBytes("budget:$seriesId:$revision".toByteArray(Charsets.UTF_8)).toString()

internal fun BudgetPeriod.firstDay(date: LocalDate): LocalDate = when (this) {
    BudgetPeriod.WEEKLY -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    BudgetPeriod.MONTHLY -> date.withDayOfMonth(1)
    BudgetPeriod.YEARLY -> date.withDayOfYear(1)
    BudgetPeriod.CUSTOM -> date
}

internal fun BudgetPeriod.lastDay(start: LocalDate): LocalDate = when (this) {
    BudgetPeriod.WEEKLY -> start.plusDays(6)
    BudgetPeriod.MONTHLY -> start.with(TemporalAdjusters.lastDayOfMonth())
    BudgetPeriod.YEARLY -> start.with(TemporalAdjusters.lastDayOfYear())
    BudgetPeriod.CUSTOM -> start
}

// Existing monthly limits have no start metadata. They remain the historical baseline.
private val baseline = LocalDate.of(1900, 1, 1)
private fun Profile.legacyPlans() = budgets.map { (category, amount) ->
    BudgetPlan("", category.id, category.id, amount, budgetUnit(category), BudgetPeriod.MONTHLY,
        baseline, baseline.plusDays(30), repeating = true, rollover = false, revision = 0)
}

private fun Profile.series() = (legacyPlans() + plans).groupBy { it.seriesId }
    .mapValues { (_, rows) -> rows.sortedBy { it.revision } }

fun Profile.budgetHistory(): List<BudgetPlan> = series().values.flatten()
    .sortedWith(compareByDescending<BudgetPlan> { it.start }.thenByDescending { it.revision })

fun Profile.blocksBudgetArchive(category: Category, date: LocalDate): Boolean {
    val ids = categories.filter { it.id == category.id || it.parentId == category.id }.map { it.id }.toSet()
    return series().values.any { versions ->
        if (versions.first().categoryId !in ids) return@any false
        val effective = versions.associateBy { it.start }.values
        effective.lastOrNull { it.start <= date }?.contains(date) == true ||
            effective.any { it.start > date && it.amount > 0 }
    }
}

fun Profile.validatePlans() {
    require(plans.distinctBy { it.id }.size == plans.size)
    val scopes = categories.filter { it.kind == Kind.EXPENSE }.map { it.id }.toSet()
    for ((id, versions) in series()) {
        require(id.isNotBlank())
        var previous: BudgetPlan? = null
        for (plan in versions) {
            val prior = previous
            if (plan.revision == 0L) {
                require(plan.id.isEmpty() && plan !in plans && prior == null)
            } else {
                require(plan.id == budgetPlanId(id, plan.revision, id == plan.categoryId))
                require(plan.categoryId == null || plan.categoryId in scopes)
                require(plan.revision == Math.incrementExact(prior?.revision ?: 0L))
                require(plan.start.year in 1900..9999 && plan.end.year in 1900..9999 && plan.start <= plan.end)
                require(plan.start == plan.period.firstDay(plan.start))
                require(plan.period == BudgetPeriod.CUSTOM || plan.end == plan.period.lastDay(plan.start))
                require(plan.amount in 0L..plan.unit.maximum && (!plan.rollover || plan.repeating))
                require(plan.amount > 0 || prior != null && !plan.repeating)
                if (prior == null) require(id != plan.categoryId)
                else {
                    require(prior.categoryId == plan.categoryId && prior.period == plan.period)
                    require(plan.start >= prior.start && prior.contains(plan.start))
                    require(plan.start == prior.boundary(prior.index(plan.start)))
                    require(plan.end == prior.boundary(prior.index(plan.start) + 1).minusDays(1))
                }
            }
            previous = plan
        }
    }
}

fun Profile.savePlan(plan: BudgetPlan): Profile {
    if (plan.categoryId != null && plan.amount > 0) require(activeCategories.any { it.id == plan.categoryId })
    return copy(plans = plans + plan).also { it.validatePlans() }
}

private fun BudgetPlan.covers(category: Category) =
    categoryId == null || category.id == categoryId || category.parentId == categoryId

fun Profile.budgetTargets(category: Category, date: LocalDate): Set<MoneyUnit> {
    if (category.kind != Kind.EXPENSE) return emptySet()
    return series().values.mapNotNullTo(linkedSetOf()) { versions ->
        versions.lastOrNull { it.start <= date }?.takeIf { it.contains(date) && it.covers(category) }?.unit
    }
}

/** A scope is a separate comparison, never a line to add to overlapping limits or spending. */
data class BudgetResult(
    val plan: BudgetPlan,
    val category: Category?,
    val from: LocalDate,
    val through: LocalDate,
    val spent: Long,
    val missing: Int,
    val estimates: Int,
    val priorMissing: Int,
    val carryFrom: LocalDate,
    val carry: BigInteger?,
    val dailyAverage: Long?,
    val daysRemaining: Long
) {
    val available: BigInteger? = carry?.plus(plan.amount.toBigInteger())
    val remaining = if (missing == 0) available?.minus(spent.toBigInteger()) else null
    val percentage: BigDecimal? = if (remaining == null) null else BigDecimal.valueOf(spent)
        .movePointRight(2).divide(checkNotNull(available).toBigDecimal(), 1, RoundingMode.HALF_EVEN)
    val allowance = if (daysRemaining > 0) remaining?.max(BigInteger.ZERO)?.div(daysRemaining.toBigInteger()) else null

    fun breakdown(unresolved: Boolean = false, previous: Boolean = false): HistoryFilter = HistoryFilter(
        kind = Kind.EXPENSE, category = category, unit = if (unresolved) null else plan.unit,
        missingIn = if (unresolved) plan.unit else null, from = if (previous) carryFrom else from,
        through = if (previous) from.minusDays(1) else through
    )
}

/** Rollover may exceed a single Long. Spend remains bounded by the validated per-currency ledger. */
private class Carry {
    var amount = BigInteger.ZERO
    var missing = 0
    var estimates = 0

    // Jump over empty periods in a single exact multiplication. Overspending never creates debt.
    fun accrue(plan: BudgetPlan, until: LocalDate, expenses: List<Entry>) {
        val rows = expenses.filter { it.date >= plan.start && it.date < until }
        val limit = plan.amount.toBigInteger()
        var previous = 0L
        for ((period, group) in rows.groupBy { plan.index(it.date) }.toSortedMap()) {
            val credit = limit * (period + 1 - previous).toBigInteger()
            val debit = group.total(Kind.EXPENSE, plan.unit).toBigInteger()
            amount = (amount + credit - debit).max(BigInteger.ZERO)
            missing += group.count { it.amountIn(plan.unit) == null }
            estimates += group.count { it.quotes[plan.unit]?.estimated == true }
            previous = period + 1
        }
        amount += limit * (plan.index(until) - previous).toBigInteger()
    }
}

fun Profile.budgetResults(
    date: LocalDate, today: LocalDate = date, seriesId: String? = null
): List<BudgetResult> {
    if (deleted || plans.isEmpty() && budgets.isEmpty() || io.github.keelmatrix.keelcent.cloud.Right.VIEW !in rights)
        return emptyList()
    val expenses = HistoryFilter(kind = Kind.EXPENSE).entries(this)
    val scopes = categories.associateBy { it.id }
    return series().values.mapNotNull { history ->
        if (seriesId != null && history.first().seriesId != seriesId) return@mapNotNull null
        val versions = history.filter { it.start <= date }.associateBy { it.start }.values.toList()
        val plan = versions.lastOrNull()?.takeIf { it.contains(date) } ?: return@mapNotNull null
        val index = plan.index(date)
        val first = plan.boundary(index)
        val last = plan.boundary(index + 1).minusDays(1)
        val relevant = expenses.filter { plan.covers(it.category) }
        var oldest = versions.lastIndex
        while (oldest > 0 && versions[oldest].rollover && versions[oldest - 1].rollover &&
            versions[oldest - 1].unit == plan.unit) oldest--
        val carry = Carry()
        if (plan.rollover) for (i in oldest..versions.lastIndex) {
            carry.accrue(versions[i], versions.getOrNull(i + 1)?.start ?: first, relevant)
        }
        val current = relevant.filter { it.date in first..last }
        val spending = current.flow(plan.unit).expenses
        val missing = spending.missing
        val elapsed = if (today >= first && missing == 0) {
            val days = ChronoUnit.DAYS.between(first, minOf(today, last)) + 1
            val spent = current.filter { it.date <= today }.total(Kind.EXPENSE, plan.unit)
            BigDecimal.valueOf(spent).divide(BigDecimal.valueOf(days), 0, RoundingMode.HALF_EVEN).longValueExact()
        } else null
        BudgetResult(
            plan, plan.categoryId?.let(scopes::getValue), first, last, spending.known,
            missing, carry.estimates + current.count { it.quotes[plan.unit]?.estimated == true },
            carry.missing, versions[oldest].start, carry.amount.takeIf { carry.missing == 0 }, elapsed,
            if (today in first..last) ChronoUnit.DAYS.between(today, last) + 1 else 0
        )
    }.sortedWith(compareBy<BudgetResult> { it.category?.let { c -> if (c.parentId == null) 1 else 2 } ?: 0 }
        .thenBy { it.plan.period }.thenBy { it.plan.seriesId })
}
