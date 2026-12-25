package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleRepositoryTest {
    private val today = LocalDate.of(2026, 12, 25)
    private val repository = SampleRepository(today)
    private val household = repository.profiles.first()
    private val expense = Entry(
        id = household.nextEntryId,
        kind = Kind.EXPENSE,
        amount = 1250,
        category = Category.DINING,
        accountId = 1,
        toAccountId = null,
        memberId = 1,
        date = today,
        note = LocalName("Lunch", "Обед")
    )

    @Test
    fun sharedStoragePreservesBothSampleCurrenciesAndExactSmallPayments() {
        val session = SampleRepository(today, storeInTiyn = true)
        for (profile in session.profiles) {
            assertEquals(MoneyUnit.KZT, profile.unit)
            assertEquals(repository.profiles.first { it.id == profile.id },
                profile.displayedIn(session.initialUnits.getValue(profile.id)))
        }
        val stored = session.profiles.first()
        session.update(stored.withEntry(expense.copy(amount = 1)))
        val displayed = session.profiles.first().displayedIn(MoneyUnit.USD)
        assertEquals(household.balance, displayed.balance)
        assertEquals(stored.balance - 1, session.profiles.first().balance)
        assertEquals(1L, session.profiles.first().entries.first().amount)
        assertEquals(displayed.balance, displayed.accounts.sumOf { displayed.accountBalance(it.id) })
    }

    @Test
    fun samplesCoverTodayAndThreePreviousMonthsAcrossCalendarBoundaries() {
        val dates = listOf(
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2025, 2, 28),
            LocalDate.of(2026, 3, 31)
        )
        for (day in dates) {
            val profiles = SampleRepository(day).profiles
            assertEquals(listOf(MoneyUnit.USD, MoneyUnit.KZT, MoneyUnit.USD), profiles.map { it.unit })
            assertEquals(listOf(3, 2, 1), profiles.map { it.members.size })
            for (profile in profiles) {
                assertEquals(day, profile.entries.first().date)
                assertTrue(profile.entries.zipWithNext().all { (a, b) ->
                    a.date > b.date || (a.date == b.date && a.id > b.id)
                })
                assertEquals(4, profile.entries.map { YearMonth.from(it.date) }.distinct().size)
                assertEquals(profile.balance, profile.accounts.sumOf { profile.accountBalance(it.id) })
                assertTrue(profile.entries.all { it.note.en.isNotBlank() && it.note.ru.isNotBlank() })
                val month = profile.entries.filter { YearMonth.from(it.date) == YearMonth.from(day) }
                assertTrue(month.total(Kind.INCOME) > 0)
                assertTrue(month.total(Kind.EXPENSE) in 1L until profile.budgets.values.sum())
            }
        }
    }

    @Test
    fun householdSummaryAgreesWithTheFeedAndCategoryBudgets() {
        val month = household.entries.filter { YearMonth.from(it.date) == YearMonth.from(today) }
        assertEquals(588000L, month.total(Kind.INCOME))
        assertEquals(278647L, month.total(Kind.EXPENSE))
        assertEquals(35000L, month.total(Kind.TRANSFER))
        assertEquals(136853L, household.budgets.values.sum() - month.total(Kind.EXPENSE))
        assertEquals(month.total(Kind.EXPENSE), household.budgets.keys.sumOf { category ->
            month.filter { it.category == category }.sumOf { it.amount }
        })
    }

    @Test
    fun transferMovesMoneyBetweenAccountsAndLeavesNetFlowsUnchanged() {
        val transfer = expense.copy(kind = Kind.TRANSFER, category = Category.TRANSFER, toAccountId = 2)
        val next = household.withEntry(transfer)
        assertEquals(household.accountBalance(1) - transfer.amount, next.accountBalance(1))
        assertEquals(household.accountBalance(2) + transfer.amount, next.accountBalance(2))
        assertEquals(household.accountBalance(3), next.accountBalance(3))
        assertEquals(household.balance, next.balance)
        for (kind in listOf(Kind.EXPENSE, Kind.INCOME)) {
            assertEquals(household.entries.total(kind), next.entries.total(kind))
        }
    }

    @Test
    fun expenseAndBackdatedIncomeUpdateBalancesAndPreserveHistoryOrder() {
        val afterExpense = household.withEntry(expense)
        assertEquals(expense, afterExpense.entries.first())
        assertEquals(household.balance - 1250, afterExpense.balance)
        val income = expense.copy(
            id = afterExpense.nextEntryId,
            kind = Kind.INCOME,
            category = Category.OTHER_INCOME,
            date = today.minusDays(1),
            amount = 9876
        )
        val next = afterExpense.withEntry(income)
        assertEquals(expense, next.entries.first())
        assertEquals(income, next.entries.first { it.date == income.date })
        assertEquals(household.balance - 1250 + 9876, next.balance)
        assertEquals(household.accountBalance(1) - 1250 + 9876, next.accountBalance(1))
    }

    @Test
    fun repositoryChangesAreIsolatedByProfileAndSession() {
        val original = repository.profiles
        val renamed = household.withEntry(expense).copy(name = LocalName("Friends", "Друзья"))
        repository.update(renamed)
        assertEquals(renamed, repository.profiles.first())
        assertEquals(original.drop(1), repository.profiles.drop(1))
        assertFalse(original.first().entries.contains(expense))
        assertEquals(original, SampleRepository(today).profiles)

        val extra = household.copy(id = 4, entries = emptyList())
        repository.update(extra)
        assertEquals(extra, repository.profiles.last())
        assertEquals(1L, extra.nextEntryId)
        assertEquals(extra.accounts.sumOf { it.opening }, extra.balance)
    }

    @Test
    fun invalidTransactionsNeverReachTheLedger() {
        val transfer = expense.copy(kind = Kind.TRANSFER, category = Category.TRANSFER)
        val invalid = listOf(
            expense.copy(id = household.entries.first().id),
            expense.copy(amount = 0),
            expense.copy(amount = -1),
            expense.copy(category = Category.SALARY),
            expense.copy(accountId = 999),
            expense.copy(memberId = 999),
            expense.copy(toAccountId = 2),
            transfer,
            transfer.copy(toAccountId = 1),
            transfer.copy(toAccountId = 999)
        )
        for (entry in invalid) {
            assertThrows(IllegalArgumentException::class.java) { household.withEntry(entry) }
        }
    }

    @Test
    fun invalidProfileEditsLeaveTheStoredSnapshotUntouched() {
        val invalid = listOf(
            household.copy(name = LocalName(" ")),
            household.copy(accounts = household.accounts + household.accounts.first()),
            household.copy(accounts = household.accounts.drop(1)),
            household.copy(members = household.members.drop(1)),
            household.copy(members = emptyList()),
            household.copy(budgets = mapOf(Category.SALARY to 100L)),
            household.copy(budgets = mapOf(Category.HOME to -1L)),
            household.displayedIn(MoneyUnit.KZT)
        )
        for (profile in invalid) {
            assertThrows(IllegalArgumentException::class.java) { repository.update(profile) }
            assertEquals(household, repository.profiles.first())
        }
    }

    @Test
    fun conversionUsesMinorUnitsAndRoundsHalfCentsAwayFromZero() {
        fun toUsd(tiyn: Long) = convert(tiyn, MoneyUnit.KZT, MoneyUnit.USD)
        assertEquals(50000L, convert(100, MoneyUnit.USD, MoneyUnit.KZT))
        assertEquals(1234L, convert(1234, MoneyUnit.KZT, MoneyUnit.KZT))
        assertEquals(0L, toUsd(249))
        assertEquals(1L, toUsd(250))
        assertEquals(-1L, toUsd(-749))
        assertEquals(-2L, toUsd(-750))
        assertThrows(ArithmeticException::class.java) {
            convert(Long.MAX_VALUE, MoneyUnit.USD, MoneyUnit.KZT)
        }
    }

    @Test
    fun convertedViewsSumRoundedLinesAndNeverMutateNativeAmounts() {
        val original = repository.profiles[1].copy(
            entries = listOf(expense.copy(amount = 750), expense.copy(id = 1, amount = 750))
        )
        repository.update(original)
        val display = original.displayedIn(MoneyUnit.USD)
        assertEquals(4L, display.entries.total(Kind.EXPENSE))
        assertEquals(display.accounts.sumOf { it.opening } - 4, display.balance)
        assertEquals(display.balance, display.accounts.sumOf { display.accountBalance(it.id) })
        assertEquals(1500L, repository.profiles[1].entries.total(Kind.EXPENSE))
    }
}
