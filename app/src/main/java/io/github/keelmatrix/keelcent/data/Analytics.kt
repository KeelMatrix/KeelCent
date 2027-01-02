package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

private fun percentOf(value: BigInteger, base: Long): BigDecimal? {
    if (base == 0L) return null
    return value.toBigDecimal().movePointRight(2)
        .divide(BigDecimal.valueOf(base).abs(), 2, RoundingMode.HALF_EVEN)
}

/** Money remains in minor units. Missing postings never become zero-valued postings. */
data class Measure(
    val known: Long,
    val missing: Int,
    val estimated: Boolean,
    val count: Int,
    val filter: HistoryFilter
) {
    fun changeFrom(previous: Measure): ChangeAmount? {
        if (missing != 0 || previous.missing != 0) return null
        val delta = known.toBigInteger() - previous.known.toBigInteger()
        return ChangeAmount(delta, percentOf(delta, previous.known))
    }
}

data class ChangeAmount(val delta: BigInteger, val percent: BigDecimal?)

private val flowKinds = setOf(Kind.EXPENSE, Kind.INCOME)

// Keep both restrictions when a single-type drill would otherwise broaden its source query.
private fun HistoryFilter.only(type: Kind) =
    if (kind == null || kind == type) copy(kind = type) else copy(kinds = setOf(type))

private fun HistoryFilter.noTransfers(): HistoryFilter = when {
    kind == Kind.TRANSFER -> copy(kinds = flowKinds)
    kind != null -> this
    kinds.isEmpty() -> copy(kinds = flowKinds)
    kinds == setOf(Kind.TRANSFER) -> copy(kind = Kind.EXPENSE)
    else -> copy(kinds = kinds.intersect(flowKinds))
}

data class CashFlow(val income: Measure, val expenses: Measure, val filter: HistoryFilter) {
    val net = Measure(
        Math.subtractExact(income.known, expenses.known), income.missing + expenses.missing,
        income.estimated || expenses.estimated, income.count + expenses.count, filter.noTransfers()
    )
    val savings: BigDecimal? = if (net.missing == 0 && income.known > 0)
        percentOf(net.known.toBigInteger(), income.known) else null
}

private class Accumulator(val unit: MoneyUnit, var known: Long = 0L) {
    private var missing = 0
    private var estimated = false
    private var count = 0

    fun post(entry: Entry, debit: Boolean = false) {
        count++
        val amount = entry.amountIn(unit)
        if (amount == null) missing++
        else {
            known = if (debit) Math.subtractExact(known, amount) else Math.addExact(known, amount)
            if (entry.quotes[unit]?.estimated == true) estimated = true
        }
    }

    fun snapshot(filter: HistoryFilter) = Measure(known, missing, estimated, count, filter)

    fun addPeriod(period: Accumulator) {
        require(unit == period.unit)
        known = Math.addExact(known, period.known)
        missing += period.missing
        estimated = estimated || period.estimated
        count += period.count
    }
}

private class FlowAccumulator(unit: MoneyUnit) {
    private val income = Accumulator(unit)
    private val expenses = Accumulator(unit)
    fun post(entry: Entry) = when (entry.kind) {
        Kind.INCOME -> income.post(entry)
        Kind.EXPENSE -> expenses.post(entry)
        Kind.TRANSFER -> Unit
    }

    fun snapshot(filter: HistoryFilter) = CashFlow(
        income.snapshot(filter.only(Kind.INCOME)), expenses.snapshot(filter.only(Kind.EXPENSE)), filter
    )
}

/** Caller supplies exactly the rows selected by [filter]. Transfers affect balances only. */
fun List<Entry>.flow(unit: MoneyUnit, filter: HistoryFilter = HistoryFilter()): CashFlow {
    val result = FlowAccumulator(unit)
    for (entry in this) result.post(entry)
    return result.snapshot(filter)
}

/** Original amounts only. Missing amounts are a subset, never a second copy of known postings. */
internal fun List<Entry>.originalFlows(
    filter: HistoryFilter, missingIn: MoneyUnit? = null
): Map<MoneyUnit, CashFlow> = asSequence()
    .filter { it.kind != Kind.TRANSFER && (missingIn == null || it.amountIn(missingIn) == null) }
    .groupBy { it.unit }.toSortedMap(compareBy({ it.name }, { it.scale }))
    .mapValues { (currency, items) ->
        items.flow(currency, filter.copy(originalUnit = currency, missingIn = missingIn ?: filter.missingIn))
    }

data class FlowPoint(val span: DateSpan, val flow: CashFlow)
data class BalancePoint(val span: DateSpan, val balance: Measure)
enum class Breakdown { CATEGORY, SUBCATEGORY, PAYER, CREATOR, ACCOUNT, CURRENCY, RECURRENCE }
data class Rank(val key: String, val amount: Measure, val unit: MoneyUnit, val percent: BigDecimal?)

/** One immutable, permission-scoped read. Never requests exchange rates or cloud snapshots. */
fun Profile.analytics(
    span: DateSpan,
    filter: HistoryFilter = HistoryFilter(),
    grain: Grain = span.recommendedGrain(),
    unit: MoneyUnit = this.unit
): Analytics = Analytics(this, span, span.applyTo(filter), grain, unit)

class Analytics internal constructor(
    private val profile: Profile,
    val span: DateSpan,
    val filter: HistoryFilter,
    requestedGrain: Grain,
    val unit: MoneyUnit
) {
    val grain = span.grains().first { it >= requestedGrain }
    private val buckets = grain.buckets(span)
    private val startIndex = grain.index(span.start)
    private val rows = filter.entries(profile)
    val flow = rows.flow(unit, filter)
    val originalFlows by lazy { rows.originalFlows(filter) }
    val unpricedFlows by lazy { rows.originalFlows(filter, unit) }

    private fun average(period: Grain): Long? {
        if (flow.expenses.missing != 0) return null
        return BigDecimal.valueOf(flow.expenses.known)
            .divide(BigDecimal.valueOf(period.count(span)), 0, RoundingMode.HALF_EVEN).longValueExact()
    }

    val daily = average(Grain.DAY)
    val weekly = average(Grain.WEEK)
    val monthly = average(Grain.MONTH)

    val timeline: List<FlowPoint> = run {
        val totals = Array(buckets.size) { FlowAccumulator(unit) }
        for (entry in rows) totals[(grain.index(entry.date) - startIndex).toInt()].post(entry)
        buckets.mapIndexed { index, bucket ->
            FlowPoint(bucket, totals[index].snapshot(bucket.applyTo(filter)))
        }
    }

    // A bounded leader board avoids sorting or copying the entire history to show five purchases.
    val largest: List<Entry> = run {
        val order = compareByDescending<Entry> { it.amountIn(unit) }.then(newestFirst)
        val leaders = ArrayList<Entry>(6)
        for (entry in rows) {
            if (entry.kind != Kind.EXPENSE || entry.amountIn(unit) == null) continue
            if (leaders.size == 5 && order.compare(entry, leaders.last()) >= 0) continue
            leaders.add(entry)
            leaders.sortWith(order)
            if (leaders.size > 5) leaders.removeAt(5)
        }
        leaders
    }

    // Each rank owns its precise query, including parent scope, independent of any localized label.
    private val ranks = Breakdown.entries.associateWith { group -> lazy { rank(group) } }
    fun breakdown(group: Breakdown): List<Rank> = ranks.getValue(group).value
    val incomeByCurrency: List<Rank> by lazy { rank(Breakdown.CURRENCY, Kind.INCOME) }

    private fun rank(group: Breakdown, type: Kind = Kind.EXPENSE): List<Rank> {
        val original = group == Breakdown.CURRENCY
        val total = if (type == Kind.EXPENSE) flow.expenses else flow.income
        val base = total.filter
        class Part(val key: String, val scope: HistoryFilter, val sum: Accumulator, val equivalent: Accumulator)
        val groups = LinkedHashMap<Any, Part>()
        for (entry in rows) {
            if (entry.kind != type) continue
            val key: Any = when (group) {
                Breakdown.CATEGORY -> profile.root(entry.category).id
                Breakdown.SUBCATEGORY -> entry.category.id
                Breakdown.PAYER -> entry.memberId
                Breakdown.CREATOR -> profile.creatorId(entry)
                Breakdown.ACCOUNT -> entry.accountId
                Breakdown.CURRENCY -> entry.unit // Retain historical scale as well as code.
                Breakdown.RECURRENCE -> entry.scheduleId != null
            }
            val part = groups.getOrPut(key) {
                val id = key.toString()
                val scope = when (group) {
                    Breakdown.CATEGORY -> base.copy(category = base.category ?: profile.root(entry.category))
                    Breakdown.SUBCATEGORY -> base.copy(directCategoryId = id)
                    Breakdown.PAYER -> base.copy(memberId = id)
                    Breakdown.CREATOR -> base.copy(creatorId = id)
                    Breakdown.ACCOUNT -> base.copy(accountId = id)
                    Breakdown.CURRENCY -> base.copy(originalUnit = entry.unit)
                    Breakdown.RECURRENCE -> base.copy(recurring = entry.scheduleId != null)
                }
                val amount = Accumulator(if (original) entry.unit else unit)
                Part(id, scope, amount, if (original) Accumulator(unit) else amount)
            }
            part.sum.post(entry)
            if (original) part.equivalent.post(entry)
        }
        // Ordering and percentages use only compatible values. Never compare raw original units.
        val ordered = if (original && total.missing > 0) groups.values.sortedBy { it.key }
            else groups.values.sortedByDescending { it.equivalent.known }
        return ordered.map {
            val share = if (total.missing == 0) percentOf(it.equivalent.known.toBigInteger(), total.known) else null
            Rank(it.key, it.sum.snapshot(it.scope), it.sum.unit, share)
        }
    }

    /** Opening + cumulative native postings, including both transfer legs and pre-range history. */
    val balances: Map<Account, List<BalancePoint>> by lazy {
        if (profile.deleted || Right.VIEW !in profile.rights) return@lazy emptyMap()
        val accounts = profile.accounts.filter { account ->
            (filter.accountId == null || filter.accountId == account.id) &&
                (filter.accountIds.isEmpty() || account.id in filter.accountIds)
        }
        val postings = accounts.associate { it.id to ArrayList<Entry>() }
        for (entry in profile.entries) {
            if (entry.date > span.end) continue
            postings[entry.accountId]?.add(entry)
            entry.toAccountId?.let { postings[it]?.add(entry) }
        }
        accounts.associateWith { account -> BalanceSeries(account, postings.getValue(account.id)) }
    }

    // Build only the account series actually opened. Changing accounts never rescans the whole ledger.
    private inner class BalanceSeries(account: Account, records: List<Entry>) : AbstractList<BalancePoint>() {
        override val size: Int get() = buckets.size
        override fun get(index: Int) = values[index]
        private val values: List<BalancePoint> by lazy {
            val position = Accumulator(account.unit, account.opening)
            val changes = Array(size) { Accumulator(account.unit) }
            for (entry in records) {
                val index = (grain.index(entry.date) - startIndex).coerceAtLeast(0).toInt()
                val debit = entry.accountId == account.id && entry.kind != Kind.INCOME
                changes[index].post(entry, debit)
            }
            buckets.mapIndexed { index, bucket ->
                position.addPeriod(changes[index])
                val allToDate = HistoryFilter(accountId = account.id, through = bucket.end)
                BalancePoint(bucket, position.snapshot(allToDate))
            }
        }
    }
}
