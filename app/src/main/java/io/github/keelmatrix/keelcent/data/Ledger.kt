package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal fun newId(): String = UUID.randomUUID().toString()

data class LocalName(val en: String, val ru: String = en) : Serializable

enum class Kind { EXPENSE, INCOME, TRANSFER }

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
data class Account(val id: String, val name: LocalName, val opening: Long, val archived: Boolean = false,
    val unit: MoneyUnit)

/** Direct settlement, manual rate, or a dated reference estimate. Never look up a saved rate again. */
data class Quote(
    val amount: Long, val rate: String? = null, val source: String? = null, val effectiveDate: LocalDate? = null
) {
    val estimated get() = source != null

    init {
        require(if (source == null) effectiveDate == null
            else source == FRANKFURTER && effectiveDate != null && !rate.isNullOrEmpty())
    }

    companion object {
        const val FRANKFURTER = "F"

        fun encode(quotes: Map<MoneyUnit, Quote>): String =
            quotes.entries.sortedBy { it.key.name }.joinToString(";") { (unit, quote) ->
                val suffix = if (quote.estimated) ":${quote.source}:${quote.effectiveDate}" else ""
                "${unit.name}:${unit.scale}:${quote.amount}:${quote.rate.orEmpty()}$suffix"
            }

        fun decode(text: String): Map<MoneyUnit, Quote> = buildMap {
            if (text.isEmpty()) return@buildMap
            for (record in text.split(';')) {
                val fields = record.split(':')
                require(fields.size == 4 || fields.size == 6)
                val unit = MoneyUnit.valueOf(fields[0], fields[1].toInt())
                require(unit !in this)
                put(unit, Quote(fields[2].toLong(), fields[3].ifEmpty { null },
                    fields.getOrNull(4), fields.getOrNull(5)?.let(LocalDate::parse)))
            }
        }

        private val pattern = Regex("[0-9]{1,24}([.,][0-9]{1,24})?")

        // Major target units per one original major unit. Round only the final posting.
        fun fromRate(amount: Long, unit: MoneyUnit, target: MoneyUnit, rate: String): Quote? {
            val raw = rate.trim()
            if (unit == target || amount !in 1..unit.maximum || !pattern.matches(raw)) return null
            val multiplier = BigDecimal(raw.replace(',', '.'))
            if (multiplier.signum() != 1) return null
            val minor = BigDecimal.valueOf(amount, unit.scale).multiply(multiplier)
                .movePointRight(target.scale).setScale(0, RoundingMode.HALF_EVEN)
            if (minor.signum() != 1 || minor > BigDecimal.valueOf(target.maximum)) return null
            return Quote(minor.longValueExact(), multiplier.toPlainString())
        }
    }
}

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
    val revision: Long = 0,
    val unit: MoneyUnit,
    val quotes: Map<MoneyUnit, Quote> = emptyMap(),
    val scheduleId: String? = null,
    val scheduledDate: LocalDate? = null
) {
    fun amountIn(target: MoneyUnit): Long? = if (target == unit) amount else quotes[target]?.amount
}

/** Known partial amount. Callers must communicate missing rows separately. */
fun List<Entry>.total(kind: Kind, unit: MoneyUnit): Long = fold(0L) { acc, entry ->
    if (entry.kind == kind) Math.addExact(acc, entry.amountIn(unit) ?: 0L) else acc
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
    val deleted: Boolean = false,
    val budgetUnits: Map<Category, MoneyUnit> = budgets.keys.associateWith { unit },
    val ownerUid: String? = null,
    val rights: Set<Right> = Right.entries.toSet(),
    val payerId: String? = null,
    val recordedHere: Set<String>? = null,
    val plans: List<BudgetPlan> = emptyList(),
    val schedules: List<Schedule> = emptyList(),
    val skips: List<Skip> = emptyList(),
    // Read-only projection of original creation receipts. These values never enter a financial write.
    val creators: Map<String, String> = emptyMap(),
    val creatorLabels: Map<String, String> = emptyMap(),
    val viewerKey: String = "device"
) {
    fun creatorId(entry: Entry): String = creators[entry.id] ?: "unknown"
    val creatorKeys by lazy { entries.mapTo(sortedSetOf()) { creatorId(it) }.toList() }
    val activeAccounts = accounts.filterNot { it.archived }
    val activeMembers = members.filterNot { it.archived }
    private val byId = categories.associateBy { it.id }
    fun root(category: Category): Category = category.parentId?.let(byId::getValue) ?: category
    val activeCategories = categories.filter { !it.archived && !root(it).archived }
    fun canArchive(account: Account) = !account.archived && account in accounts && activeAccounts.size > 1
    fun budgetUnit(category: Category) = budgetUnits[root(category)] ?: unit

    // Keep partial balances in each account's own unit. One missing leg never hides a known one.
    private class Position(var known: Long, var missing: Int = 0, var estimated: Boolean = false)
    private val positions by lazy {
        val result = accounts.associate { it.id to Position(it.opening) }
        val units = accounts.associate { it.id to it.unit }
        fun post(id: String, entry: Entry, debit: Boolean) {
            val position = result.getValue(id)
            val target = units.getValue(id)
            val amount = entry.amountIn(target)
            if (entry.quotes[target]?.estimated == true) position.estimated = true
            if (amount == null) position.missing++
            else position.known = if (debit) Math.subtractExact(position.known, amount)
                else Math.addExact(position.known, amount)
        }
        for (entry in entries) {
            post(entry.accountId, entry, entry.kind != Kind.INCOME)
            entry.toAccountId?.let { post(it, entry, false) }
        }
        result
    }

    val balances by lazy {
        accounts.groupBy { it.unit }.mapValues { (_, wallets) ->
            wallets.map { accountBalance(it.id) }.checkedSum()
        }
    }
    fun accountBalance(id: String): Long = positions.getValue(id).known
    fun estimated(id: String): Boolean = positions.getValue(id).estimated
    fun estimated(unit: MoneyUnit) = accounts.any { it.unit == unit && estimated(it.id) }
    fun pending(id: String): Int = positions.getValue(id).missing
    fun pending(unit: MoneyUnit): Int = accounts.filter { it.unit == unit }.sumOf { pending(it.id) }
}
