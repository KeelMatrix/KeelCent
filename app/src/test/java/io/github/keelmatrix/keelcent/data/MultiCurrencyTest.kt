package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class MultiCurrencyTest {
    private val usd = MoneyUnit.USD
    private val kzt = MoneyUnit.KZT
    private val eur = MoneyUnit.EUR
    private val yen = MoneyUnit.JPY
    private val date = LocalDate.of(2027, 1, 31)
    private val period = YearMonth.from(date)
    private val p = Finance.create("Family", usd, "Cash", 12000, kzt)
        .applyChange(Change.Wallet(null, "Bank", 500, yen))
    private val cash = p.accounts.first()
    private val bank = p.accounts.last()
    private val category = p.categories.first()
    private val expense = Entry("", Kind.EXPENSE, 1250, category, cash.id, null,
        p.members.first().id, date, LocalName("Lunch"), unit = eur)
    private val transfer = expense.copy(kind = Kind.TRANSFER, category = Category.TRANSFER, toAccountId = bank.id)

    @Test
    fun ratesUseCurrencySpecificPrecisionAndRoundOnce() {
        val clf = MoneyUnit.valueOf("CLF")
        assertEquals(4, clf.scale)
        assertEquals(Quote(10001, "1.0001"), Quote.fromRate(1, yen, clf, "1,0001"))
        assertEquals(Quote(2, "0.025"), Quote.fromRate(1, yen, usd, "0.025"))
        assertEquals(Quote(4, "0.035"), Quote.fromRate(1, yen, usd, "0.035"))
        assertEquals(Quote(1250, "0.10"), Quote.fromRate(1250, eur, MoneyUnit.KWD, "0.10"))
        assertNull(Quote.fromRate(100, usd, usd, "1"))
        for (raw in listOf("not a rate", "0", "-1", "1e100", "0.0001", "1.2.3", "1000000000000")) {
            assertNull(Quote.fromRate(100, eur, yen, raw))
        }
    }

    @Test
    fun unresolvedExpenseStillCountsInOriginalCurrency() {
        val current = Finance.save(p, expense)
        assertEquals(mapOf(kzt to 12000L, yen to 500L), current.balances)
        assertEquals(1, current.pending(kzt))
        assertEquals(0, current.pending(yen))
        val incomplete = current.monthSummary(period)
        assertEquals(0L, incomplete.spent)
        assertEquals(1, incomplete.missingExpenses)
        assertEquals(0, incomplete.missingIncome)
        assertEquals(mapOf(category to 1), incomplete.missingCategories)
        assertEquals(mapOf(eur to 1250L), incomplete.spendingByUnit)
        val reported = current.applyChange(Change.Currency(eur)).monthSummary(period)
        assertEquals(0, reported.missingExpenses)
        assertEquals(1250L, reported.spent)
        assertEquals(current.entries, HistoryFilter(missingIn = kzt).entries(current))
    }

    @Test
    fun accountAndReportingQuotesHaveSeparateEffects() {
        val paid = Finance.save(p, expense.copy(quotes = mapOf(usd to Quote(1372))))
        assertEquals(1372L, paid.monthSummary(period).spent)
        assertEquals(1, paid.pending(cash.id))
        val rate = requireNotNull(Quote.fromRate(1250, eur, kzt, "8.800"))
        val fixed = Finance.save(paid, paid.entries.single().copy(quotes = mapOf(kzt to rate, usd to Quote(1372))))
        assertEquals(1000L, fixed.accountBalance(cash.id))
        assertEquals(0, fixed.pending(kzt))
        assertEquals(mapOf(category to 11000L), fixed.monthSummary(period, kzt).categories)
        assertEquals(1372L, fixed.monthSummary(period).spent)
        assertEquals(1250L, fixed.entries.single().amount)
        assertEquals(eur, fixed.entries.single().unit)
    }

    @Test
    fun thirdCurrencyTransferBalancesIndependentSourceAndDestinationLegs() {
        val pending = Finance.save(p, transfer.copy(quotes = mapOf(yen to Quote(2025))))
        assertEquals(1, pending.pending(cash.id))
        assertEquals(0, pending.pending(bank.id))
        assertEquals(2525L, pending.accountBalance(bank.id))
        val known = Finance.save(pending, pending.entries.single().copy(quotes = mapOf(kzt to Quote(6500), yen to Quote(2025))))
        assertEquals(mapOf(kzt to 5500L, yen to 2525L), known.balances)
        assertEquals(0, known.pending(cash.id))
        for (unit in listOf(usd, eur, kzt, yen)) {
            val summary = known.monthSummary(period, unit)
            assertEquals(0L, summary.income)
            assertEquals(0L, summary.spent)
            assertEquals(0, summary.missingExpenses)
            assertTrue(summary.incomeByUnit.isEmpty() && summary.spendingByUnit.isEmpty())
        }
        val deleted = Finance.trash(known, known.entries.single(), true)
        assertEquals(p.balances, deleted.balances)
        assertEquals(known.balances, Finance.trash(deleted, deleted.trash.single(), false).balances)
    }

    @Test
    fun reportingPreferenceNeverChangesBudgetDenomination() {
        val limited = p.applyChange(Change.Budget(category, 2000, eur))
        val changed = limited.applyChange(Change.Currency(yen))
        assertEquals(eur, changed.budgetUnit(category))
        assertEquals(limited.budgets, changed.budgets)
        assertEquals(limited.accounts, changed.accounts)
        val noLimit = changed.applyChange(Change.Budget(category, 0, eur))
        assertTrue(noLimit.budgets.isEmpty() && noLimit.budgetUnits.isEmpty())
        assertEquals(yen, noLimit.budgetUnit(category))
    }

    @Test
    fun rejectInconsistentRatesAndImplicitWalletRedenomination() {
        for (quotes in listOf(mapOf(kzt to Quote(0)), mapOf(kzt to Quote(-1)),
            mapOf(usd to Quote(1, "2")), mapOf(eur to Quote(1250)), mapOf(usd to Quote(usd.maximum + 1)))) {
            assertThrows(IllegalArgumentException::class.java) { Finance.save(p, expense.copy(quotes = quotes)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            p.applyChange(Change.Wallet(cash.id, "Cash", cash.opening, eur))
        }
    }
}
