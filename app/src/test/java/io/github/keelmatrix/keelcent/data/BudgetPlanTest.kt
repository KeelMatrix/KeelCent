package io.github.keelmatrix.keelcent.data

import java.math.BigDecimal
import java.math.BigInteger
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BudgetPlanTest {
    private val usd = MoneyUnit.USD
    private val eur = MoneyUnit.EUR
    private val jan = LocalDate.of(2024, 1, 1)
    private val feb = jan.plusMonths(1)
    private val mar = feb.plusMonths(1)
    private val base = Finance.create("Household", usd, "Cash", 0L)
    private val food = base.categories.first { it.icon == Symbol.GROCERIES }
    private val bread = food.copy(id = "bread", name = LocalName("Bread"), parentId = food.id)
    private val ledger = base.copy(categories = base.categories + bread,
        accounts = base.accounts + Account("other", LocalName("Savings"), 0L, unit = usd))

    private fun plan(
        id: String = "general", category: Category? = null, amount: Long = 1_000,
        unit: MoneyUnit = usd, period: BudgetPeriod = BudgetPeriod.MONTHLY, start: LocalDate = jan,
        end: LocalDate = period.lastDay(start), repeat: Boolean = true, carry: Boolean = false
    ) = BudgetPlan(id, id, category?.id, amount, unit, period, start, end, repeat, carry)

    private fun Profile.spend(date: LocalDate, amount: Long, category: Category = food,
                              unit: MoneyUnit = usd, quotes: Map<MoneyUnit, Quote> = emptyMap()): Profile =
        Finance.save(this, Entry("", Kind.EXPENSE, amount, category, accounts.first().id, null,
            members.first().id, date, LocalName(""), zone = "UTC", unit = unit, quotes = quotes))

    @Test fun calendarBoundsRespectLeapYearAndMonday() {
        val day = LocalDate.of(2024, 2, 29)
        val rows = ledger.savePlan(plan()).savePlan(plan("week", period = BudgetPeriod.WEEKLY))
            .savePlan(plan("year", period = BudgetPeriod.YEARLY)).budgetResults(day).associateBy { it.plan.period }
        val monthly = rows.getValue(BudgetPeriod.MONTHLY)
        assertEquals(feb, monthly.from)
        assertEquals(day, monthly.through)
        val weekly = rows.getValue(BudgetPeriod.WEEKLY)
        assertEquals(day.minusDays(3), weekly.from)
        assertEquals(day.plusDays(3), weekly.through)
        assertEquals(LocalDate.of(2024, 12, 31), rows.getValue(BudgetPeriod.YEARLY).through)
    }

    @Test fun budgetReportPaginatesOverlappingVersionsWithoutSummingLimits() {
        val monthly = plan(carry = true)
        val reduced = monthly.replace(feb, 600, usd, true, true)
        val closed = reduced.replace(mar, 0, usd, false, false)
        val p = ledger.savePlan(monthly).savePlan(reduced).savePlan(closed)
            .savePlan(plan("food-plan", food)).savePlan(plan("bread-plan", bread))
            .spend(jan, 120).spend(feb, 300, bread)
        val span = DateSpan(jan.plusDays(1), mar.plusDays(10))
        val windows = p.budgetWindows(span)
        assertEquals(3, windows.size)
        val all = windows.single { it.categoryId == null }
        assertEquals(feb.plusDays(28), all.last)
        assertNull(all.after(all.last))
        val latest = p.budgetResults(all.last, mar, all.seriesId).single()
        assertEquals(880L.toBigInteger(), latest.carry)
        val prior = p.budgetResults(checkNotNull(all.before(latest.from)), mar, all.seriesId).single()
        assertEquals(1000L, prior.plan.amount)
        assertEquals(feb, all.after(prior.through))
        assertNull(all.before(prior.from))
        assertEquals(300L, p.analytics(span).flow.expenses.known)
        val selected = p.analytics(span, HistoryFilter(categoryIds = setOf(food.id)))
        val share = checkNotNull(latest.contribution(p, selected))
        assertEquals(300L, share.known)
        assertEquals(share.known, share.filter.entries(p).single().amount)
        assertEquals(0L, prior.contribution(p, selected)?.known)
        assertNull(prior.contribution(p, p.analytics(DateSpan(feb, mar))))
        for (window in windows) {
            val row = p.budgetResults(feb, mar, window.seriesId).single()
            assertEquals(300L, row.spent)
            assertEquals(row.spent, row.breakdown().entries(p).flow(usd).expenses.known)
        }
        assertTrue(p.budgetWindows(DateSpan(mar, mar)).none { it.categoryId == null })
        val revoked = p.copy(rights = emptySet())
        assertTrue(revoked.budgetWindows(span).isEmpty())
        assertTrue(revoked.budgetResults(feb).isEmpty())
    }

    @Test fun customPeriodIsInclusiveAndDoesNotBleedIntoAdjacentWindows() {
        val start = feb.plusDays(27)
        val custom = plan(period = BudgetPeriod.CUSTOM, start = start, end = mar, repeat = false)
        val single = ledger.savePlan(custom).spend(start.minusDays(1), 100).spend(start, 200)
            .spend(mar, 300).spend(mar.plusDays(1), 400)
        assertTrue(single.budgetResults(start.minusDays(1)).isEmpty())
        assertTrue(single.budgetResults(mar.plusDays(1)).isEmpty())
        val row = single.budgetResults(mar).single()
        assertEquals(500L, row.spent)
        assertEquals(2, row.breakdown().entries(single).size)
        val repeated = single.copy(plans = listOf(custom.copy(repeating = true)))
        val next = repeated.budgetResults(mar.plusDays(1)).single()
        assertEquals(400L, next.spent)
        assertEquals(mar.plusDays(3), next.through)
    }

    @Test fun overlappingScopesCompareIndependentlyAndExcludeTransfersIncomeAndTrash() {
        val travel = base.categories.first { it.icon == Symbol.TRAVEL }
        var current = ledger.savePlan(plan()).savePlan(plan("food-plan", food)).savePlan(plan("bread-plan", bread))
            .spend(jan, 200).spend(jan, 50, bread).spend(jan, 40, travel)
        val payment = current.entries.first { it.category == bread }
        current = Finance.save(current, payment.copy(id = "", revision = 0, kind = Kind.TRANSFER,
            category = Category.TRANSFER, toAccountId = "other"))
        current = Finance.save(current, payment.copy(id = "", revision = 0, kind = Kind.INCOME,
            category = base.categories.first { it.kind == Kind.INCOME }))
        val rows = current.budgetResults(jan).associateBy { it.plan.id }
        assertEquals(290L, rows.getValue("general").spent)
        assertEquals(250L, rows.getValue("food-plan").spent)
        assertEquals(50L, rows.getValue("bread-plan").spent)
        for (row in rows.values) assertEquals(row.spent, row.breakdown().entries(current).total(Kind.EXPENSE, usd))
        val deleted = Finance.trash(current, payment, true)
        assertEquals(240L, deleted.budgetResults(jan).first().spent)
        val restored = Finance.trash(deleted, deleted.trash.single(), false)
        assertEquals(rows, restored.budgetResults(jan).associateBy { it.plan.id })
    }

    @Test fun legacyLimitHistorySurvivesReplacementCurrencyAndStop() {
        val original = ledger.copy(budgets = mapOf(food to 500L), budgetUnits = mapOf(food to usd))
        val legacy = original.budgetResults(jan).single().plan
        val edit = legacy.replace(feb, 1_000, eur, true, false)
        val second = edit.replace(feb, 1_200, eur, true, false)
        val stop = second.replace(mar, 0, eur, false, false)
        val changed = original.savePlan(edit).savePlan(second).savePlan(stop)
        assertEquals(500L, changed.budgetResults(jan).single().plan.amount)
        assertEquals(1_200L, changed.budgetResults(feb).single().plan.amount)
        assertEquals(setOf(usd), changed.budgetTargets(bread, jan))
        assertEquals(setOf(eur), changed.budgetTargets(bread, feb))
        assertTrue(changed.budgetResults(mar).isEmpty())
        assertEquals(listOf(0L, 1_200L, 1_000L, 500L), changed.budgetHistory().map { it.amount })
        assertFalse(changed.blocksBudgetArchive(food, mar))
        assertEquals(edit.id, legacy.replace(feb, 100L, usd, true, true).id)
    }

    @Test fun unusedFundsAccumulateWithoutCarryingDebtOrChangingPriorLimits() {
        val first = plan(carry = true)
        val updated = first.replace(mar, 1_500, usd, true, true)
        val changed = ledger.savePlan(first).savePlan(updated).spend(jan, 350).spend(feb, 2_000).spend(mar, 50)
        assertEquals(650L.toBigInteger(), changed.budgetResults(feb).single().carry)
        assertEquals((-350L).toBigInteger(), changed.budgetResults(feb).single().remaining)
        assertEquals(BigInteger.ZERO, changed.budgetResults(mar).single().carry)
        assertEquals(1_450L.toBigInteger(), changed.budgetResults(mar.plusMonths(1)).single().carry)
        val currency = updated.replace(mar.plusMonths(1), 800, eur, true, true)
        assertEquals(BigInteger.ZERO, changed.savePlan(currency).budgetResults(currency.start).single().carry)
    }

    @Test fun estimatedAndMissingQuotesRemainDistinctAcrossPeriods() {
        val quoted = Quote(150L, "1.5", Quote.FRANKFURTER, jan)
        val current = ledger.savePlan(plan(carry = true)).spend(jan, 100, unit = eur, quotes = mapOf(usd to quoted))
            .spend(jan, 35, unit = eur)
        val row = current.budgetResults(jan).single()
        assertEquals(150L, row.spent)
        assertEquals(1, row.estimates)
        assertEquals(1, row.missing)
        assertNull(row.percentage)
        assertNull(row.remaining)
        assertNull(row.dailyAverage)
        assertEquals(35L, row.breakdown(unresolved = true).entries(current).single().amount)
        val next = current.budgetResults(feb).single()
        assertEquals(1, next.priorMissing)
        assertNull(next.carry)
        assertNull(next.available)
        assertNull(next.allowance)
        assertEquals(35L, next.breakdown(unresolved = true, previous = true).entries(current).single().amount)
    }

    @Test fun dailyMetricsUseElapsedAndRemainingDaysAndRoundConservatively() {
        val current = ledger.savePlan(plan()).spend(jan, 101)
        val row = current.budgetResults(jan.plusDays(1)).single()
        assertEquals(BigDecimal("10.1"), row.percentage)
        assertEquals(50L, row.dailyAverage)
        assertEquals(30L, row.daysRemaining)
        assertEquals(29L.toBigInteger(), row.allowance)
        assertNull(current.budgetResults(jan, today = feb).single().allowance)
        assertNull(current.budgetResults(feb, today = jan).single().dailyAverage)
    }

    @Test fun longEmptyRunsUseExactArithmeticBeyondLongRange() {
        val unit = MoneyUnit.valueOf("CLF")
        val singleDay = plan(amount = unit.maximum, unit = unit, period = BudgetPeriod.CUSTOM, carry = true)
        val row = ledger.savePlan(singleDay).budgetResults(jan.plusDays(2_000)).single()
        assertEquals(unit.maximum.toBigInteger() * 2_001L.toBigInteger(), row.available)
    }

    @Test fun historicalAndFutureScopesProtectParentsOnlyWhileNeeded() {
        val scheduled = ledger.savePlan(plan(category = bread, start = feb, repeat = false))
        assertTrue(scheduled.blocksBudgetArchive(food, jan))
        assertTrue(scheduled.blocksBudgetArchive(bread, feb))
        assertFalse(scheduled.blocksBudgetArchive(food, mar))
    }

    @Test fun rejectInvalidIntervalsScopesAndRevisionForks() {
        for (invalid in listOf(plan(amount = 0), plan(amount = -1), plan(repeat = false, carry = true),
            plan(start = jan.plusDays(1)), plan(end = jan.minusDays(1)),
            plan(category = base.categories.first { it.kind == Kind.INCOME }), plan().copy(revision = 0))) {
            assertThrows(IllegalArgumentException::class.java) { ledger.savePlan(invalid) }
        }
        val first = plan()
        val revised = first.replace(feb, 600, usd, true, false)
        val current = ledger.savePlan(first).savePlan(revised)
        assertThrows(IllegalArgumentException::class.java) { current.savePlan(revised.copy(amount = 200L)) }
        assertThrows(IllegalArgumentException::class.java) { first.replace(feb.plusDays(2), 500, usd, true, true) }
        assertThrows(IllegalArgumentException::class.java) { ledger.savePlan(revised) }
    }
}
