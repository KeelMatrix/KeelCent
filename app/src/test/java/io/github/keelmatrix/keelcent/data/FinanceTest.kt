package io.github.keelmatrix.keelcent.data

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class FinanceTest {
    private val empty = Finance.create("Family", MoneyUnit.USD, "Cash", 0)
    private val cash = empty.accounts.single()
    private val bank = Account(newId(), LocalName("Bank"), -500, unit = MoneyUnit.USD)
    private val payer = Member(newId(), LocalName("Aida"))
    private val profile = Finance.validate(empty.copy(
        accounts = listOf(cash.copy(opening = 4_000), bank),
        members = empty.members + payer
    ))
    private val groceries = profile.categories.first { it.icon == Symbol.GROCERIES }
    private val salary = profile.categories.first { it.icon == Symbol.SALARY }
    private val expense = Entry(
        id = "", kind = Kind.EXPENSE, amount = 125, category = groceries,
        accountId = cash.id, toAccountId = null, memberId = payer.id,
        date = LocalDate.of(2024, 2, 29), note = LocalName("Bread"),
        time = LocalTime.of(8, 30), zone = "Asia/Almaty", unit = MoneyUnit.USD
    )
    private val transfer = expense.copy(
        kind = Kind.TRANSFER, amount = 1_000, category = Category.TRANSFER, toAccountId = bank.id
    )

    @Test
    fun creatingProfilesStartsWithoutTransactionsOrSharedIdentifiers() {
        val another = Finance.create("Family", MoneyUnit.KZT, "Cash", 0)
        assertTrue(empty.entries.isEmpty() && empty.trash.isEmpty() && empty.budgets.isEmpty())
        assertEquals(0L, empty.balances.getValue(MoneyUnit.USD))
        assertTrue(empty.members.single().owner)
        assertNotEquals(empty.id, another.id)
        assertNotEquals(cash.id, another.accounts.single().id)
        assertNotEquals(empty.members.single().id, another.members.single().id)
        assertTrue(empty.categories.none { c -> another.categories.any { it.id == c.id } })
        assertThrows(IllegalArgumentException::class.java) { Finance.create("  ", MoneyUnit.USD, "Cash", 0) }
        assertThrows(IllegalArgumentException::class.java) { Finance.create("Home", MoneyUnit.USD, "", 0) }
    }

    @Test
    fun currencyScaleRoundTripsExactlyIncludingOverdrafts() {
        assertEquals(123L, MoneyUnit.JPY.parse("123"))
        assertEquals(12345L, MoneyUnit.KZT.parse("123,45"))
        assertEquals(-1L, MoneyUnit.KWD.parse("-0.001", signed = true))
        assertEquals("0.001", MoneyUnit.KWD.decimal(1L))
        for (unit in MoneyUnit.entries) {
            for (minor in listOf(0L, 1L, 100L, unit.maximum, -unit.maximum)) {
                assertEquals(unit.name, minor, unit.parse(unit.decimal(minor), signed = true))
            }
            assertNull(unit.parse(unit.decimal(unit.maximum + 1)))
            assertNull(unit.parse("1." + "0".repeat(unit.scale) + "1"))
            for (text in listOf("", "1 000", "+2", "-1", "1e4", "1.5,3", "1.", "NaN")) {
                assertNull(text, unit.parse(text))
            }
        }
    }

    @Test
    fun changingCurrencyLeavesOpeningsBudgetsAndTrashUnchanged() {
        val paid = Finance.save(profile, expense).applyChange(Change.Budget(groceries, 2100, MoneyUnit.USD))
        val trashed = Finance.trash(paid, paid.entries.single(), true)
        val current = trashed.applyChange(Change.Currency(MoneyUnit.JPY))
        assertEquals(MoneyUnit.JPY, current.unit)
        assertEquals(MoneyUnit.USD, current.budgetUnit(groceries))
        assertEquals(trashed.accounts, current.accounts)
        assertEquals(trashed.trash, current.trash)
        assertEquals(trashed.balances, current.balances)
    }

    @Test
    fun editedTransferAffectsBothAccountsAndRestoresOnce() {
        val paid = Finance.save(profile, transfer)
        val row = paid.entries.single()
        assertEquals(3_000L, paid.accountBalance(cash.id))
        assertEquals(500L, paid.accountBalance(bank.id))
        val edited = Finance.save(paid, row.copy(amount = 5_000))
        assertEquals(-1_000L, edited.accountBalance(cash.id))
        assertEquals(4_500L, edited.accountBalance(bank.id))
        val deleted = Finance.trash(edited, edited.entries.single(), true)
        assertEquals(4_000L, deleted.accountBalance(cash.id))
        assertEquals(-500L, deleted.accountBalance(bank.id))
        val restored = Finance.trash(deleted, deleted.trash.single(), false)
        assertEquals(-1_000L, restored.accountBalance(cash.id))
        assertEquals(4_500L, restored.accountBalance(bank.id))
        assertEquals(row.id, restored.entries.single().id)
        assertEquals(4L, restored.entries.single().revision)
        assertThrows(IllegalArgumentException::class.java) { Finance.trash(restored, deleted.trash.single(), false) }
        for (p in listOf(paid, edited, deleted, restored)) {
            assertEquals(3_500L, p.balances.getValue(MoneyUnit.USD))
            assertEquals(p.balances.getValue(MoneyUnit.USD), p.accounts.sumOf { p.accountBalance(it.id) })
            assertEquals(0L, p.entries.total(Kind.INCOME, MoneyUnit.USD))
            assertEquals(0L, p.entries.total(Kind.EXPENSE, MoneyUnit.USD))
        }
    }

    @Test
    fun editsKeepIdentityAndRejectStaleRevisionsWhileCopiesAreIndependent() {
        val paid = Finance.save(profile, expense)
        val row = paid.entries.single()
        val corrected = Finance.save(paid, row.copy(
            kind = Kind.INCOME, category = salary, amount = 200, accountId = bank.id,
            memberId = empty.members.single().id, note = LocalName("Pay")
        ))
        assertEquals(3_375L, paid.balances.getValue(MoneyUnit.USD))
        assertEquals(3_700L, corrected.balances.getValue(MoneyUnit.USD))
        assertEquals(4_000L, corrected.accountBalance(cash.id))
        assertEquals(-300L, corrected.accountBalance(bank.id))
        assertEquals(row.id, corrected.entries.single().id)
        assertThrows(IllegalArgumentException::class.java) { Finance.save(corrected, row) }
        assertThrows(IllegalArgumentException::class.java) { Finance.trash(corrected, row, true) }
        val draft = corrected.entries.single().copy(id = "", revision = 0, time = LocalTime.of(19, 20))
        val duplicated = Finance.save(corrected, draft)
        assertEquals(3_900L, duplicated.balances.getValue(MoneyUnit.USD))
        assertEquals(draft.time, duplicated.entries.first().time)
        assertNotEquals(row.id, duplicated.entries.first().id)
        assertEquals(corrected.entries.single(), duplicated.entries.last())
    }

    @Test
    fun invalidAmountsKindsAndForeignReferencesAreRejected() {
        val other = Finance.create("Other", profile.unit, "Bank", 0)
        val alien = other.accounts.single().id
        val invalid = listOf(
            expense.copy(amount = 0), expense.copy(amount = -1), expense.copy(amount = Long.MAX_VALUE),
            expense.copy(note = LocalName("x".repeat(501))), expense.copy(category = salary),
            expense.copy(toAccountId = bank.id), expense.copy(id = newId()),
            expense.copy(accountId = alien), expense.copy(memberId = other.members.single().id),
            expense.copy(category = other.categories.first()),
            transfer.copy(toAccountId = null), transfer.copy(toAccountId = cash.id),
            transfer.copy(toAccountId = alien), transfer.copy(category = groceries)
        )
        for (row in invalid) assertThrows(IllegalArgumentException::class.java) { Finance.save(profile, row) }
        assertEquals(3_500L, profile.balances.getValue(MoneyUnit.USD))
        assertTrue(profile.entries.isEmpty())
    }

    @Test
    fun archivedAccountAndPayerCanBeRestoredOnHistoryButNotReused() {
        val paid = Finance.save(profile, transfer)
        val deleted = Finance.trash(paid, paid.entries.single(), true)
        val archived = Finance.validate(deleted.copy(
            accounts = listOf(profile.accounts.first(), bank.copy(archived = true)),
            members = empty.members + payer.copy(archived = true)
        ))
        val restored = Finance.trash(archived, archived.trash.single(), false)
        assertEquals(500L, restored.accountBalance(bank.id))
        assertEquals(3_500L, restored.balances.getValue(MoneyUnit.USD))
        assertFalse(restored.canArchive(restored.activeAccounts.single()))
        assertThrows(IllegalArgumentException::class.java) { Finance.save(restored, expense) }
        val activePayer = transfer.copy(memberId = empty.members.single().id)
        assertThrows(IllegalArgumentException::class.java) { Finance.save(restored, activePayer) }
    }

    @Test
    fun categoryRenameAndArchivePreserveReferencesAndHideChildren() {
        val added = Finance.category(profile, groceries.copy(
            id = "", name = LocalName("Bakery"), parentId = groceries.id
        ))
        val child = added.categories.last()
        val paid = Finance.save(added, expense.copy(category = child))
        val changed = Finance.category(paid, child.copy(name = LocalName("Bread"), tint = Symbol.HOME))
        assertEquals(child.id, changed.entries.single().category.id)
        assertEquals("Bread", changed.entries.single().category.name.en)
        val archived = Finance.category(changed, groceries.copy(archived = true))
        assertFalse(archived.activeCategories.any { it.id == child.id || it.id == groceries.id })
        assertEquals(3_375L, archived.balances.getValue(MoneyUnit.USD))
        val duplicate = archived.entries.single().copy(id = "", revision = 0)
        assertThrows(IllegalArgumentException::class.java) { Finance.save(archived, duplicate) }
        val restored = Finance.category(archived, groceries)
        assertEquals(3_250L, Finance.save(restored, duplicate).balances.getValue(MoneyUnit.USD))
    }

    @Test
    fun budgetsOnlyAcceptPositiveLimitsOnTopLevelActiveExpenseCategories() {
        val added = Finance.category(profile, groceries.copy(
            id = "", name = LocalName("Bakery"), parentId = groceries.id
        ))
        val child = added.categories.last()
        val budgeted = Finance.validate(added.copy(budgets = mapOf(groceries to 100L), budgetUnits = mapOf(groceries to MoneyUnit.USD)))
        val renamed = Finance.category(budgeted, groceries.copy(name = LocalName("Food")))
        val category = renamed.budgets.keys.single()
        assertEquals("Food", category.name.en)
        assertTrue(category in renamed.favorites)
        assertThrows(IllegalArgumentException::class.java) { Finance.category(budgeted, groceries.copy(archived = true)) }
        for ((c, limit) in listOf(child to 1L, salary to 1L, groceries to 0L, groceries to -1L)) {
            assertThrows(IllegalArgumentException::class.java) { Finance.validate(added.copy(budgets = mapOf(c to limit), budgetUnits = mapOf(c to MoneyUnit.USD))) }
        }
        val thirdLevel = child.copy(id = "", parentId = child.id)
        assertThrows(IllegalArgumentException::class.java) { Finance.category(added, thirdLevel) }
        val mixed = salary.copy(id = "", parentId = groceries.id)
        assertThrows(IllegalArgumentException::class.java) { Finance.category(added, mixed) }
    }

    @Test(expected = ArithmeticException::class)
    fun overflowingTotalsFailInsteadOfWrapping() {
        listOf(expense.copy(amount = Long.MAX_VALUE), expense).total(Kind.EXPENSE, MoneyUnit.USD)
    }
}
