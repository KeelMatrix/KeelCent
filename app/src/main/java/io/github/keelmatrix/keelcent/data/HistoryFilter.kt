package io.github.keelmatrix.keelcent.data

import java.io.Serializable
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
    val rows = entries.filter { YearMonth.from(it.date) == month }
    val expenses = rows.filter { it.kind == Kind.EXPENSE }
    val income = rows.filter { it.kind == Kind.INCOME }
    val known = expenses.filter { it.amountIn(unit) != null }
    fun originals(items: List<Entry>) = items.groupBy { it.unit }
        .mapValues { (_, records) -> records.map { it.amount }.checkedSum() }
    return MonthSummary(
        month, rows.total(Kind.INCOME, unit), rows.total(Kind.EXPENSE, unit),
        known.groupBy { root(it.category) }.mapValues { it.value.total(Kind.EXPENSE, unit) },
        known.groupBy { it.memberId }.mapValues { it.value.total(Kind.EXPENSE, unit) },
        income.count { it.amountIn(unit) == null }, expenses.size - known.size,
        originals(expenses), originals(income),
        expenses.filter { it.amountIn(unit) == null }.groupingBy { root(it.category) }.eachCount(),
        income.any { it.quotes[unit]?.estimated == true }, expenses.any { it.quotes[unit]?.estimated == true }
    )
}

fun Iterable<Long>.checkedSum(): Long = fold(0L) { sum, amount -> Math.addExact(sum, amount) }

/** A drill-down and a manually selected filter produce the same set of transactions. */
data class HistoryFilter(
    val month: YearMonth? = null,
    val kind: Kind? = null,
    val category: Category? = null,
    val memberId: String? = null,
    val unit: MoneyUnit? = null,
    val originalUnit: MoneyUnit? = null,
    val missingIn: MoneyUnit? = null,
    val from: LocalDate? = null,
    val through: LocalDate? = null
) : Serializable {
    fun entries(
        profile: Profile,
        query: String = "",
        categoryLabels: Map<Category, String> = emptyMap(),
        kindLabels: Map<Kind, String> = emptyMap()
    ): List<Entry> {
        val terms = query.normalized().split(Regex("\\s+")).filter { it.isNotBlank() }
        val accounts = profile.accounts.associate { it.id to it.name.searchText() }
        val members = profile.members.associate { it.id to it.name.searchText() }
        return profile.entries.filter { entry ->
            if (from != null && entry.date < from || through != null && entry.date > through) return@filter false
            if (month != null && YearMonth.from(entry.date) != month) return@filter false
            if (kind != null && entry.kind != kind) return@filter false
            // Match the stable ID even after a rename or an appearance change.
            if (category != null && entry.category.id != category.id &&
                entry.category.parentId != category.id) return@filter false
            if (memberId != null && entry.memberId != memberId) return@filter false
            if (unit != null && entry.amountIn(unit) == null) return@filter false
            if (originalUnit != null && entry.unit != originalUnit) return@filter false
            if (missingIn != null && entry.amountIn(missingIn) != null) return@filter false
            if (terms.isEmpty()) return@filter true
            val fields = listOfNotNull(
                entry.note.searchText(),
                members[entry.memberId],
                accounts[entry.accountId],
                entry.toAccountId?.let { accounts[it] },
                entry.category.name.searchText(),
                entry.category.parentId?.let { profile.root(entry.category).name.searchText() },
                categoryLabels[entry.category],
                kindLabels[entry.kind],
                entry.unit.name, entry.unit.decimal(entry.amount),
                entry.quotes.entries.joinToString(" ") { (target, quote) -> target.name + " " + target.decimal(quote.amount) }
            ).joinToString(" ").normalized()
            terms.all { it in fields }
        }
    }
}

private fun LocalName.searchText() = "$en $ru"

private fun String.normalized() = lowercase().replace('ё', 'е').replace(',', '.')
