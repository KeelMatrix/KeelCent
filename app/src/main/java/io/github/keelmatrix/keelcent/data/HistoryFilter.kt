package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** Group each expense exactly once, including those recorded against archived categories. */
data class MonthSummary(
    val month: YearMonth,
    val income: Long,
    val spent: Long,
    val categories: Map<Category, Long>,
    val members: Map<String, Long>,
    val missingIncome: Int,
    val missingExpenses: Int,
    val spendingByUnit: Map<MoneyUnit, Long>,
    val incomeByUnit: Map<MoneyUnit, Long>,
    val missingCategories: Map<Category, Int>,
    val estimatedIncome: Boolean = false,
    val estimatedExpenses: Boolean = false
)

fun Profile.monthSummary(month: YearMonth, unit: MoneyUnit = this.unit): MonthSummary {
    val filter = HistoryFilter(month = month)
    val rows = filter.entries(this)
    val flow = rows.flow(unit, filter)
    val expenses = rows.filter { it.kind == Kind.EXPENSE }
    val income = rows.filter { it.kind == Kind.INCOME }
    val known = expenses.filter { it.amountIn(unit) != null }
    fun originals(items: List<Entry>) = items.groupBy { it.unit }
        .mapValues { (_, records) -> records.map { it.amount }.checkedSum() }
    return MonthSummary(
        month, flow.income.known, flow.expenses.known,
        known.groupBy { root(it.category) }.mapValues { it.value.total(Kind.EXPENSE, unit) },
        known.groupBy { it.memberId }.mapValues { it.value.total(Kind.EXPENSE, unit) },
        flow.income.missing, flow.expenses.missing,
        originals(expenses), originals(income),
        expenses.filter { it.amountIn(unit) == null }.groupingBy { root(it.category) }.eachCount(),
        flow.income.estimated, flow.expenses.estimated
    )
}

fun Iterable<Long>.checkedSum(): Long = fold(0L) { sum, amount -> Math.addExact(sum, amount) }

enum class ConversionState { CONFIRMED, ESTIMATED, UNRESOLVED }

fun Entry.conversionState(target: MoneyUnit): ConversionState = when {
    unit == target -> ConversionState.CONFIRMED
    quotes[target]?.estimated == true -> ConversionState.ESTIMATED
    quotes[target] == null -> ConversionState.UNRESOLVED
    else -> ConversionState.CONFIRMED
}

/**
 * Values within one facet are alternatives. Independent facets and report-specific
 * restrictions intersect, so selecting a chart segment can never broaden the source query.
 * Amount bounds compare original major units per entry without converting or summing units.
 */
data class HistoryFilter(
    val month: YearMonth? = null,
    val kind: Kind? = null,
    val category: Category? = null,
    val memberId: String? = null,
    val unit: MoneyUnit? = null,
    val originalUnit: MoneyUnit? = null,
    val missingIn: MoneyUnit? = null,
    val from: LocalDate? = null,
    val through: LocalDate? = null,
    val accountIds: Set<String> = emptySet(),
    val categoryIds: Set<String> = emptySet(),
    val payerIds: Set<String> = emptySet(),
    val creatorIds: Set<String> = emptySet(),
    val kinds: Set<Kind> = emptySet(),
    val currencies: Set<MoneyUnit> = emptySet(),
    val minimum: BigDecimal? = null,
    val maximum: BigDecimal? = null,
    val recurring: Boolean? = null,
    val conversions: Set<ConversionState> = emptySet(),
    val search: String = "",
    val directCategoryId: String? = null,
    val accountId: String? = null,
    val creatorId: String? = null,
    val entryId: String? = null
) : Serializable {
    fun withoutDates() = copy(month = null, from = null, through = null)
    fun isFiltered() = withoutDates() != HistoryFilter()

    fun entries(
        profile: Profile,
        query: String = "",
        categoryLabels: Map<Category, String> = emptyMap(),
        kindLabels: Map<Kind, String> = emptyMap()
    ): List<Entry> {
        if (profile.deleted || Right.VIEW !in profile.rights) return emptyList()
        val text = "$search $query".trim()
        if (text.isEmpty() && this == HistoryFilter()) return profile.entries
        val terms = if (text.isEmpty()) emptyList() else text.normalized().split(spaces)
        val accounts = if (terms.isEmpty()) emptyMap() else profile.accounts.associate { it.id to it.name.searchText() }
        val members = if (terms.isEmpty()) emptyMap() else profile.members.associate { it.id to it.name.searchText() }
        return profile.entries.filter { entry ->
            if (entryId != null && entry.id != entryId) return@filter false
            if (from != null && entry.date < from || through != null && entry.date > through) return@filter false
            if (month != null && (entry.date.year != month.year || entry.date.month != month.month)) return@filter false
            if (kind != null && entry.kind != kind || kinds.isNotEmpty() && entry.kind !in kinds) return@filter false
            if (accountId != null && entry.accountId != accountId && entry.toAccountId != accountId) return@filter false
            if (accountIds.isNotEmpty() && entry.accountId !in accountIds &&
                (entry.toAccountId == null || entry.toAccountId !in accountIds)) return@filter false
            if (category != null && entry.category.id != category.id &&
                entry.category.parentId != category.id) return@filter false
            if (directCategoryId != null && entry.category.id != directCategoryId) return@filter false
            if (categoryIds.isNotEmpty() && entry.category.id !in categoryIds &&
                (entry.category.parentId == null || entry.category.parentId !in categoryIds)) return@filter false
            if (memberId != null && entry.memberId != memberId ||
                payerIds.isNotEmpty() && entry.memberId !in payerIds) return@filter false
            if (creatorId != null && profile.creatorId(entry) != creatorId ||
                creatorIds.isNotEmpty() && profile.creatorId(entry) !in creatorIds) return@filter false
            if (unit != null && entry.amountIn(unit) == null) return@filter false
            if (originalUnit != null && entry.unit != originalUnit ||
                currencies.isNotEmpty() && entry.unit !in currencies) return@filter false
            if (missingIn != null && entry.amountIn(missingIn) != null) return@filter false
            if (recurring != null && (entry.scheduleId != null) != recurring) return@filter false
            if (conversions.isNotEmpty() && entry.conversionState(profile.unit) !in conversions) return@filter false
            if (minimum != null || maximum != null) {
                val amount = BigDecimal.valueOf(entry.amount, entry.unit.scale)
                if (minimum != null && amount < minimum || maximum != null && amount > maximum) return@filter false
            }
            if (terms.isEmpty()) return@filter true
            val fields = listOfNotNull(
                entry.note.searchText(),
                members[entry.memberId],
                profile.creatorLabels[profile.creatorId(entry)],
                accounts[entry.accountId],
                entry.toAccountId?.let { accounts[it] },
                entry.category.name.searchText(),
                entry.category.parentId?.let { profile.root(entry.category).name.searchText() },
                categoryLabels[entry.category],
                kindLabels[entry.kind],
                when (entry.kind) {
                    Kind.EXPENSE -> "Expense Расход"
                    Kind.INCOME -> "Income Доход"
                    Kind.TRANSFER -> "Transfer Перевод"
                },
                entry.unit.name, entry.unit.decimal(entry.amount),
                entry.quotes.entries.joinToString(" ") { (target, quote) -> target.name + " " + target.decimal(quote.amount) }
            ).joinToString(" ").normalized()
            terms.all { it in fields }
        }
    }
}

private val spaces = Regex("\\s+")
private fun LocalName.searchText() = "$en $ru"
private fun String.normalized() = lowercase().replace('ё', 'е').replace(',', '.')
