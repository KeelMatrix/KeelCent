package io.github.keelmatrix.keelcent.data

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal fun newId(): String = UUID.randomUUID().toString()

data class LocalName(val en: String, val ru: String = en) : Serializable

enum class Kind { EXPENSE, INCOME, TRANSFER }

enum class MoneyUnit(val scale: Int = 2) {
    USD, KZT, EUR, RUB, GBP, CNY, JPY(0), CHF, CAD, AUD, TRY, AED, KWD(3);

    private val pattern = Regex("-?[0-9]{1,12}" + if (scale == 0) "" else "([.,][0-9]{1,$scale})?")
    internal val maximum = BigDecimal.TEN.pow(12 + scale).longValueExact() - 1

    fun parse(text: String, signed: Boolean = false): Long? {
        val raw = text.trim()
        if (!pattern.matches(raw) || !signed && raw.startsWith('-')) return null
        return BigDecimal(raw.replace(',', '.')).movePointRight(scale).longValueExact()
    }

    fun decimal(amount: Long): String = BigDecimal.valueOf(amount, scale).toPlainString()
}

enum class Symbol {
    GROCERIES, DINING, TRANSPORT, HOME, SHOPPING, HEALTH, FUN, TRAVEL, SALARY, OTHER_INCOME, TRANSFER
}

data class Category(
    val id: String, val kind: Kind, val name: LocalName, val icon: Symbol, val tint: Symbol,
    val parentId: String? = null, val archived: Boolean = false
) : Serializable {
    companion object {
        // A presentation label only. Transfer rows have no category foreign key.
        val TRANSFER = Category("transfer", Kind.TRANSFER, LocalName("Transfer", "Перевод"),
            Symbol.TRANSFER, Symbol.TRANSFER)
    }
}

data class Member(val id: String, val name: LocalName, val archived: Boolean = false, val owner: Boolean = false)
data class Account(val id: String, val name: LocalName, val opening: Long, val archived: Boolean = false)

data class Entry(
    val id: String,
    val kind: Kind,
    val amount: Long,
    val category: Category,
    val accountId: String,
    val toAccountId: String?,
    val memberId: String,
    val date: LocalDate,
    val note: LocalName,
    val time: LocalTime = LocalTime.NOON,
    val zone: String = ZoneId.systemDefault().id,
    val revision: Long = 0
)

fun List<Entry>.total(kind: Kind): Long = fold(0L) { acc, entry ->
    if (entry.kind == kind) Math.addExact(acc, entry.amount) else acc
}

internal val newestFirst = compareByDescending<Entry> { it.date }.thenByDescending { it.time }
    .thenByDescending { it.id }

data class Profile(
    val id: String,
    val name: LocalName,
    val unit: MoneyUnit,
    val accounts: List<Account>,
    val members: List<Member>,
    val budgets: Map<Category, Long>,
    val entries: List<Entry>,
    val categories: List<Category>,
    val favorites: List<Category> = emptyList(),
    val trash: List<Entry> = emptyList(),
    val revision: Long = 1,
    val deleted: Boolean = false
) {
    val activeAccounts = accounts.filterNot { it.archived }
    val activeMembers = members.filterNot { it.archived }
    private val byId = categories.associateBy { it.id }
    fun root(category: Category): Category = category.parentId?.let(byId::getValue) ?: category
    val activeCategories = categories.filter { !it.archived && !root(it).archived }
    val currencyLocked get() = entries.isNotEmpty() || trash.isNotEmpty() ||
        accounts.any { it.opening != 0L } || budgets.values.any { it != 0L }
    fun canArchive(account: Account) = !account.archived && account in accounts && activeAccounts.size > 1

    val balance: Long get() = Math.subtractExact(
        Math.addExact(accounts.fold(0L) { amount, acc -> Math.addExact(amount, acc.opening) },
            entries.total(Kind.INCOME)), entries.total(Kind.EXPENSE)
    )

    fun accountBalance(id: String): Long = entries.fold(accounts.first { it.id == id }.opening) { balance, e ->
        when {
            e.toAccountId == id -> Math.addExact(balance, e.amount)
            e.accountId != id -> balance
            e.kind == Kind.INCOME -> Math.addExact(balance, e.amount)
            else -> Math.subtractExact(balance, e.amount)
        }
    }
}
