package io.github.keelmatrix.keelcent.data

import java.math.BigDecimal
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyticsTest {
    private val usd = MoneyUnit.USD
    private val eur = MoneyUnit.EUR
    private val span = DateSpan(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 3, 4))
    private val wallet = Account("wallet", LocalName("Wallet"), -1000, unit = usd)
    private val bank = Account("bank", LocalName("Bank"), 730, archived = true, unit = eur)
    private val food = Category("food", Kind.EXPENSE, LocalName("Food"), Symbol.DINING, Symbol.DINING)
    private val coffee = food.copy(id = "coffee", name = LocalName("Coffee"), parentId = food.id, archived = true)
    private val pay = Category("pay", Kind.INCOME, LocalName("Pay"), Symbol.SALARY, Symbol.SALARY)
    private val direct = Entry(
        "d", Kind.EXPENSE, 100, food, wallet.id, null, "alice", span.start,
        LocalName("Breakfast"), LocalTime.MIDNIGHT, "Pacific/Kiritimati", unit = usd
    )
    private val before = direct.copy(id = "before", amount = 500, date = span.start.minusDays(1))
    private val income = direct.copy(id = "in", amount = 2000, kind = Kind.INCOME, category = pay)
    private val estimate = Quote(250, "1.25", Quote.FRANKFURTER, span.start)
    private val recurring = direct.copy(
        id = "coffee", amount = 200, date = span.start.plusDays(1), category = coffee,
        unit = eur, quotes = mapOf(usd to estimate), scheduleId = "s", scheduledDate = span.start.plusDays(1)
    )
    private val transfer = direct.copy(
        id = "transfer", amount = 400, date = span.start.plusDays(2), category = Category.TRANSFER,
        kind = Kind.TRANSFER, toAccountId = bank.id, quotes = mapOf(eur to Quote(300))
    )
    private val card = direct.copy(
        id = "card", amount = 300, accountId = bank.id, date = span.start.plusDays(3),
        quotes = mapOf(eur to Quote(270)), category = coffee, memberId = "bob"
    )
    private val last = direct.copy(
        id = "last", amount = 100, accountId = bank.id, date = span.end,
        unit = eur, time = LocalTime.MAX, zone = "Pacific/Honolulu"
    )
    private val profile = Profile(
        id = "profile", name = LocalName("Synthetic"), unit = usd,
        accounts = listOf(wallet, bank), members = listOf(
            Member("alice", LocalName("Alice"), owner = true), Member("bob", LocalName("Bob"), archived = true)
        ), categories = listOf(food, coffee, pay),
        entries = listOf(last, card, transfer, recurring, income, direct, before),
        trash = listOf(direct.copy(id = "trash", amount = 90000)), budgets = emptyMap(),
        creators = mapOf("coffee" to "other", "card" to "owner", "d" to "owner")
    )

    private fun complete() = profile.copy(
        entries = profile.entries.map { if (it == last) it.copy(quotes = mapOf(usd to Quote(125))) else it }
    )

    private fun reconcile(data: Profile, measure: Measure, unit: MoneyUnit, net: Boolean = false) {
        val entries = measure.filter.entries(data)
        assertEquals(measure.count, entries.size)
        assertEquals(measure.missing, entries.count { it.amountIn(unit) == null })
        assertEquals(measure.estimated, entries.any { it.quotes[unit]?.estimated == true })
        assertTrue(entries.none { it.kind == Kind.TRANSFER })
        val amounts = entries.mapNotNull { entry ->
            entry.amountIn(unit)?.let { if (net && entry.kind == Kind.EXPENSE) -it else it }
        }
        assertEquals(measure.known, amounts.checkedSum())
    }

    @Test
    fun incompleteResultsKeepSourceAmountsAndSuppressUnsupportedMetrics() {
        val report = profile.analytics(span)
        assertEquals(650L, report.flow.expenses.known)
        assertEquals(1, report.flow.expenses.missing)
        assertTrue(report.flow.net.estimated)
        assertEquals(1350L, report.flow.net.known)
        assertNull(report.flow.savings)
        assertNull(report.daily)
        assertNull(report.weekly)
        assertNull(report.monthly)
        assertNull(report.flow.net.changeFrom(complete().analytics(span).flow.net))
        assertEquals(listOf(card, recurring, direct), report.largest)
        val original = report.breakdown(Breakdown.CURRENCY)
        assertEquals(mapOf(eur to 300L, usd to 400L), original.associate { it.unit to it.amount.known })
        assertTrue(original.all { it.amount.missing == 0 && it.percent == null })
        assertEquals(2000L, report.incomeByCurrency.single().amount.known)
        assertEquals(listOf(last), report.flow.expenses.filter.copy(missingIn = usd).entries(profile))
        assertEquals("before", PeriodPreset.ALL.span(span.end, profile.entries).let { range ->
            profile.analytics(range).filter.entries(profile).last().id
        })
    }

    @Test
    fun estimatesAndSettlementsUseStoredValuesAndCalendarAveragesIncludeQuietDays() {
        val report = complete().analytics(span, grain = Grain.DAY)
        assertEquals(775L, report.flow.expenses.known)
        assertTrue(report.flow.expenses.estimated)
        assertEquals(1225L, report.flow.net.known)
        assertEquals(BigDecimal("61.25"), report.flow.savings)
        assertEquals(129L, report.daily)
        assertEquals(388L, report.weekly)
        assertEquals(388L, report.monthly)
        assertEquals(listOf(100L, 250L, 0L, 300L, 0L, 125L), report.timeline.map { it.flow.expenses.known })
        assertEquals(775L, report.breakdown(Breakdown.CATEGORY).single().amount.known)
        assertEquals(mapOf("food" to 225L, "coffee" to 550L),
            report.breakdown(Breakdown.SUBCATEGORY).associate { it.key to it.amount.known })
        assertEquals(250L, report.breakdown(Breakdown.RECURRENCE).single { it.key == "true" }.amount.known)
        assertEquals(475L, report.breakdown(Breakdown.PAYER).single { it.key == "alice" }.amount.known)
        assertEquals(400L, report.breakdown(Breakdown.CREATOR).single { it.key == "owner" }.amount.known)
        assertEquals(BigDecimal("48.39"), report.breakdown(Breakdown.CURRENCY).single { it.unit == eur }.percent)
        val mixed = profile.analytics(span, filter = HistoryFilter(
            accountIds = setOf(wallet.id, bank.id), categoryIds = setOf(food.id, coffee.id),
            creatorIds = setOf("other"), currencies = setOf(eur), payerIds = setOf("alice"),
            recurring = true, conversions = setOf(ConversionState.ESTIMATED), search = "coffee",
            minimum = BigDecimal("2"), maximum = BigDecimal("2.00")
        ))
        assertEquals(listOf(recurring), mixed.filter.entries(profile))
        assertEquals(250L, mixed.flow.expenses.known)
    }

    @Test
    fun everyGroupTimelineAndFlowDrillSelectsTheSameLedgerRows() {
        val filters = listOf(
            HistoryFilter(), HistoryFilter(kind = Kind.EXPENSE), HistoryFilter(kind = Kind.TRANSFER),
            HistoryFilter(kinds = setOf(Kind.TRANSFER)), HistoryFilter(kinds = setOf(Kind.INCOME, Kind.TRANSFER)),
            HistoryFilter(category = coffee), HistoryFilter(directCategoryId = food.id),
            HistoryFilter(accountIds = setOf(bank.id)), HistoryFilter(memberId = "alice"),
            HistoryFilter(conversions = setOf(ConversionState.UNRESOLVED)), HistoryFilter(recurring = true),
            HistoryFilter(originalUnit = eur), HistoryFilter(creatorIds = setOf("owner", "other"))
        )
        for (scope in filters) {
            val report = profile.analytics(span, scope)
            for (flow in report.timeline.map { it.flow } + report.flow) {
                reconcile(profile, flow.expenses, usd)
                reconcile(profile, flow.income, usd)
                reconcile(profile, flow.net, usd, net = true)
            }
            report.incomeByCurrency.forEach { reconcile(profile, it.amount, it.unit) }
            for (group in Breakdown.entries) {
                val ranks = report.breakdown(group)
                val all = ranks.flatMap { it.amount.filter.entries(profile) }
                val expected = report.flow.expenses.filter.entries(profile)
                assertEquals(expected.size, all.size)
                assertEquals(expected.toSet(), all.toSet())
                ranks.forEach { reconcile(profile, it.amount, it.unit) }
            }
            for (purchase in report.largest) assertEquals(
                listOf(purchase), report.filter.copy(entryId = purchase.id).entries(profile)
            )
        }
    }

    @Test
    fun historicalBalancesIncludePreRangeOpeningTransfersAndArchivedWallets() {
        val balances = profile.analytics(span, HistoryFilter(recurring = true), Grain.DAY).balances
        assertEquals(listOf(400L, 150L, -250L, -250L, -250L, -250L), balances.getValue(wallet).map { it.balance.known })
        assertEquals(listOf(730L, 730L, 1030L, 760L, 760L, 660L), balances.getValue(bank).map { it.balance.known })
        for ((account, series) in balances) {
            assertEquals(profile.accountBalance(account.id), series.last().balance.known)
            for (point in series) {
                val rows = point.balance.filter.entries(profile)
                assertEquals(rows.size, point.balance.count)
                assertTrue(rows.all { it.date <= point.span.end })
                val snapshot = profile.copy(entries = rows)
                assertEquals(snapshot.accountBalance(account.id), point.balance.known)
                assertEquals(snapshot.pending(account.id), point.balance.missing)
                assertEquals(snapshot.estimated(account.id), point.balance.estimated)
            }
        }
        val missing = profile.copy(entries = listOf(transfer.copy(quotes = emptyMap())))
        val isolated = missing.analytics(span, HistoryFilter(accountIds = setOf(bank.id)))
        assertEquals(setOf(bank), isolated.balances.keys)
        assertEquals(1, isolated.balances.getValue(bank).last().balance.missing)
        assertEquals(0, isolated.flow.net.count)
    }

    @Test
    fun emptyPeriodsZeroDenominatorsRevocationAndNegativeBases() {
        val empty = profile.analytics(span.previous().shift(-1))
        assertEquals(0L, empty.flow.net.known)
        assertEquals(0L, empty.daily)
        assertNull(empty.flow.savings)
        assertTrue(empty.largest.isEmpty())
        assertFalse(empty.flow.expenses.estimated)
        val expense = profile.analytics(span, HistoryFilter(entryId = direct.id)).flow.net
        assertEquals(-100L, expense.known)
        assertNull(expense.changeFrom(empty.flow.net)?.percent)
        assertEquals(BigDecimal("100.00"), empty.flow.net.changeFrom(expense)?.percent)
        assertEquals(BigInteger.valueOf(100), empty.flow.net.changeFrom(expense)?.delta)
        for (hidden in listOf(profile.copy(rights = emptySet()), profile.copy(deleted = true))) {
            val report = hidden.analytics(span)
            assertTrue(report.balances.isEmpty())
            assertTrue(report.breakdown(Breakdown.CATEGORY).isEmpty())
            assertTrue(report.largest.isEmpty())
            assertEquals(0, report.flow.net.count)
        }
    }

    @Test
    fun sameCodeDifferentPrecisionNeedsAnExplicitQuoteAndDrillsSeparately() {
        val historic = MoneyUnit.valueOf("USD", 3)
        val legacy = direct.copy(id = "old", amount = 12345, unit = historic)
        val data = profile.copy(entries = listOf(direct, legacy))
        val report = data.analytics(span)
        assertEquals(1, report.flow.expenses.missing)
        assertEquals(100L, report.flow.expenses.known)
        val ranks = report.breakdown(Breakdown.CURRENCY)
        assertEquals(2, ranks.size)
        assertEquals(12345L, ranks.single { it.unit == historic }.amount.known)
        for (rank in ranks) reconcile(data, rank.amount, rank.unit)
        val settled = data.copy(entries = listOf(direct, legacy.copy(quotes = mapOf(usd to Quote(1234)))))
        assertEquals(1334L, settled.analytics(span).flow.expenses.known)
        assertEquals(12345L, settled.analytics(span, unit = historic).flow.expenses.known)
        assertEquals(1, settled.analytics(span, unit = historic).flow.expenses.missing)
    }

    @Test
    fun customComparisonHandlesLargeOppositeSignsAndPartialDaysWithoutFloatingPoint() {
        val original = 9_007_199_254_740_993L
        val prior = Measure(-original, 0, false, 1, HistoryFilter())
        val current = prior.copy(known = original + 1)
        val change = requireNotNull(current.changeFrom(prior))
        assertEquals(BigInteger("18014398509481987"), change.delta)
        assertEquals(BigDecimal("200.00"), change.percent)
        val data = profile.copy(entries = listOf(before, direct))
        val recent = data.analytics(DateSpan(span.start, span.start))
        val reference = data.analytics(DateSpan(span.start.minusDays(8), span.start.minusDays(1)))
        val comparison = requireNotNull(recent.flow.expenses.changeFrom(reference.flow.expenses))
        assertEquals(BigInteger.valueOf(-400), comparison.delta)
        assertEquals(BigDecimal("-80.00"), comparison.percent)
        assertEquals(62L, reference.daily) // 62.5 rounds half to even.
        assertEquals(listOf(before), reference.flow.expenses.filter.entries(data))
    }

    @Test
    fun preEpochWeeksAndArchivedTransferLegsUseTheSameCumulativeCutoff() {
        val start = LocalDate.of(1969, 12, 28)
        val range = DateSpan(start, start.plusDays(9))
        val data = profile.copy(entries = listOf(
            before.copy(date = start.minusYears(3)), transfer.copy(date = start.plusDays(1)),
            direct.copy(date = start), last.copy(date = start.plusDays(8)),
            income.copy(date = range.end.plusDays(1))
        ))
        for (grain in Grain.entries) {
            val report = data.analytics(range, grain = grain)
            assertEquals(100L, report.timeline.sumOf { it.flow.expenses.known })
            assertEquals(1, report.timeline.sumOf { it.flow.expenses.missing })
            assertEquals(0L, report.flow.income.known)
            for ((account, points) in report.balances) {
                for (point in points) {
                    val asOf = data.copy(entries = data.entries.filter { it.date <= point.span.end })
                    assertEquals(asOf.accountBalance(account.id), point.balance.known)
                }
            }
        }
    }

    @Test
    fun largeSyntheticHistoryGroupsWithoutDuplicateOrDroppedRows() {
        val size = 50000
        val entries = List(size) { i ->
            direct.copy(id = i.toString(), amount = i + 1L, date = span.start.minusDays(i % 3650L))
        }
        val data = profile.copy(entries = entries)
        val range = PeriodPreset.ALL.span(span.end, entries)
        val report = data.analytics(range, grain = Grain.DAY)
        assertEquals(Grain.MONTH, report.grain)
        val expected = size.toLong() * (size + 1) / 2
        assertEquals(expected, report.flow.expenses.known)
        assertEquals(expected, report.timeline.sumOf { it.flow.expenses.known })
        assertEquals(expected, report.breakdown(Breakdown.CATEGORY).single().amount.known)
        assertEquals(wallet.opening - expected, report.balances.getValue(wallet).last().balance.known)
        assertEquals(5, report.largest.size)
        assertEquals(size.toLong(), report.largest.first().amount)
    }
}
