package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFilterTest {
    private val today = LocalDate.of(2027, 1, 1)
    private val january = YearMonth.from(today)
    private val dining = Category("dining", Kind.EXPENSE, LocalName("Dining", "Рестораны"),
        Symbol.DINING, Symbol.DINING)
    private val cafe = Category("cafe", Kind.EXPENSE, LocalName("Cafe", "Кафе"),
        Symbol.DINING, Symbol.GROCERIES, parentId = dining.id)
    private val lunch = Entry(
        id = "1", kind = Kind.EXPENSE, amount = 1250, unit = MoneyUnit.USD, category = dining,
        accountId = "1", toAccountId = null, memberId = "1", date = today,
        note = LocalName("Lunch at the park", "Обед в парке")
    )
    private val transfer = lunch.copy(
        id = "2", kind = Kind.TRANSFER, category = Category.TRANSFER,
        toAccountId = "2", amount = 9300, note = LocalName("")
    )
    private val secondLunch = lunch.copy(id = "3", memberId = "2", amount = 1870)
    private val previous = lunch.copy(id = "4", date = today.minusDays(1))
    private val profile = Profile(
        id = "1", name = LocalName("Test"), unit = MoneyUnit.USD,
        accounts = listOf(
            Account("1", LocalName("Card", "Карта"), 20000, unit = MoneyUnit.USD),
            Account("2", LocalName("Savings", "Сбережения"), 0, unit = MoneyUnit.USD)
        ),
        categories = listOf(dining, cafe),
        members = listOf(Member("1", LocalName("Max", "Макс")), Member("2", LocalName("Peter", "Пётр"))),
        budgets = emptyMap(),
        entries = listOf(secondLunch, transfer, lunch, previous)
    )

    @Test
    fun defaultFilterAndBlankSearchKeepHistoryOrder() {
        assertEquals(profile.entries, HistoryFilter().entries(profile, "  "))
        assertEquals(listOf(previous), HistoryFilter(month = january.minusMonths(1)).entries(profile))
        assertTrue(HistoryFilter(month = january.minusYears(1)).entries(profile).isEmpty())
    }

    @Test
    fun drilledCategoryAndMemberMatchMonthlyReportTotals() {
        val expenses = HistoryFilter(month = january, kind = Kind.EXPENSE)
        assertEquals(3120L, expenses.entries(profile).total(Kind.EXPENSE, MoneyUnit.USD))
        val drill = expenses.copy(category = dining)
        assertEquals(listOf(secondLunch, lunch), drill.entries(profile))
        assertEquals(listOf(lunch), drill.copy(memberId = "1").entries(profile))
        assertTrue(drill.copy(memberId = "1").entries(profile, "Peter").isEmpty())
        assertTrue(expenses.copy(category = Category.TRANSFER).entries(profile).isEmpty())
    }

    @Test
    fun multipleSearchTermsMatchNotesMemberAndAmountsInEitherLanguage() {
        val filter = HistoryFilter(month = january)
        assertEquals(listOf(lunch), filter.entries(profile, "  MAX   park 12.50  "))
        assertEquals(listOf(secondLunch), filter.entries(profile, "петр ОБЕД 18,70"))
        assertTrue(filter.entries(profile, "Max 18.70").isEmpty())
    }

    @Test
    fun searchIncludesSourceAndDestinationAccountsAndLocalizedLabels() {
        val filter = HistoryFilter(month = january)
        assertEquals(listOf(transfer), filter.entries(profile, "CARD savings"))
        assertEquals(listOf(transfer), filter.entries(profile, "карта СБЕРЕЖЕНИЯ"))
        val results = filter.entries(
            profile, "кафе расход",
            categoryLabels = mapOf(dining to "Кафе и рестораны"),
            kindLabels = mapOf(Kind.EXPENSE to "Расход")
        )
        assertEquals(listOf(secondLunch, lunch), results)
    }

    @Test
    fun budgetAndReportRollupsIncludeArchivedChildrenOnceAndExcludeTrash() {
        val archived = cafe.copy(archived = true)
        val child = secondLunch.copy(category = archived)
        val data = profile.copy(
            entries = listOf(child, transfer, lunch, previous),
            categories = listOf(dining, archived),
            budgets = mapOf(dining to 5000L), budgetUnits = mapOf(dining to MoneyUnit.USD),
            trash = listOf(lunch.copy(id = "5"))
        )
        val summary = data.monthSummary(january)
        assertEquals(3120L, summary.spent)
        assertEquals(0L, summary.income)
        assertEquals(mapOf(dining to 3120L), summary.categories)
        assertEquals(mapOf("1" to 1250L, "2" to 1870L), summary.members)
        assertEquals(1880L, data.budgets.values.checkedSum() - summary.spent)
        val drill = HistoryFilter(january, Kind.EXPENSE, dining)
        assertEquals(listOf(child, lunch), drill.entries(data))
        assertEquals(listOf(child), drill.copy(category = cafe).entries(data))
        assertEquals(listOf(child), drill.entries(data, "Рестораны Кафе"))
    }

    @Test
    fun renamingACategoryDoesNotInvalidateOpenFilters() {
        val changed = dining.copy(name = LocalName("Restaurants"))
        val entry = lunch.copy(category = changed)
        val data = profile.copy(entries = listOf(entry), categories = listOf(changed))
        assertEquals(listOf(entry), HistoryFilter(category = dining).entries(data))
    }

    @Test
    fun amountSearchUsesCurrencyPrecision() {
        val filter = HistoryFilter(january)
        val dinar = lunch.copy(unit = MoneyUnit.KWD)
        val yen = lunch.copy(id = "y", unit = MoneyUnit.JPY)
        val mixed = profile.copy(entries = listOf(lunch, dinar, yen))
        assertEquals(listOf(dinar), filter.entries(mixed, "1,250"))
        assertEquals(listOf(yen), filter.entries(mixed, "JPY 1250"))
        assertEquals(listOf(lunch), filter.entries(mixed, "12.50"))
        assertEquals(listOf(lunch), filter.copy(unit = MoneyUnit.USD).entries(mixed))
        assertEquals(listOf(dinar, yen), filter.copy(missingIn = MoneyUnit.USD).entries(mixed))
        assertEquals(listOf(yen), filter.copy(originalUnit = MoneyUnit.JPY).entries(mixed))
    }

    @Test
    fun noTransactionsProduceZeroSpendAndNoGroups() {
        val empty = profile.copy(entries = emptyList())
        val summary = empty.monthSummary(january)
        assertEquals(0L, summary.income)
        assertEquals(0L, summary.spent)
        assertTrue(summary.members.isEmpty())
        assertTrue(summary.categories.isEmpty())
    }

    @Test(expected = ArithmeticException::class)
    fun limitOverflowIsNeverSilentlyWrapped() {
        listOf(Long.MAX_VALUE, 1L).checkedSum()
    }
}
