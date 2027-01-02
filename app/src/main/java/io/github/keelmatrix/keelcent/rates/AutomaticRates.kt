package io.github.keelmatrix.keelcent.rates

import io.github.keelmatrix.keelcent.data.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A current valuation is separate from historical cash flow and never posted to a wallet. */
internal fun Profile.currentBalance(target: MoneyUnit, rates: RateSnapshot?): Long? {
    var result = 0L
    for ((currency, balance) in balances) {
        if (pending(currency) > 0) return null
        val converted = if (currency == target || balance == 0L) balance
            else rates?.balance(balance, currency, target) ?: return null
        result = try { Math.addExact(result, converted) } catch (_: ArithmeticException) { return null }
    }
    return result
}

/** Price ordinary cash flows in the household's wallets, reporting and applicable budget currencies.
 * Transfers have independent legs and must never acquire a settlement from this path. */
internal fun Entry.missingTargets(profile: Profile): Set<MoneyUnit> = buildSet {
    if (kind == Kind.TRANSFER) return@buildSet
    add(profile.unit)
    for (account in profile.accounts) if (!account.archived || account.id == accountId) add(account.unit)
    if (kind == Kind.EXPENSE) addAll(profile.budgetTargets(category, date))
    remove(unit)
    removeAll(quotes.keys)
}

internal fun Entry.priced(targets: Set<MoneyUnit>, rates: RateSnapshot?): Entry {
    if (rates == null || rates.date != date || kind == Kind.TRANSFER) return this
    val extra = buildMap {
        for (target in targets) {
            if (target !in quotes && target != unit)
                rates.quote(amount, unit, target)?.let { put(target, it) }
        }
    }
    return if (extra.isEmpty()) this else copy(quotes = quotes + extra)
}

/** Price a selected display currency for older records or a newly chosen reporting unit.
 * No wallet settlements, transfer legs, journal events or stored quotes are changed. */
internal suspend fun Profile.forReport(
    target: MoneyUnit, spans: List<DateSpan>, lookup: suspend (LocalDate) -> RateSnapshot?
): Profile {
    val wallets = accounts.associate { it.id to it.unit }
    val candidates = entries.asSequence().filter { row ->
        row.kind != Kind.TRANSFER && row.amountIn(target) == null &&
            wallets[row.accountId] != target && spans.any { row.date in it.start..it.end }
    }.groupBy { it.date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    if (candidates.isEmpty()) return this
    val changed = mutableMapOf<String, Entry>()
    val targets = setOf(target)
    // Reserve headroom for every saved target posting, including Trash and openings.
    var room = Long.MAX_VALUE
    for (account in accounts) if (account.unit == target) room -= kotlin.math.abs(account.opening)
    for (row in entries.asSequence() + trash.asSequence()) room -= row.amountIn(target) ?: 0L
    for (batch in candidates.values) {
        currentCoroutineContext().ensureActive()
        val latest = batch.maxOf { it.date }
        val table = lookup(latest) ?: continue
        if (table.date != latest) continue
        for ((day, rows) in batch.groupBy { it.date }) {
            val daily = table.forDay(day)
            for (row in rows) {
                val priced = row.priced(targets, daily)
                val value = priced.amountIn(target) ?: continue
                if (value <= room) {
                    changed[row.id] = priced
                    room -= value
                }
            }
        }
    }
    return if (changed.isEmpty()) this else copy(entries = entries.map { changed[it.id] ?: it })
}
