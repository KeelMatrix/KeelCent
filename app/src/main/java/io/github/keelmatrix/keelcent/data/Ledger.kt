package io.github.keelmatrix.keelcent.data

import java.time.LocalDate

data class LocalName(val en: String, val ru: String = en)

enum class Kind { EXPENSE, INCOME, TRANSFER }

enum class MoneyUnit { USD, KZT }

enum class Category(val kind: Kind = Kind.EXPENSE) {
    GROCERIES, DINING, TRANSPORT, HOME, SHOPPING, HEALTH, FUN, TRAVEL,
    SALARY(Kind.INCOME), OTHER_INCOME(Kind.INCOME), TRANSFER(Kind.TRANSFER)
}

data class Member(val id: Int, val name: LocalName)

/** All monetary values use the profile's minor units (cents or tiyn). */
data class Account(val id: Int, val name: LocalName, val opening: Long)

data class Entry(
    val id: Long,
    val kind: Kind,
    val amount: Long,
    val category: Category,
    val accountId: Int,
    val toAccountId: Int?,
    val memberId: Int,
    val date: LocalDate,
    val note: LocalName
)

fun List<Entry>.total(kind: Kind): Long = sumOf { if (it.kind == kind) it.amount else 0L }

private val newestFirst = compareByDescending<Entry> { it.date }.thenByDescending { it.id }

data class Profile(
    val id: Int,
    val name: LocalName,
    val unit: MoneyUnit,
    val accounts: List<Account>,
    val members: List<Member>,
    val budgets: Map<Category, Long>,
    val entries: List<Entry>
) {
    val balance: Long
        get() = accounts.sumOf { it.opening } + entries.total(Kind.INCOME) - entries.total(Kind.EXPENSE)

    fun accountBalance(id: Int): Long {
        val account = accounts.first { it.id == id }
        return account.opening + entries.sumOf {
            when {
                it.toAccountId == id -> it.amount
                it.accountId != id -> 0L
                it.kind == Kind.INCOME -> it.amount
                else -> -it.amount
            }
        }
    }

    val nextEntryId: Long get() = (entries.maxOfOrNull { it.id } ?: 0L) + 1

    fun withEntry(entry: Entry): Profile = copy(entries = entries + entry).validated()

    internal fun validated(): Profile {
        require(name.en.isNotBlank() && name.ru.isNotBlank())
        val accountIds = accounts.map { it.id }.toSet()
        val memberIds = members.map { it.id }.toSet()
        require(accounts.isNotEmpty() && accounts.size == accountIds.size)
        require(members.isNotEmpty() && members.size == memberIds.size)
        require(budgets.all { (category, amount) -> category.kind == Kind.EXPENSE && amount >= 0 })
        require(entries.distinctBy { it.id }.size == entries.size)
        for (entry in entries) {
            require(entry.amount > 0 && entry.category.kind == entry.kind)
            require(entry.memberId in memberIds && entry.accountId in accountIds)
            if (entry.kind == Kind.TRANSFER) {
                require(entry.toAccountId != null && entry.toAccountId in accountIds)
                require(entry.toAccountId != entry.accountId)
            } else {
                require(entry.toAccountId == null)
            }
        }
        return copy(entries = entries.sortedWith(newestFirst))
    }

    /** Read-only projection. Round each line once so visible details add up to visible totals. */
    fun displayedIn(unit: MoneyUnit): Profile {
        if (unit == this.unit) return this
        fun value(amount: Long) = convert(amount, this.unit, unit)
        return copy(
            unit = unit,
            accounts = accounts.map { it.copy(opening = value(it.opening)) },
            budgets = budgets.mapValues { value(it.value) },
            entries = entries.map { it.copy(amount = value(it.amount)) }
        )
    }
}

/** Illustrative sample rate. Both currencies use two fractional digits. */
private const val KZT_PER_USD = 500L

fun convert(amount: Long, from: MoneyUnit, to: MoneyUnit): Long {
    if (from == to) return amount
    if (from == MoneyUnit.USD) return Math.multiplyExact(amount, KZT_PER_USD)
    val remainder = amount % KZT_PER_USD
    val rounding = when {
        remainder >= KZT_PER_USD / 2 -> 1L
        remainder <= -KZT_PER_USD / 2 -> -1L
        else -> 0L
    }
    return amount / KZT_PER_USD + rounding
}
