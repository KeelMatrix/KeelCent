package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.data.*
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BudgetSectionTest {
    @Test fun newCustomBudgetAlwaysStartsWithASelectableEnd() {
        val last = java.time.LocalDate.of(9999, 12, 31)
        assertEquals(last, defaultBudgetEnd(last))
        assertEquals(last, defaultBudgetEnd(last.minusDays(2)))
        assertEquals(last.minusDays(1), defaultBudgetEnd(last.minusDays(7)))
    }

    private val month = YearMonth.of(2026, 11)
    private val empty = Finance.create("Travel", MoneyUnit.USD, "Cash", 0L)
    private val food = empty.categories.first { it.icon == Symbol.GROCERIES }
    private val travel = empty.categories.first { it.icon == Symbol.TRAVEL }
    private val unbudgeted = empty.categories.first { it.icon == Symbol.HEALTH }
    private val profile = empty
        .applyChange(Change.Budget(food, 5_000, MoneyUnit.JPY))
        .applyChange(Change.Budget(travel, 12_500, MoneyUnit.USD))

    private fun Profile.purchase(category: Category, amount: Long, vararg prices: Pair<MoneyUnit, Long>) =
        applyChange(Change.Save(Entry(
            id = "", kind = Kind.EXPENSE, amount = amount, category = category,
            accountId = accounts.single().id, toAccountId = null, memberId = members.single().id,
            date = month.atDay(1), note = LocalName(""), unit = MoneyUnit.EUR,
            quotes = prices.associate { (target, price) -> target to Quote(price) }
        )))

    @Test
    fun parentLimitUsesOnlyItsOwnCurrencyAndCountsChildOnce() {
        val withChild = profile.applyChange(Change.Group(
            food.copy(id = "", parentId = food.id, name = LocalName("Bakery"))))
        val child = withChild.categories.single { it.parentId == food.id }
        val ledger = withChild
            .purchase(child, 375, MoneyUnit.JPY to 630L, MoneyUnit.USD to 410L)
            .purchase(travel, 150, MoneyUnit.JPY to 260L, MoneyUnit.USD to 175L)
            .purchase(unbudgeted, 50, MoneyUnit.USD to 58L)
        val groups = ledger.budgetSections(month).associateBy { it.unit }
        val yen = groups.getValue(MoneyUnit.JPY)
        assertEquals(5_000L, yen.limit)
        assertEquals(630L, yen.total)
        assertFalse(child in yen.categories)
        assertEquals(0, yen.pending)
        val dollars = groups.getValue(MoneyUnit.USD)
        assertEquals(12_500L, dollars.limit)
        assertEquals(233L, dollars.total)
        assertEquals(58L, dollars.withoutLimit)
        assertEquals(0, dollars.pending)
        val rows = HistoryFilter(month, Kind.EXPENSE, food, unit = yen.unit).entries(ledger)
        assertEquals(1, rows.size)
        assertEquals(yen.total, rows.total(Kind.EXPENSE, yen.unit))
    }

    @Test
    fun missingQuoteNeverCountsAsOriginalMinorUnitsOrDisappearsFromDrillDown() {
        val ledger = profile.purchase(food, 50, MoneyUnit.USD to 62L)
            .purchase(food, 75, MoneyUnit.JPY to 115L)
            .applyChange(Change.Currency(MoneyUnit.KZT))
        val groups = ledger.budgetSections(month).associateBy { it.unit }
        val yen = groups.getValue(MoneyUnit.JPY)
        assertEquals(115L, yen.total)
        assertEquals(1, yen.pending)
        assertEquals(1, yen.missing[food])
        assertEquals(0, groups.getValue(MoneyUnit.USD).pending)
        assertEquals(0, groups.getValue(MoneyUnit.KZT).pending)
        val missing = HistoryFilter(month, Kind.EXPENSE, food, missingIn = yen.unit).entries(ledger)
        assertEquals(50L, missing.single().amount)
        assertEquals(MoneyUnit.EUR, missing.single().unit)
    }

    @Test
    fun removalAndRestorationOnlyAffectTheAppropriateBudgetGroup() {
        val ledger = profile.purchase(food, 600, MoneyUnit.JPY to 980L)
        val removed = ledger.applyChange(Change.Trash(ledger.entries.single(), true))
        assertEquals(0L, removed.budgetSections(month).single { it.unit == MoneyUnit.JPY }.total)
        val restored = removed.applyChange(Change.Trash(removed.trash.single(), false))
        assertEquals(ledger.budgetSections(month), restored.budgetSections(month))
        val withoutLimit = restored.applyChange(Change.Budget(food, 0L, MoneyUnit.JPY))
        val section = withoutLimit.budgetSections(month).single()
        assertEquals(MoneyUnit.USD, section.unit)
        assertEquals(0L, section.total)
        assertEquals(1, section.pending)
    }
}
