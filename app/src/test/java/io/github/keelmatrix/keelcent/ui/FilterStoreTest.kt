package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.cloud.Right
import io.github.keelmatrix.keelcent.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilterStoreTest {
    @get:Rule val files = TemporaryFolder()
    private val category = Category("c", Kind.EXPENSE, LocalName("Original category"), Symbol.FUN, Symbol.FUN)
    private val profile = Profile("ledger", LocalName("Test"), MoneyUnit.USD, emptyList(), emptyList(),
        emptyMap(), emptyList(), listOf(category), viewerKey = "user:one")
    private val start = LocalDate.of(2024, 2, 1)
    private val complete = HistoryFilter(
        kind = Kind.EXPENSE, category = category, memberId = "payer", unit = MoneyUnit.USD,
        originalUnit = MoneyUnit.KWD, missingIn = MoneyUnit.JPY, from = start, through = start.plusDays(28),
        accountIds = setOf("cash", "card"), categoryIds = setOf("c"), payerIds = setOf("payer", "guest"),
        creatorIds = setOf("author"), kinds = setOf(Kind.EXPENSE, Kind.INCOME),
        currencies = setOf(MoneyUnit.KWD, MoneyUnit.valueOf("USD", 3)), minimum = "1.001".toBigDecimal(),
        maximum = "900.00".toBigDecimal(), recurring = false, conversions = setOf(ConversionState.UNRESOLVED),
        search = "Еда — 123", directCategoryId = "c", accountId = "cash", creatorId = "author", entryId = "row"
    )
    private fun store(p: Profile = profile) = FilterStore(files.root, p)

    @Test fun reopenRestoresAllFiltersAndTracksRenamedCategoryById() {
        val item = SavedFilter("Рабочие дни", complete)
        store().add(item)
        assertEquals(item, store().read().single())
        val renamed = category.copy(name = LocalName("New name"), archived = true)
        val newProfile = profile.copy(categories = listOf(renamed))
        val reopened = store(newProfile).read().single()
        assertEquals(complete.copy(category = renamed), reopened.filter)
        assertEquals(reopened.filter, reopened.applyTo(HistoryFilter(month = YearMonth.of(2025, 2))))
        assertFalse(files.root.listFiles()!!.single().readText().contains(category.name.en))
        assertTrue(store(newProfile).remove(reopened).isEmpty())
        assertTrue(store().read().isEmpty())
    }

    @Test fun setsWithoutDatesKeepTheActivePeriodAndUnknownScopesCannotSeeThem() {
        val item = SavedFilter("Card", HistoryFilter(accountIds = setOf("card")))
        store().add(item)
        val month = YearMonth.of(2024, 3)
        val active = HistoryFilter(month, kind = Kind.TRANSFER)
        assertEquals(item.filter.copy(month = month), store().read().single().applyTo(active))
        assertTrue(store(profile.copy(viewerKey = "user:two")).read().isEmpty())
        assertTrue(store(profile.copy(viewerKey = "device")).read().isEmpty())
        assertTrue(store(profile.copy(id = "unrelated")).read().isEmpty())
        val blocked = store(profile.copy(rights = setOf(Right.CREATE)))
        assertTrue(blocked.read().isEmpty())
        assertThrows(IllegalStateException::class.java) { blocked.remove(item) }
        assertThrows(IllegalArgumentException::class.java) { store().add(SavedFilter("CARD", complete)) }
        assertEquals(item, store().read().single())
    }

    @Test fun repeatedUpdatesReplaceTheOnDiskSetAndKeepEarlierCombinations() {
        val first = SavedFilter("One", HistoryFilter(creatorId = "unknown"))
        val second = SavedFilter("Two", HistoryFilter(recurring = true))
        store().add(first)
        store().add(second)
        assertEquals(listOf(first, second), store().read())
        store().remove(first)
        assertEquals(listOf(second), store().read())
        assertEquals(1, files.root.listFiles()!!.size)
    }

    @Test fun boundsUseDecimalNotationWithoutCurrencyRoundingOrExponents() {
        assertEquals("0.0001".toBigDecimal(), "0,0001".filterBound())
        assertEquals("999999999999.99".toBigDecimal(), "999999999999.99".filterBound())
        for (bad in listOf("1e50", "-1", "", ".", "3.00123", "1.2.3")) assertNull(bad.filterBound())
    }
}
