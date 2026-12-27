package io.github.keelmatrix.keelcent.portability

import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt in with phase=write on debug, then phase=read on debug2 after copying just the
 * synthetic cache/invitation-qr/<fixture>.json between package sandboxes. Never opens
 * the app ledger. The private directory is already exposed by the app's FileProvider.
 * Alternatively use nativePicker=true on both runs with an empty Documents/<fixture> folder.
 */
@RunWith(AndroidJUnit4::class)
class DevicePortabilityTest {
    @Test fun portableProfile() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("phase") && args.containsKey("fixture"))
        val fixture = requireNotNull(args.getString("fixture"))
        require(Regex("M8-[a-f0-9]{16}").matches(fixture))
        val write = when (args.getString("phase")) {
            "write" -> true
            "read" -> false
            else -> error("Expected phase write or read")
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = if (write) "debug" else "debug2"
        require(context.packageName == "io.github.keelmatrix.keelcent.$suffix")
        val name = "$fixture.db"
        require(!context.getDatabasePath(name).exists())
        val native = args.getString("nativePicker") == "true"
        val file = File(context.cacheDir, "invitation-qr/$fixture.json")
        if (!native && write) {
            val dir = checkNotNull(file.parentFile)
            check(dir.isDirectory || dir.mkdirs())
            check(file.createNewFile())
        } else if (!native) {
            require(file.isFile && file.length() > 0)
        }
        val documents = DocumentIO(context.contentResolver, context.cacheDir)
        fun exercise(uri: android.net.Uri) = runBlocking(Dispatchers.IO) {
            val db = KeelDatabase.open(context, name)
            try {
                if (write) {
                    val profile = syntheticLedger(db, fixture)
                    verifyLedger(db, profile)
                    val store = PortableStore(db, "source", profile, active = { true })
                    assertEquals(FileState.LOCAL, store.status())
                    documents.save(uri, store, HistoryFilter(), null) { true }
                    val archive = documents.read(uri) { true }
                    assertEquals(profile.id, archive.snapshot.row.id)
                    assertEquals(profile.balances, archive.snapshot.domain().balances)
                } else {
                    val archive = documents.read(uri) { true }
                    require(archive.snapshot.domain().name.en == fixture)
                    val importer = RestoreStore(db, "recipient")
                    assertFalse(importer.duplicate(archive))
                    val id = importer.restore(archive, "Independent")
                    assertNotEquals(archive.snapshot.row.id, id)
                    db.close()
                    val reopened = KeelDatabase.open(context, name)
                    try {
                        val restored = RestoreStore(reopened, "recipient")
                        assertTrue(restored.duplicate(archive))
                        val second = runCatching { restored.restore(archive, "Repeated") }
                        assertTrue(second.exceptionOrNull() is DuplicateBackup)
                        val ledger = LedgerStore(reopened, "recipient")
                        assertEquals(0, ledger.postDue(horizon))
                        val profile = ledger.profiles.first().single()
                        assertEquals(id, profile.id)
                        assertEquals(Binding(id, "recipient"), reopened.sync().binding(id))
                        assertTrue(LedgerStore(reopened).profiles.first().isEmpty())
                        assertTrue(LedgerStore(reopened, "source").profiles.first().isEmpty())
                        assertTrue(reopened.journal().pending(id).isEmpty())
                        assertTrue(reopened.journal().portableHistory(id).all { it.generation == -1L })
                        assertTrue(profile.creators.values.none { it == "source" || it == "recipient" })
                        assertNotEquals(archive.snapshot.domain().schedules.single().id, profile.schedules.single().id)
                        verifyLedger(reopened, profile)
                        if (native) {
                            val removed = runCatching {
                                android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
                            }.getOrDefault(false)
                            org.junit.Assert.assertTrue("Synthetic document requires local cleanup", removed)
                        }
                    } finally {
                        reopened.close()
                    }
                }
            } finally {
                db.close()
                context.deleteDatabase(name)
            }
        }
        if (native) io.github.keelmatrix.keelcent.ui.FileScreenTest().withLocalDocument(fixture, write) {
            exercise(it)
        } else exercise(FileProvider.getUriForFile(context, context.packageName + ".invitation-files", file))
    }

    private suspend fun verifyLedger(db: KeelDatabase, profile: Profile) {
        assertEquals(mapOf(usd to 22_850L, euro to 1_325L), profile.balances)
        val flow = profile.analytics(DateSpan(anchor.minusDays(7), anchor.plusMonths(4))).flow
        assertEquals(5025L, flow.income.known)
        assertEquals(1175L, flow.expenses.known)
        assertEquals(3850L, flow.net.known)
        assertTrue(flow.expenses.estimated)
        assertEquals(0, flow.net.missing)
        assertEquals(5, profile.entries.size)
        val transfer = profile.entries.single { it.kind == Kind.TRANSFER }
        assertEquals(profile.accounts.single { it.archived }.id, transfer.toAccountId)
        assertEquals(925L, transfer.amountIn(euro))
        val bread = profile.entries.single { it.category.parentId != null }
        assertEquals("Хлеб", bread.note.en)
        assertEquals(MoneyUnit.KWD, bread.unit)
        assertEquals(1250L, bread.amount)
        assertEquals(Quote(375L, "3", Quote.FRANKFURTER, anchor.minusDays(1)), bread.quotes[usd])
        assertTrue(bread.category.archived)
        assertEquals(profile.members.single { it.archived }.id, bread.memberId)
        assertEquals(anchor.plusMonths(1), profile.skips.single().date)
        assertEquals(anchor.plusMonths(2), profile.trash.single().scheduledDate)
        assertEquals(anchor.minusDays(3), profile.entries.single { it.scheduledDate == anchor }.date)
        assertEquals(listOf(5000L, 6000L, 120000L, 130000L), profile.budgetHistory().map { it.amount }.sorted())
        val receipts = db.journal().portableHistory(profile.id)
        assertEquals(10, receipts.size)
        assertEquals(setOf("Анна"), receipts.map { it.label }.toSet())
        assertEquals((profile.entries + profile.trash).map { it.id }.toSet(), receipts.map { it.entryId }.toSet())
        for (event in receipts) {
            for (json in listOfNotNull(event.beforeJson, event.afterJson)) {
                val row = json.fields()
                assertEquals(profile.id, row["profileId"])
                assertEquals(event.entryId, row["id"])
                assertTrue(profile.members.any { it.id == row["payerId"] })
                assertTrue(profile.accounts.any { it.id == row["accountId"] })
                if (row["scheduleId"] != null) assertEquals(profile.schedules.single().id, row["scheduleId"])
            }
        }
    }
}

private val anchor = LocalDate.of(2024, 1, 31)
private val horizon = Instant.parse("2024-05-01T00:00:00Z")
private val euro = MoneyUnit.valueOf("EUR")
private val usd = MoneyUnit.USD

/** Use normal ledger mutations so history, tombstones and deterministic keys match a real file. */
private suspend fun syntheticLedger(db: KeelDatabase, fixture: String): Profile {
    val store = LedgerStore(db, "source", "Анна")
    val id = store.create(fixture, usd, "Card", 20_000)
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
