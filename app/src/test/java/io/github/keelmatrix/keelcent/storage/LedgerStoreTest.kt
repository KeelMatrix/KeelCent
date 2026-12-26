package io.github.keelmatrix.keelcent.storage

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Real file-backed SQLite, separate from the application's database in every test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerStoreTest {
    // Robolectric already gives each test a private data directory.
    private val file = "test.db"
    private lateinit var db: KeelDatabase
    private lateinit var store: LedgerRepository

    @Before
    fun open() {
        db = KeelDatabase.open(RuntimeEnvironment.getApplication(), file)
        store = LedgerStore(db)
    }

    @After
    fun close() {
        db.close()
        RuntimeEnvironment.getApplication().deleteDatabase(file)
    }

    private fun reopen() {
        db.close()
        open()
    }

    private suspend fun read(id: String) = store.profiles.first().single { it.id == id }

    private suspend fun Profile.applyAndRead(change: Change): Profile {
        store.change(this, change)
        return read(id)
    }

    private fun Profile.expense() = Entry(
        id = "", kind = Kind.EXPENSE, unit = accounts.first().unit, amount = 1_025, category = categories.first { it.kind == Kind.EXPENSE },
        accountId = accounts.first().id, toAccountId = null, memberId = members.first { it.owner }.id,
        date = LocalDate.of(2026, 3, 31), note = LocalName("Зелёный базар"),
        time = LocalTime.of(23, 45, 12, 456), zone = "Asia/Almaty"
    )

    @Test
    fun editsDeletionAndRestoreSurviveReopenWithOriginalCurrencyAndTime() = runBlocking(Dispatchers.IO) {
        assertTrue(store.profiles.first().isEmpty())
        val id = store.create("Household", MoneyUnit.KWD, "Cash", 10_500)
        var p = read(id).applyAndRead(Change.Payer(null, "Dana"))
        val draft = p.expense().copy(memberId = p.members.single { !it.owner }.id)
        p = p.applyAndRead(Change.Save(draft))
        val original = p.entries.single()
        assertEquals(draft.copy(id = original.id, revision = 1), original)
        assertEquals(9_475L, p.balances.values.single())
        val actor = db.ledger().actor()
        val row = db.ledger().entries(id).single()
        assertEquals("KWD", row.currency)
        assertNotNull(actor)
        assertEquals(actor, row.audit.createdBy)
        assertEquals(draft.memberId, row.payerId)
        assertNotEquals(actor, row.payerId)
        assertEquals(actor, p.creatorId(original))
        assertEquals("unknown", p.creatorId(original.copy(id = "no-receipt")))

        val edited = original.copy(amount = 2_001, note = LocalName("Receipt"))
        p = p.applyAndRead(Change.Save(edited))
        assertEquals(edited.copy(revision = 2), p.entries.single())
        assertEquals(8_499L, p.balances.values.single())
        p = p.applyAndRead(Change.Trash(p.entries.single(), deleted = true))
        reopen()
        assertEquals(actor, db.ledger().actor())
        assertEquals(p, read(id))
        assertTrue(p.entries.isEmpty())
        assertEquals(10_500L, p.balances.values.single())
        assertNotNull(db.ledger().entries(id).single().audit.deletedAt)
        p = p.applyAndRead(Change.Currency(MoneyUnit.JPY))
        assertEquals(MoneyUnit.KWD, p.trash.single().unit)
        assertEquals(MoneyUnit.KWD, p.accounts.single().unit)

        p = p.applyAndRead(Change.Trash(p.trash.single(), deleted = false))
        reopen()
        assertEquals(p, read(id))
        assertEquals(edited.copy(revision = 4), p.entries.single())
        assertEquals(actor, p.creatorId(p.entries.single()))
        assertTrue(p.trash.isEmpty())
        assertEquals(8_499L, p.balances.values.single())
        val restored = db.ledger().entries(id).single()
        assertEquals(row.audit.createdAt, restored.audit.createdAt)
        assertNull(restored.audit.deletedAt)
    }

    @Test
    fun transferAndArchivedReferencesRemainBalancedAfterRestore() = runBlocking(Dispatchers.IO) {
        val id = store.create("Travel", MoneyUnit.JPY, "Card", 8000)
        var p = read(id).applyAndRead(Change.Wallet(null, "Cash", -250, MoneyUnit.JPY))
        val source = p.accounts.first().id
        val target = p.accounts.last().id
        p = p.applyAndRead(Change.Save(p.expense().copy(
            kind = Kind.TRANSFER, category = Category.TRANSFER, amount = 500, toAccountId = target
        )))
        assertNull(db.ledger().entries(id).single().categoryId)
        p = p.applyAndRead(Change.Trash(p.entries.single(), deleted = true))
        assertEquals(8000L, p.accountBalance(source))
        assertEquals(-250L, p.accountBalance(target))
        p = p.applyAndRead(Change.ArchiveWallet(source, archived = true))
        p = p.applyAndRead(Change.Trash(p.trash.single(), deleted = false))
        reopen()
        assertEquals(p, read(id))
        assertEquals(target, p.activeAccounts.single().id)
        assertEquals(7500L, p.accountBalance(source))
        assertEquals(250L, p.accountBalance(target))
        assertEquals(7750L, p.balances.values.single())
        assertEquals(0L, p.entries.total(Kind.INCOME, MoneyUnit.JPY))
        assertEquals(0L, p.entries.total(Kind.EXPENSE, MoneyUnit.JPY))
        val duplicate = p.entries.single().copy(id = "", revision = 0)
        assertTrue(runCatching { store.change(p, Change.Save(duplicate)) }.isFailure)
        assertEquals(p, read(id))
    }

    @Test
    fun categoryBudgetFavoritesAndRecoverableProfilePersist() = runBlocking(Dispatchers.IO) {
        val id = store.create("Home", MoneyUnit.USD, "Bank", 0)
        var p = read(id)
        val root = p.favorites.first { it.kind == Kind.EXPENSE }
        val child = root.copy(id = "", name = LocalName("Bakery"), parentId = root.id)
        p = p.applyAndRead(Change.Group(child))
        val saved = p.categories.single { it.parentId == root.id }
        p = p.applyAndRead(Change.Save(p.expense().copy(category = saved)))
        p = p.applyAndRead(Change.Budget(root, 20_000, MoneyUnit.USD))
        p = p.applyAndRead(Change.Favorite(root))
        p = p.applyAndRead(Change.Group(saved.copy(archived = true)))
        p = p.applyAndRead(Change.Delete(true))
        reopen()
        assertEquals(p, read(id))
        assertTrue(p.deleted)
        assertTrue(runCatching { store.change(p, Change.Rename("Hidden")) }.isFailure)
        p = p.applyAndRead(Change.Delete(false))
        assertEquals(20_000L, p.budgets[root])
        assertFalse(root in p.favorites)
        assertTrue(p.entries.single().category.archived)
        assertEquals(root, p.root(p.entries.single().category))
        p = p.applyAndRead(Change.Budget(root, 0, MoneyUnit.USD))
        assertNotNull(db.ledger().budgets(id).single().audit.deletedAt)
        p = p.applyAndRead(Change.Budget(root, 12_000, MoneyUnit.USD))
        p = p.applyAndRead(Change.Favorite(root))
        reopen()
        assertEquals(p, read(id))
        assertEquals(12_000L, p.budgets[root])
        assertTrue(root in p.favorites)
        assertNull(db.ledger().budgets(id).single().audit.deletedAt)
    }

    @Test
    fun crossProfileReferencesFailAtBothRepositoryAndDatabaseBoundaries() = runBlocking(Dispatchers.IO) {
        val first = store.create("A", MoneyUnit.USD, "Bank", 500)
        val other = read(store.create("B", MoneyUnit.USD, "Bank", 100))
        val initial = read(first)
        val a = initial.applyAndRead(Change.Save(initial.expense()))
        val foreignAccount = other.accounts.single().id
        val foreignMember = other.members.single().id
        val foreignCategory = other.expense().category
        for (invalid in listOf(
            a.expense().copy(accountId = foreignAccount),
            a.expense().copy(memberId = foreignMember),
            a.expense().copy(category = foreignCategory),
            a.expense().copy(amount = 0)
        )) {
            assertTrue(runCatching { store.change(a, Change.Save(invalid)) }.isFailure)
        }

        // Bypass domain validation. Even the earlier profile write must roll back on each FK failure.
        val dao = db.ledger()
        val profileRow = dao.profiles().single { it.id == first }
        val row = dao.entries(first).single()
        for (invalid in listOf(
            row.copy(accountId = foreignAccount),
            row.copy(toAccountId = foreignAccount, kind = Kind.TRANSFER.name, categoryId = null),
            row.copy(payerId = foreignMember),
            row.copy(categoryId = foreignCategory.id)
        )) {
            val failure = runCatching {
                db.withTransaction {
                    dao.putProfile(profileRow.copy(name = "Do not persist"))
                    dao.putEntry(invalid.copy(id = UUID.randomUUID().toString()))
                }
            }.exceptionOrNull()
            assertTrue("Expected foreign key error, got $failure", generateSequence(failure) { it.cause }
                .any { it.message.orEmpty().contains("foreign key", ignoreCase = true) })
            assertEquals(profileRow, dao.profiles().single { it.id == first })
        }
        reopen()
        assertEquals(a, read(first))
        assertEquals(other, read(other.id))
    }

    @Test
    fun currencyAndOpeningCorrections() = runBlocking(Dispatchers.IO) {
        var p = read(store.create("Holiday", MoneyUnit.USD, "Cash", 0, MoneyUnit.JPY))
        p = p.applyAndRead(Change.Currency(MoneyUnit.JPY))
        val id = p.accounts.single().id
        p = p.applyAndRead(Change.Wallet(id, "Wallet", -200, MoneyUnit.JPY))
        p = p.applyAndRead(Change.Currency(MoneyUnit.KZT))
        assertEquals(MoneyUnit.JPY, p.accounts.single().unit)
        p = p.applyAndRead(Change.Save(p.expense().copy(amount = 30)))
        p = p.applyAndRead(Change.Wallet(id, "Wallet", 120, MoneyUnit.JPY))
        reopen()
        assertEquals(p, read(p.id))
        assertEquals(90L, p.balances.values.single())
        assertEquals(30L, p.entries.total(Kind.EXPENSE, MoneyUnit.JPY))
        assertEquals("JPY", db.ledger().accounts(p.id).single().currency)
        assertEquals("JPY", db.ledger().entries(p.id).single().currency)
    }

    @Test
    fun reopenMultipleCurrencies() = runBlocking(Dispatchers.IO) {
        val usd = MoneyUnit.USD
        val yen = MoneyUnit.JPY
        val kwd = MoneyUnit.KWD
        val eur = MoneyUnit.EUR
        var p = read(store.create("Trip", usd, "Cash", 500, yen))
        p = p.applyAndRead(Change.Wallet(null, "Savings", 1250, kwd))
        p = p.applyAndRead(Change.Budget(p.categories.first(), 2060, eur))
        val spent = p.expense().copy(unit = eur, amount = 101, quotes = mapOf(usd to Quote(129)))
        p = p.applyAndRead(Change.Save(spent))
        val transfer = spent.copy(
            kind = Kind.TRANSFER, category = Category.TRANSFER, toAccountId = p.accounts.last().id,
            quotes = mapOf(yen to Quote(150), kwd to Quote(404, "0.400"))
        )
        p = p.applyAndRead(Change.Save(transfer))
        p = p.applyAndRead(Change.Currency(MoneyUnit.KZT))
        reopen()
        val stored = read(p.id)
        assertEquals(p, stored)
        assertEquals(eur, stored.budgetUnit(stored.categories.first()))
        assertEquals(1, stored.pending(yen))
        assertEquals(0, stored.pending(kwd))
        assertEquals(mapOf(yen to 350L, kwd to 1654L), stored.balances)
        assertEquals(transfer.quotes, stored.entries.single { it.kind == Kind.TRANSFER }.quotes)
        assertEquals(129L, stored.entries.single { it.kind == Kind.EXPENSE }.amountIn(usd))
    }

    @Test
    fun journalAcknowledgementRefreshesCreatorWithoutFinancialRevision() = runBlocking(Dispatchers.IO) {
        val signed = LedgerStore(db, "owner", "Owner")
        val id = signed.create("Original", MoneyUnit.USD, "Cash", 0)
        val p = signed.profiles.first().single()
        db.sync().put(Binding(id, "owner", linked = true))
        signed.change(p, Change.Save(p.expense()))
        val event = db.journal().pending(id).single()
        val ready = CompletableDeferred<Unit>()
        val snapshots = async { signed.profiles.onEach { ready.complete(Unit) }.take(2).toList() }
        withTimeout(10_000) { ready.await() }
        db.withTransaction {
            db.journal().acknowledge(id, listOf(event.seq))
            db.journal().add(event.copy(seq = 0, label = "Verified label", generation = 1))
            db.sync().put(Binding(id, "owner", linked = true, generation = 1, historyCursor = 1))
        }
        val (before, after) = withTimeout(10_000) { snapshots.await() }.map { it.single() }
        assertEquals(before.revision, after.revision)
        assertEquals(before.entries, after.entries)
        assertEquals("Owner", before.creatorLabels["owner"])
        assertEquals("Verified label", after.creatorLabels["owner"])
        val byLabel = HistoryFilter(search = "verified")
        assertTrue(byLabel.entries(before).isEmpty())
        assertEquals(after.entries, byLabel.entries(after))
    }

    @Test
    fun membershipWithoutViewNeverEntersTheVisibleLedger() = runBlocking(Dispatchers.IO) {
        val recipient = LedgerStore(db, "guest")
        val id = recipient.create("Shared", MoneyUnit.USD, "Wallet", 100)
        val link = Binding(id, "guest", linked = true, sharedOwner = "owner", rights = "VIEW")
        db.sync().put(link)
        val ready = CompletableDeferred<Unit>()
        val snapshots = async { recipient.profiles.onEach { ready.complete(Unit) }.take(2).toList() }
        withTimeout(10_000) { ready.await() }
        db.sync().put(link.copy(rights = "EXPORT,CREATE"))
        val (before, after) = withTimeout(10_000) { snapshots.await() }
        assertEquals(id, before.single().id)
        assertTrue(after.isEmpty())
        db.sync().put(link.copy(linked = false, rights = "VIEW,CREATE"))
        assertTrue(recipient.profiles.first().isEmpty())
        val cached = before.single()
        val denied = runCatching { recipient.change(cached, Change.Save(cached.expense())) }
        assertTrue(denied.exceptionOrNull() is IllegalArgumentException)
        assertTrue(db.ledger().entries(id).isEmpty())
    }

    @Test
    fun staleWriterRejectedAndObserverUpdated() = runBlocking(Dispatchers.IO) {
        val p = read(store.create("Original", MoneyUnit.USD, "Cash", 0))
        val ready = CompletableDeferred<Unit>()
        val snapshots = async {
            store.profiles.onEach { ready.complete(Unit) }.take(2).toList()
        }
        withTimeout(10_000) { ready.await() }
        val start = CompletableDeferred<Unit>()
        val writers = listOf("First", "Second").map { name ->
            async {
                start.await()
                runCatching { store.change(p, Change.Rename(name)) }
            }
        }
        start.complete(Unit)
        val results = writers.awaitAll()
        assertEquals(1, results.count { it.isSuccess })
        val rejected = results.single { it.isFailure }.exceptionOrNull()
        assertTrue(rejected is IllegalStateException || rejected is IllegalArgumentException)
        val after = read(p.id)
        assertEquals(p.revision + 1, after.revision)
        assertTrue(after.name.en in listOf("First", "Second"))
        assertEquals(listOf(listOf(p), listOf(after)), withTimeout(10_000) { snapshots.await() })
    }
}
