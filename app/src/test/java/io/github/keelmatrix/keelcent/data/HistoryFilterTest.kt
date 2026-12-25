package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFilterTest {
    private val today = LocalDate.of(2027, 1, 1)
    private val january = YearMonth.from(today)
    private val lunch = Entry(
        id = 1, kind = Kind.EXPENSE, amount = 1250, category = Category.DINING,
        accountId = 1, toAccountId = null, memberId = 1, date = today,
        note = LocalName("Lunch at the park", "Обед в парке")
    )
    private val transfer = lunch.copy(
        id = 2, kind = Kind.TRANSFER, category = Category.TRANSFER,
        toAccountId = 2, amount = 9300, note = LocalName("")
    )
    private val secondLunch = lunch.copy(id = 3, memberId = 2, amount = 1870)
    private val previous = lunch.copy(id = 4, date = today.minusDays(1))
    private val profile = Profile(
        id = 1, name = LocalName("Test"), unit = MoneyUnit.USD,
        accounts = listOf(
            Account(1, LocalName("Card", "Карта"), 20000),
            Account(2, LocalName("Savings", "Сбережения"), 0)
        ),
        members = listOf(Member(1, LocalName("Max", "Макс")), Member(2, LocalName("Peter", "Пётр"))),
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
        assertEquals(3120L, expenses.entries(profile).total(Kind.EXPENSE))
        val dining = expenses.copy(category = Category.DINING)
        assertEquals(listOf(secondLunch, lunch), dining.entries(profile))
        assertEquals(listOf(lunch), dining.copy(memberId = 1).entries(profile))
        assertTrue(dining.copy(memberId = 1).entries(profile, "Peter").isEmpty())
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
            categoryLabels = mapOf(Category.DINING to "Кафе и рестораны"),
            kindLabels = mapOf(Kind.EXPENSE to "Расход")
        )
        assertEquals(listOf(secondLunch, lunch), results)
    }
}
