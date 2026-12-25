package io.github.keelmatrix.keelcent.data

import java.io.Serializable
import java.time.YearMonth

/** Group each expense exactly once, including those recorded against archived categories. */
data class MonthSummary(
    val month: YearMonth,
    val income: Long,
    val spent: Long,
    val categories: Map<Category, Long>,
    val members: Map<String, Long>
)

fun Profile.monthSummary(month: YearMonth): MonthSummary {
    val rows = entries.filter { YearMonth.from(it.date) == month }
    val expenses = rows.filter { it.kind == Kind.EXPENSE }
    return MonthSummary(
        month, rows.total(Kind.INCOME), rows.total(Kind.EXPENSE),
        expenses.groupBy { root(it.category) }.mapValues { it.value.total(Kind.EXPENSE) },
        expenses.groupBy { it.memberId }.mapValues { it.value.total(Kind.EXPENSE) }
    )
}

fun Iterable<Long>.checkedSum(): Long = fold(0L) { sum, amount -> Math.addExact(sum, amount) }

/** A drill-down and a manually selected filter produce the same set of transactions. */
data class HistoryFilter(
    val month: YearMonth? = null,
    val kind: Kind? = null,
    val category: Category? = null,
    val memberId: String? = null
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
            if (month != null && YearMonth.from(entry.date) != month) return@filter false
            if (kind != null && entry.kind != kind) return@filter false
            // Match the stable ID even after a rename or an appearance change.
            if (category != null && entry.category.id != category.id &&
                entry.category.parentId != category.id) return@filter false
            if (memberId != null && entry.memberId != memberId) return@filter false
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
                profile.unit.decimal(entry.amount)
            ).joinToString(" ").normalized()
            terms.all { it in fields }
        }
    }
}

private fun LocalName.searchText() = "$en $ru"

private fun String.normalized() = lowercase().replace('ё', 'е').replace(',', '.')
