package io.github.keelmatrix.keelcent.data

import java.io.Serializable
import java.time.YearMonth

/** A drill-down and a manually selected filter produce the same set of transactions. */
data class HistoryFilter(
    val month: YearMonth? = null,
    val kind: Kind? = null,
    val category: Category? = null,
    val memberId: Int? = null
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
            if (category != null && entry.category != category) return@filter false
            if (memberId != null && entry.memberId != memberId) return@filter false
            if (terms.isEmpty()) return@filter true
            val fields = listOfNotNull(
                entry.note.searchText(),
                members[entry.memberId],
                accounts[entry.accountId],
                entry.toAccountId?.let { accounts[it] },
                categoryLabels[entry.category],
                kindLabels[entry.kind],
                "${entry.amount / 100}.${(entry.amount % 100).toString().padStart(2, '0')}"
            ).joinToString(" ").normalized()
            terms.all { it in fields }
        }
    }
}

private fun LocalName.searchText() = "$en $ru"

private fun String.normalized() = lowercase().replace('ё', 'е').replace(',', '.')
