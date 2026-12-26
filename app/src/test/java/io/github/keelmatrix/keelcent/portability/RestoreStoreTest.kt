package io.github.keelmatrix.keelcent.portability

import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private val anchor = LocalDate.of(2024, 1, 31)
private val horizon = Instant.parse("2024-05-01T00:00:00Z")
private val euro = MoneyUnit.valueOf("EUR")
private val usd = MoneyUnit.USD

/** Use normal ledger mutations so history, tombstones and deterministic keys match a real file. */
internal suspend fun syntheticLedger(db: KeelDatabase): Profile {
    val store = LedgerStore(db, "source", "Анна")
    val id = store.create("Trip", usd, "Card", 20_000)
    suspend fun read() = store.profiles.first().single { it.id == id }
    var p = read()
    suspend fun apply(change: Change) {
        store.changeAt(p, change, horizon)
        p = read()
    }
    apply(Change.Wallet(null, "Euros", 400, euro))
    apply(Change.Payer(null, "Max"))
    val owner = p.members.single { it.owner }.id
    val guest = p.members.single { !it.owner }.id
    val food = p.categories.first { it.icon == Symbol.GROCERIES }
    apply(Change.Group(food.copy(id = "", parentId = food.id, name = LocalName("Bread"))))
    val bread = p.categories.single { it.parentId == food.id }
    val wallet = p.accounts.single { it.unit == usd }.id
    val euros = p.accounts.single { it.unit == euro }.id
    apply(Change.Favorite(bread))
    apply(Change.Budget(food, 5000, usd))
    val next = p.budgetHistory().single().replace(anchor.plusDays(1), 6000, usd, true, true)
    apply(Change.Plan(next))
    val series = newId()
    val all = BudgetPlan(series, series, null, 120_000, usd, BudgetPeriod.YEARLY, anchor.withDayOfYear(1),
        LocalDate.of(2024, 12, 31), true, true)
    apply(Change.Plan(all))
    apply(Change.Plan(all.replace(LocalDate.of(2025, 1, 1), 130_000, usd, true, true)))

    val item = Entry("", Kind.EXPENSE, 1250, bread, wallet, null, guest, anchor, LocalName("Хлеб"),
        LocalTime.of(8, 30, 45, 123), "Asia/Almaty", unit = MoneyUnit.KWD,
        quotes = mapOf(usd to Quote(375, "3", Quote.FRANKFURTER, anchor.minusDays(1))))
    apply(Change.Save(item))
    apply(Change.Trash(p.entries.single(), true))
    apply(Change.Trash(p.trash.single(), false))
    apply(Change.Save(item.copy(kind = Kind.TRANSFER, amount = 1000, category = Category.TRANSFER,
        toAccountId = euros, unit = usd, quotes = mapOf(euro to Quote(925)), note = LocalName("Exchange"))))
    apply(Change.Save(item.copy(kind = Kind.INCOME, amount = 5025,
        category = p.categories.first { it.kind == Kind.INCOME }, unit = usd, quotes = emptyMap(),
        accountId = wallet, memberId = owner, note = LocalName("Pay"))))
    val draft = item.copy(category = food, memberId = owner, note = LocalName("Monthly"),
        quotes = mapOf(usd to Quote(400, "3.2")))
    apply(Change.Schedule(Schedule("", draft, Frequency.MONTHLY, count = 4, monthDays = setOf(31))))
    apply(Change.Skip(p.schedules.single().id, anchor.plusMonths(1)))
    check(store.postDue(horizon) == 3)
    p = read()
    val january = p.entries.single { it.scheduledDate == anchor }
    apply(Change.Save(january.copy(date = anchor.minusDays(3), note = LocalName("Early"))))
    apply(Change.Trash(p.entries.single { it.scheduledDate == anchor.plusMonths(2) }, true))
    apply(Change.ArchiveWallet(euros, true))
    apply(Change.ArchivePayer(guest, true))
    apply(Change.Group(bread.copy(archived = true)))
    return p
}

internal suspend fun backupFixture(db: KeelDatabase, profile: Profile, at: Instant = horizon): Archive {
    val snapshot = db.ledger().read(checkNotNull(db.sync().profile(profile.id)))
    val file = ByteArrayOutputStream()
    BackupJson.write(file, snapshot, db.journal().portableHistory(profile.id), at)
    return BackupJson.read(file.toByteArray().inputStream())
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoreStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val file = "restore.db"
    private lateinit var db: KeelDatabase

    @Before fun open() { db = KeelDatabase.open(context, file) }

    @After fun close() {
        db.close()
        context.deleteDatabase(file)
    }

    @Test fun roundTripPreservesNativeAndConvertedResultsAndJournalWithoutLinking() = runBlocking(Dispatchers.IO) {
        val original = syntheticLedger(db)
        val archive = backupFixture(db, original)
        val importer = RestoreStore(db, "recipient")
        assertFalse(importer.priorVersion(archive))
        val id = importer.restore(archive, "Independent")
        assertNotEquals(original.id, id)
        assertEquals(Binding(id, "recipient"), db.sync().binding(id))
        assertEquals(original, LedgerStore(db, "source").profiles.first().single())
        assertTrue(LedgerStore(db).profiles.first().isEmpty())
        val store = LedgerStore(db, "recipient")
        val copy = store.profiles.first().single()
        assertEquals("Independent", copy.name.en)
        assertEquals(original.balances, copy.balances)
        assertEquals(original.accounts.map { it.opening }, copy.accounts.map { it.opening })
        assertEquals(original.favorites.map { it.name }, copy.favorites.map { it.name })
        assertEquals(original.members.map { it.name to it.archived }, copy.members.map { it.name to it.archived })
        assertEquals(original.entries.size, copy.entries.size)
        assertEquals(original.trash.single().scheduledDate, copy.trash.single().scheduledDate)
        assertEquals(setOf("Анна"), copy.creatorLabels.values.toSet())
        assertTrue(copy.creators.values.none { it == "source" || it == "recipient" })
        assertNotEquals(original.creators.keys, copy.creators.keys)
        assertNotEquals(original.schedules.single().id, copy.schedules.single().id)
        assertEquals(original.skips.single().date, copy.skips.single().date)
        assertEquals(0, store.postDue(horizon))
        assertEquals(0, store.postDue(horizon.plusSeconds(90L * 86_400)))
        val span = DateSpan(anchor.minusDays(7), anchor.plusMonths(4))
        fun summary(p: Profile) = p.analytics(span, grain = Grain.MONTH).timeline.map {
            it.flow.expenses.known to it.flow.net.known
        }
        assertEquals(summary(original), summary(copy))
        val transfer = copy.entries.single { it.kind == Kind.TRANSFER }
        assertEquals(copy.accounts.single { it.archived }.id, transfer.toAccountId)
        assertEquals(925L, transfer.amountIn(euro))
        val bread = copy.entries.single { it.category.parentId != null }
        assertTrue(bread.category.archived)
        assertEquals(copy.members.single { it.archived }.id, bread.memberId)
        assertEquals(Quote(375L, "3", Quote.FRANKFURTER, anchor.minusDays(1)), bread.quotes[usd])
        fun budgets(p: Profile) = p.budgetResults(anchor.plusMonths(3)).map { it.remaining to it.carry }
        assertEquals(budgets(original), budgets(copy))
        assertEquals(original.budgetHistory().map { it.amount }, copy.budgetHistory().map { it.amount })
        val old = db.journal().portableHistory(original.id)
        val restored = db.journal().portableHistory(id)
        assertEquals(old.map { it.at to it.label }, restored.map { it.at to it.label })
        assertTrue(restored.all { it.generation == -1L })
        assertTrue(db.journal().pending(id).isEmpty())
        for (event in restored) {
            for (json in listOfNotNull(event.beforeJson, event.afterJson)) {
                val row = json.fields()
                assertEquals(id, row["profileId"])
                assertEquals(event.entryId, row["id"])
                assertTrue(copy.members.any { it.id == row["payerId"] })
                assertTrue(copy.accounts.any { it.id == row["accountId"] })
                if (row["scheduleId"] != null) assertEquals(copy.schedules.single().id, row["scheduleId"])
            }
        }
        val early = copy.entries.single { it.scheduledDate == anchor }
        assertEquals(anchor.minusDays(3), early.date)
        val edit = db.journal().history(id, early.id).first().first()
        assertEquals(anchor.toEpochDay(), edit.beforeJson!!.fields()["localDay"])
        assertEquals(early.date.toEpochDay(), edit.afterJson.fields()["localDay"])
        val second = backupFixture(db, copy)
        assertEquals(restored.size, second.events.size)
        store.change(copy, Change.Trash(copy.trash.single(), false))
        assertEquals(0, store.postDue(horizon))
    }

    @Test fun receiptSurvivesRestartFollowsClaimAndSerializesCompetingImports() = runBlocking(Dispatchers.IO) {
        val original = syntheticLedger(db)
        val archive = backupFixture(db, original)
        val again = backupFixture(db, original, horizon.plusSeconds(120))
        assertEquals(archive.fingerprint, again.fingerprint)
        val owner = RestoreStore(db, "source")
        assertTrue(owner.priorVersion(archive))
        assertFalse(owner.duplicate(archive))
        assertTrue(runCatching { owner.restore(archive, " trip ") }.exceptionOrNull() is RestoreNameTaken)
        val importer = RestoreStore(db, null)
        val attempts = listOf("First", "Second").map { title ->
            async { runCatching { importer.restore(archive, title) } }
        }.awaitAll()
        assertEquals(1, attempts.count { it.isSuccess })
        assertEquals(1, attempts.count { it.exceptionOrNull() is DuplicateBackup })
        db.close()
        open()
        assertTrue(RestoreStore(db, null).duplicate(again))
        val restored = LedgerStore(db).profiles.first().single()
        assertNull(db.sync().binding(restored.id))
        assertFalse(RestoreStore(db, "unrelated").duplicate(archive))
        LedgerStore(db, "recipient").claim(restored)
        assertTrue(RestoreStore(db, "recipient").duplicate(archive))
        assertFalse(RestoreStore(db, null).duplicate(again))
        assertTrue(LedgerStore(db).profiles.first().isEmpty())
        assertEquals("Trip", LedgerStore(db, "source").profiles.first().single().name.en)
    }

    @Test fun lossOfSessionOrLateSqlFailureLeavesNoPartialProfileJournalOrReceipt() = runBlocking(Dispatchers.IO) {
        val original = syntheticLedger(db)
        val archive = backupFixture(db, original)
        val importer = RestoreStore(db, null)
        val sql = db.openHelper.writableDatabase
        fun count(table: String) = sql.query("SELECT count(*) FROM $table").use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }
        val tables = listOf("profiles", "identities", "entries", "bindings", "journal",
            "categories", "accounts", "schedules", "skips", "plans", "restore_receipts")
        val before = tables.associateWith(::count)
        assertTrue(runCatching { importer.restore(archive, "Cancelled") { false } }.isFailure)
        assertEquals(before, tables.associateWith(::count))
        sql.execSQL("""CREATE TRIGGER reject_receipt BEFORE INSERT ON restore_receipts
            BEGIN SELECT RAISE(ABORT, 'simulated final insert failure'); END""")
        assertTrue(runCatching { importer.restore(archive, "Interrupted") }.isFailure)
        assertEquals(before, tables.associateWith(::count))
        assertFalse(importer.duplicate(archive))
        sql.execSQL("DROP TRIGGER reject_receipt")
        val id = importer.restore(archive, "Retry")
        assertTrue(importer.duplicate(archive))
        assertEquals(id, LedgerStore(db).profiles.first().single().id)
    }

    @Test fun largeBackupRestoresEveryPostingIntoFreshDatabase() = runBlocking(Dispatchers.IO) {
        val archive = largeArchive(context)
        val id = RestoreStore(db, null).restore(archive, "Imported")
        val copy = LedgerStore(db).profiles.first().single()
        assertEquals(id, copy.id)
        assertEquals(50_000, copy.entries.size)
        assertTrue(copy.trash.isEmpty())
        assertEquals(-50_000L, copy.balances.getValue(usd))
        assertEquals(50_000, copy.creators.size)
        assertEquals(archive.events.size, db.journal().portableHistory(id).size)
    }
}
