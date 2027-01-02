package io.github.keelmatrix.keelcent.rates

import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.KZT
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.USD
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class AutomaticRatesTest {
    private val today = LocalDate.of(2026, 3, 22)
    private val day = today.minusDays(1)
    private val profile = Finance.create("QA", KZT, "Cash", 100L).applyChange(
        Change.Wallet(null, "Dollar", -100, USD))
    private val wallet = profile.accounts.last()
    private val income = Entry("in", Kind.INCOME, 10000, profile.categories.first { it.kind == Kind.INCOME },
        wallet.id, null, profile.members.first().id, day, LocalName(""), revision = 1, unit = USD)
    private fun table(date: LocalDate, rate: Int) = RateSnapshot(date, 1, mapOf(
        date.minusDays(1) to mapOf("USD" to 1.toBigDecimal(), "KZT" to rate.toBigDecimal())
    ))

    @Test fun reportsUseHistoricalRatesAndWalletValuationUsesToday() {
        val saved = income.priced(income.missingTargets(profile), table(day, 500))
        val p = Finance.save(profile, saved.copy(id = "", revision = 0))
        val report = p.analytics(DateSpan(day, today))
        assertEquals(5000000L, report.flow.net.known)
        assertTrue(report.flow.net.estimated)
        assertEquals(10000L, report.originalFlows.getValue(USD).income.known)
        assertEquals(9900L, p.balances[USD])
        assertEquals(5049100L, p.currentBalance(KZT, table(today, 510)))
        assertEquals(-50900L, profile.currentBalance(KZT, table(today, 510)))
        assertNull(p.currentBalance(KZT, null))
        assertSame(saved, saved.priced(setOf(KZT), table(day, 520)))
        assertSame(income, income.priced(setOf(KZT), table(today, 510)))
    }

    @Test fun displayUsesDatedCrossesWithoutRewritingHistory() = kotlinx.coroutines.runBlocking {
        val old = income.copy(id = "old", date = day.minusDays(1))
        val actual = income.copy(id = "actual", quotes = mapOf(KZT to Quote(19)))
        val p = profile.copy(entries = listOf(income, old, actual))
        val span = DateSpan(old.date, today)
        var calls = 0
        val view = p.forReport(KZT, listOf(span)) { date ->
            calls++
            RateSnapshot(date, 1, mapOf(
                day to mapOf("USD" to 1.toBigDecimal(), "KZT" to 515.toBigDecimal()),
                old.date to mapOf("USD" to 1.toBigDecimal(), "KZT" to 505.toBigDecimal())
            ))
        }
        assertEquals(1, calls)
        assertEquals(10200019L, view.analytics(span).flow.net.known)
        assertEquals(19L, p.analytics(span).flow.net.known)
        assertEquals(p.balances, view.balances)
        assertSame(actual, view.entries.last())
    }

    @Test fun missingSubsetExcludesKnownIncomeAndTransfersAndDrillsToExactRows() {
        val known = income.copy(id = "known", quotes = mapOf(KZT to Quote(100)))
        val move = income.copy(id = "move", kind = Kind.TRANSFER, category = Category.TRANSFER,
            toAccountId = profile.accounts.first().id)
        assertTrue(move.missingTargets(profile).isEmpty())
        assertSame(move, move.priced(setOf(KZT), table(day, 500)))
        val p = profile.copy(entries = listOf(income, known, move))
        val report = p.analytics(DateSpan(day, today))
        assertEquals(100L, report.flow.income.known)
        assertEquals(1, report.flow.net.missing)
        assertEquals(20000L, report.originalFlows.getValue(USD).net.known)
        val missing = report.unpricedFlows.getValue(USD).income
        assertEquals(10000L, missing.known)
        assertEquals(listOf(income), missing.filter.entries(p))
        assertSame(known, known.priced(setOf(KZT), table(day, 500)))
    }
}
