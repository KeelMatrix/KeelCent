package io.github.keelmatrix.keelcent.data

import io.github.keelmatrix.keelcent.cloud.Right
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CombinedFilterTest {
    private val date = LocalDate.of(2024, 2, 29)
    private val parent = Category("food", Kind.EXPENSE, LocalName("Food", "Еда"), Symbol.DINING, Symbol.DINING)
    private val child = parent.copy(id = "cafe", name = LocalName("Cafe", "Кафе"), parentId = "food", archived = true)
    private val lunch = Entry("a", Kind.EXPENSE, 1250, child, "card", null, "guest", date, LocalName("Lunch"),
        unit = MoneyUnit.USD, scheduleId = "subscription", scheduledDate = date, zone = "Pacific/Kiritimati")
    private val dinner = lunch.copy(id = "b", category = parent, accountId = "cash", memberId = "owner",
        unit = MoneyUnit.KWD, scheduleId = null, scheduledDate = null, date = date.minusDays(1),
        quotes = mapOf(MoneyUnit.USD to Quote(405, "3.24", Quote.FRANKFURTER, date.minusDays(2))))
    private val pending = dinner.copy(id = "c", quotes = emptyMap(), unit = MoneyUnit.JPY)
    private val transfer = dinner.copy(id = "d", kind = Kind.TRANSFER, category = Category.TRANSFER,
        toAccountId = "card", quotes = mapOf(MoneyUnit.USD to Quote(401)))
    private val profile = Profile(
        "p", LocalName("Fixture"), MoneyUnit.USD,
        accounts = listOf(Account("card", LocalName("Card"), 0, true, MoneyUnit.USD),
            Account("cash", LocalName("Cash"), 0, false, MoneyUnit.KWD)),
        members = listOf(Member("guest", LocalName("Guest"), archived = true), Member("owner", LocalName("Owner"))),
        budgets = emptyMap(), entries = listOf(lunch, dinner, pending, transfer),
        categories = listOf(parent, child), trash = listOf(transfer.copy(id = "trash")),
        creators = mapOf("a" to "first", "b" to "second", "c" to "first", "d" to "second"),
        creatorLabels = mapOf("first" to "Alice", "second" to "Bob")
    )

    @Test fun unionWithinEachGroupIntersectsOtherGroupsAndDrill() {
        val filter = HistoryFilter(
            from = date.minusDays(1), through = date, accountIds = setOf("cash", "card"),
            categoryIds = setOf(parent.id, child.id), payerIds = setOf("guest", "owner"),
            creatorIds = setOf("first", "second"), kinds = setOf(Kind.EXPENSE, Kind.INCOME),
            currencies = setOf(MoneyUnit.KWD, MoneyUnit.USD), search = "Расход еда"
        )
        assertEquals(listOf(lunch, dinner), filter.entries(profile))
        assertEquals(listOf(lunch), filter.copy(search = "alice еда кафе guest").entries(profile))
        assertEquals(listOf(dinner), filter.copy(directCategoryId = parent.id).entries(profile))
        assertEquals(listOf(lunch), filter.copy(recurring = true).entries(profile))
        assertEquals(listOf(dinner), filter.copy(creatorId = "second", recurring = false).entries(profile))
        assertTrue(filter.copy(creatorIds = setOf("first"), memberId = "owner").entries(profile).isEmpty())
        assertTrue(filter.copy(through = date.minusDays(2)).entries(profile).isEmpty())
    }

    @Test fun originalMajorAmountsRespectPrecisionAndInclusiveBounds() {
        val exact = HistoryFilter(minimum = "1.250".toBigDecimal(), maximum = "1.25".toBigDecimal())
        assertEquals(listOf(dinner, transfer), exact.entries(profile))
        assertEquals(listOf(lunch), exact.copy(minimum = "1.251".toBigDecimal(),
            maximum = "12.5000".toBigDecimal()).entries(profile))
        assertEquals(listOf(pending), HistoryFilter(minimum = "1250".toBigDecimal()).entries(profile))
    }

    @Test fun conversionFilterTracksActiveReportingCurrencyWithoutChangingAmounts() {
        fun filter(state: ConversionState) = HistoryFilter(conversions = setOf(state))
        assertEquals(listOf(lunch, transfer), filter(ConversionState.CONFIRMED).entries(profile))
        assertEquals(listOf(dinner), filter(ConversionState.ESTIMATED).entries(profile))
        assertEquals(listOf(pending), filter(ConversionState.UNRESOLVED).entries(profile))
        assertEquals(listOf(lunch, pending), filter(ConversionState.UNRESOLVED)
            .entries(profile.copy(unit = MoneyUnit.KWD)))
    }

    @Test fun transferMatchesEitherSideOnceAndScopedDrillCannotBroadenIt() {
        val filter = HistoryFilter(accountIds = setOf("card"))
        assertEquals(listOf(lunch, transfer), filter.entries(profile))
        assertEquals(listOf(transfer), filter.copy(accountId = "cash", entryId = "d").entries(profile))
        assertEquals(listOf(transfer), filter.copy(accountIds = setOf("cash", "card"),
            kinds = setOf(Kind.TRANSFER)).entries(profile))
    }

    @Test fun datesAreIndependentAndRevocationHidesEvenCachedEntries() {
        val dates = HistoryFilter(month = YearMonth.from(date), from = date, through = date)
        assertEquals(listOf(lunch), dates.entries(profile))
        assertFalse(dates.isFiltered())
        assertTrue(dates.copy(entryId = "a").isFiltered())
        assertEquals(profile.entries, dates.withoutDates().entries(profile))
        assertTrue(HistoryFilter().entries(profile.copy(deleted = true)).isEmpty())
        assertTrue(dates.entries(profile.copy(rights = setOf(Right.CREATE))).isEmpty())
        assertTrue(HistoryFilter(entryId = "trash").entries(profile).isEmpty())
    }
}
