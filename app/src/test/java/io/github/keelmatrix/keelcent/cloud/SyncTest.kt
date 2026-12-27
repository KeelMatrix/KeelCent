package io.github.keelmatrix.keelcent.cloud

import androidx.room.withTransaction
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.portability.RestoreStore
import io.github.keelmatrix.keelcent.portability.backupFixture
import io.github.keelmatrix.keelcent.portability.syntheticLedger
import io.github.keelmatrix.keelcent.storage.Binding
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerEvent
import io.github.keelmatrix.keelcent.storage.LedgerStore
import io.github.keelmatrix.keelcent.storage.fields
import io.github.keelmatrix.keelcent.storage.json
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Two independent installs, one authenticated owner, and deterministic remote failures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncTest {
    private val owner = "owner-A"
    private val remote = RecordingRemote()
    private lateinit var a: Device
    private lateinit var b: Device

    private inner class Device(private val file: String) {
        private val context = RuntimeEnvironment.getApplication()
        var db = KeelDatabase.open(context, file)
            private set
        val local get() = LedgerStore(db)
        val other get() = LedgerStore(db, "other-B")
        val signedIn get() = LedgerStore(db, owner)
        var engine = SyncEngine(db, owner, remote)
            private set

        fun restart() {
            db.close()
            db = KeelDatabase.open(context, file)
            engine = SyncEngine(db, owner, remote)
        }

        fun dispose() {
            db.close()
            context.deleteDatabase(file)
        }

        suspend fun profile(id: String) = signedIn.profiles.first().single { it.id == id }

        suspend fun update(id: String, change: Change): Profile {
            signedIn.change(profile(id), change)
            return profile(id)
        }

        suspend fun sync() {
            assertTrue(engine.sync().isEmpty())
        }

        suspend fun sharedSync(grant: Participant, denied: Boolean = false): List<Conflict> =
            SyncEngine(db, grant.uid, remote.asMember(grant, denied)).sync()
    }

    @Before
    fun start() {
        a = Device("a.db")
        b = Device("b.db")
    }

    @After
    fun finish() {
        a.dispose()
        b.dispose()
    }

    private suspend fun localExpense(): Profile {
        val id = a.local.create("Holiday", MoneyUnit.USD, "Card", 10_000L)
        val p = a.local.profiles.first().single { it.id == id }
        val expense = Entry(
            id = "", kind = Kind.EXPENSE, amount = 625L, unit = MoneyUnit.EUR,
            quotes = mapOf(MoneyUnit.USD to Quote(750L, "1.2")),
            accountId = p.accounts.single().id, toAccountId = null,
            memberId = p.members.single().id, category = p.categories.first { it.icon == Symbol.GROCERIES },
            date = LocalDate.of(2026, 4, 4), time = LocalTime.of(22, 5), zone = "Asia/Almaty",
            note = LocalName("Хлеб")
        )
        a.local.change(p, Change.Save(expense))
        return a.local.profiles.first().single { it.id == id }
    }

    private suspend fun uploadOrigin(): Profile {
        val origin = localExpense()
        a.signedIn.claim(origin)
        a.engine.link(origin)
        a.sync()
        return origin
    }

    private suspend fun paired(): String {
        val origin = uploadOrigin()
        b.sync()
        val received = b.profile(origin.id)
        assertEquals(origin.entries.single(), received.entries.single())
        assertEquals(9_250L, received.balances.getValue(MoneyUnit.USD))
        return origin.id
    }

    private suspend fun scheduledPair(): Pair<String, Schedule> {
        remote.journaled = true
        val id = paired()
        val draft = a.profile(id).entries.single().copy(id = "", revision = 0, date = LocalDate.of(2024, 1, 31))
        val series = a.update(id, Change.Schedule(Schedule("", draft, Frequency.MONTHLY, count = 3))).schedules.single()
        a.sync()
        b.sync()
        return id to series
    }

    @Test
    fun simultaneousCatchUpConvergesWithSingleReceiptsAndDoesNotUndoDeletion() = runBlocking(Dispatchers.IO) {
        val (id, series) = scheduledPair()
        val horizon = java.time.Instant.parse("2024-04-01T00:00:00Z")
        assertEquals(3, a.signedIn.postDue(horizon))
        assertEquals(3, b.signedIn.postDue(horizon))
        a.sync()
        val posted = a.profile(id).entries.single { it.scheduledDate == series.template.date }
        a.update(id, Change.Trash(posted, true))
        a.sync()
        val before = remote.heads()
        b.restart()
        b.sync()
        assertEquals(before, remote.heads())
        assertTrue(b.db.journal().pending(id).isEmpty())
        assertEquals(0, b.signedIn.postDue(horizon))
        val p = b.profile(id)
        assertEquals(posted.id, p.trash.single().id)
        assertEquals(7_750L, p.accountBalance(p.accounts.single().id))
        for (item in p.entries + p.trash) {
            val history = b.db.journal().history(id, item.id).first()
            assertEquals(1, history.count { it.generation > 0 && it.beforeJson == null })
        }
    }

    @Test
    fun concurrentSkipAndPostingRequireReviewAndRetainTheCommittedSlot() = runBlocking(Dispatchers.IO) {
        val (id, series) = scheduledPair()
        val day = series.template.date
        a.update(id, Change.Skip(series.id, day))
        b.update(id, Change.Post(series.id, day))
        a.sync()
        val conflict = b.engine.sync().single()
        assertTrue(conflict.committedSlot)
        assertEquals(1, b.db.journal().pending(id).size)
        assertTrue(runCatching { b.engine.resolve(conflict, true) }.isFailure)
        b.engine.resolve(conflict, false)
        b.sync()
        val p = b.profile(id)
        assertEquals(1, p.entries.size)
        assertEquals(day, p.skips.single().date)
        assertEquals(0, b.signedIn.postDue(series.instant(day)))
        assertTrue(b.db.journal().pending(id).isEmpty())
    }

    @Test
    fun scheduleEditsRequireAChoiceAndEstimatesRemainDatedAfterRestart() = runBlocking(Dispatchers.IO) {
        val (id, series) = scheduledPair()
        a.update(id, Change.Schedule(series.copy(paused = true)))
        b.update(id, Change.Schedule(series.copy(deleted = true)))
        val entry = b.profile(id).entries.single()
        val estimate = Quote(750L, "1.2", Quote.FRANKFURTER, entry.date.minusDays(1))
        b.update(id, Change.Save(entry.copy(quotes = mapOf(MoneyUnit.USD to estimate))))
        a.sync()
        val conflict = b.engine.sync().single()
        assertEquals(setOf("schedules_" + series.id), conflict.keys)
        b.engine.resolve(conflict, false)
        b.sync()
        a.restart()
        a.sync()
        val latest = a.profile(id)
        assertTrue(latest.schedules.single().paused)
        assertEquals(estimate, latest.entries.single().quotes[MoneyUnit.USD])
    }

    @Test
    fun associationAndVisibility() = runBlocking(Dispatchers.IO) {
        val local = localExpense()
        val privateId = a.signedIn.create("Private", MoneyUnit.KZT, "Wallet", 90L)
        a.sync()
        assertTrue(remote.heads().isEmpty())
        assertEquals(listOf(privateId), a.signedIn.profiles.first().map { it.id })
        assertTrue(a.other.profiles.first().isEmpty())
        assertTrue(runCatching { a.engine.link(local) }.isFailure)
        assertTrue(runCatching { a.signedIn.change(local, Change.Delete(true)) }.isFailure)
        assertEquals(listOf(local.id), a.local.profiles.first().map { it.id })
        a.signedIn.claim(local)
        assertTrue(runCatching { a.other.claim(local) }.isFailure)
        assertTrue(a.local.profiles.first().isEmpty())
        assertEquals(setOf(local.id, privateId), a.signedIn.profiles.first().map { it.id }.toSet())
        a.sync()
        assertTrue(remote.heads().isEmpty())
        a.engine.link(local)
        a.sync()
        assertEquals(setOf(local.id), remote.heads().keys)
        a.restart()
        assertTrue(a.other.profiles.first().isEmpty())
        assertTrue(a.local.profiles.first().isEmpty())
        val linked = a.profile(local.id)
        assertTrue(runCatching { a.other.change(linked, Change.Rename("Unauthorized")) }.isFailure)
        assertTrue(runCatching { a.local.change(linked, Change.Delete(true)) }.isFailure)
        assertEquals(linked, a.profile(local.id))
        b.sync()
        assertEquals(listOf(local.id), b.signedIn.profiles.first().map { it.id })
        assertTrue(b.local.profiles.first().isEmpty())
        assertTrue(b.other.profiles.first().isEmpty())
    }

    @Test
    fun lostAckAfterOfflineRestart() = runBlocking(Dispatchers.IO) {
        val id = paired()
        val before = remote.heads().getValue(id)
        val pending = a.update(id, Change.Rename("Offline title"))
        a.restart() // no chance to enqueue another foreground change
        remote.dropNextAck = true
        runCatching { a.engine.sync() }
        assertFalse(remote.dropNextAck)
        val accepted = remote.heads().getValue(id)
        assertEquals(before.generation + 1, accepted.generation)
        a.restart()
        a.sync()
        a.sync()
        b.sync()
        assertEquals(accepted, remote.heads().getValue(id))
        assertEquals(2, remote.commits.size)
        assertEquals(pending.name, b.profile(id).name)
        assertEquals(pending.entries, b.profile(id).entries)
    }

    @Test
    fun incrementalChangesAndRecovery() = runBlocking(Dispatchers.IO) {
        val id = paired()
        val start = remote.heads().getValue(id)
        val original = a.profile(id).entries.single()
        val adjusted = original.copy(amount = 1_000, quotes = mapOf(MoneyUnit.USD to Quote(1_200L, "1.2")))
        a.update(id, Change.Save(adjusted))
        a.sync()
        val delta = remote.commits.last()
        assertTrue("Changed entry missing", "entries_${original.id}" in delta)
        assertFalse(delta.any { it.startsWith("categories_") })
        remote.pulls.clear()
        b.sync()
        assertEquals(listOf(start.generation), remote.pulls.map { it.since })
        assertEquals(delta, remote.pulls.single().keys)
        val updated = b.profile(id)
        assertEquals(8_800L, updated.balances.getValue(MoneyUnit.USD))
        assertEquals(original.id, updated.entries.single().id)

        b.update(id, Change.Trash(updated.entries.single(), true))
        b.sync()
        a.sync()
        val inTrash = a.profile(id)
        assertTrue(inTrash.entries.isEmpty())
        assertEquals(10_000L, inTrash.balances.getValue(MoneyUnit.USD))
        a.update(id, Change.Trash(inTrash.trash.single(), false))
        a.update(id, Change.Group(original.category.copy(archived = true)))
        a.sync()
        b.restart()
        b.sync()
        val restored = b.profile(id)
        assertTrue(restored.entries.single().category.archived)
        assertTrue(restored.trash.isEmpty())
        assertEquals(8_800L, restored.balances.getValue(MoneyUnit.USD))
    }

    @Test
    fun corruptDownloadRollsBack() = runBlocking(Dispatchers.IO) {
        val id = paired()
        val initial = b.profile(id)
        val cursor = remote.heads().getValue(id).generation
        a.update(id, Change.Rename("Changed on A"))
        val note = initial.entries.single().copy(note = LocalName("Updated"))
        val latest = a.update(id, Change.Save(note))
        a.sync()
        remote.breakAccountLink = true
        runCatching { b.engine.sync() }
        assertTrue(remote.corrupted)
        b.restart()
        assertEquals(initial, b.profile(id))
        remote.breakAccountLink = false
        b.sync()
        assertEquals(cursor, remote.pulls.last().since)
        assertEquals(latest.name, b.profile(id).name)
        assertEquals(latest.entries, b.profile(id).entries)
    }

    private fun Entry.extra(note: String, minor: Long) = copy(
        id = "", revision = 0, amount = minor, unit = MoneyUnit.USD, quotes = emptyMap(), note = LocalName(note)
    )

    @Test
    fun identicalConcurrentEditsRetireLocalQueueWithoutDuplicateCommit() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val entry = a.profile(id).entries.single()
        val edit = Change.Save(entry.copy(amount = 750L, quotes = mapOf(MoneyUnit.USD to Quote(900L, "1.2"))))
        a.update(id, edit)
        b.update(id, edit)
        a.sync()
        val accepted = remote.heads().getValue(id)
        assertEquals(1, b.db.journal().pending(id).size)
        b.sync()
        b.restart()
        b.sync()
        a.sync()
        assertEquals(accepted, remote.heads().getValue(id))
        assertEquals(2, remote.commits.size)
        for (device in listOf(a, b)) {
            assertTrue(device.db.journal().pending(id).isEmpty())
            val profile = device.profile(id)
            assertEquals(9_100L, profile.balances.getValue(MoneyUnit.USD))
            assertEquals(profile.revision, device.db.sync().binding(id)?.acknowledged)
            val receipts = device.db.journal().history(id, entry.id).first().filter { it.generation > 0L }
            assertEquals(2, receipts.size)
            assertEquals(1, receipts.count { it.afterJson.fields()["amount"] == 750L })
        }
    }

    @Test
    fun localReversionStillConflictsWithDifferentRemoteEdit() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val original = a.profile(id).entries.single()
        a.update(id, Change.Save(original.copy(note = LocalName("New server text"))))
        val draft = b.update(id, Change.Save(original.copy(note = LocalName("Draft"))))
        b.update(id, Change.Save(draft.entries.single().copy(note = original.note)))
        b.restart()
        a.sync()
        val remoteVersion = remote.heads()
        val conflict = b.engine.sync().single()
        assertEquals(setOf("entries_" + original.id), conflict.keys)
        assertEquals(original.note, conflict.local.entries.single().note)
        assertEquals("New server text", conflict.remote.entries.single().note.en)
        assertEquals(original.note, b.profile(id).entries.single().note)
        assertEquals(2, b.db.journal().pending(id).size)
        assertEquals(remoteVersion, remote.heads())
        b.engine.resolve(conflict, keepLocal = true)
        b.sync()
        a.sync()
        assertEquals(original.note, a.profile(id).entries.single().note)
        assertEquals(original.note, b.profile(id).entries.single().note)
        assertTrue(b.db.journal().pending(id).isEmpty())
    }

    @Test
    fun peerEditAfterLostResponseUsesConfirmedIntermediateReceipt() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val entry = a.profile(id).entries.single()
        a.update(id, Change.Save(entry.copy(note = LocalName("Accepted first"))))
        remote.dropNextAck = true
        assertTrue(runCatching { a.sync() }.exceptionOrNull() is IOException)
        b.sync()
        b.update(id, Change.Save(b.profile(id).entries.single().copy(note = LocalName("Later change"))))
        b.sync()
        a.restart()
        a.sync()
        assertEquals("Later change", a.profile(id).entries.single().note.en)
        assertEquals(3, remote.commits.size)
        assertTrue(a.db.journal().pending(id).isEmpty())
        assertEquals(3, a.db.journal().history(id, entry.id).first().count { it.generation > 0 })
    }

    @Test
    fun lostFirstBatchResponseResumesRemainingEntriesExactlyOnce() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val first = a.profile(id).entries.single()
        for (index in 1..8) {
            a.update(id, Change.Save(first.extra("Queued $index", 100L + index)))
        }
        val queued = a.db.journal().pending(id).map { it.entryId }
        assertEquals(8, queued.distinct().size)
        remote.dropNextAck = true
        assertTrue(runCatching { a.engine.sync() }.exceptionOrNull() is IOException)
        assertFalse(remote.dropNextAck)
        assertEquals(2, remote.commits.size)
        assertEquals(queued, a.db.journal().pending(id).map { it.entryId })
        a.restart()
        b.sync()
        val partial = b.profile(id)
        assertEquals(queued.take(3).toSet(), partial.entries.map { it.id }.toSet() - first.id)
        assertEquals(8_944L, partial.balances.getValue(MoneyUnit.USD))
        a.sync()
        b.restart()
        b.sync()
        a.sync()
        assertEquals(listOf(3, 3, 2), remote.commits.drop(1).map { keys -> keys.count { it.startsWith("entries_") } })
        val receipts = remote.events(id, 1L, remote.heads().getValue(id).generation)
        assertEquals(8, receipts.size)
        assertEquals(queued.toSet(), receipts.map { it.entryId }.toSet())
        for (device in listOf(a, b)) {
            val profile = device.profile(id)
            assertEquals(9, profile.entries.size)
            assertEquals(8_414L, profile.balances.getValue(MoneyUnit.USD))
            assertTrue(device.db.journal().pending(id).isEmpty())
            for (entryId in queued) {
                val history = device.db.journal().history(id, entryId).first()
                assertTrue(history.single().generation > 0)
                assertNull(history.single().beforeJson)
            }
        }
    }

    @Test
    fun concurrentEditsToDifferentRowsAndAdditionsMergeWithBothTransferLegs() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val first = a.profile(id).entries.single()
        val initial = a.update(id, Change.Save(first.extra("Snack", 250)))
        val second = initial.entries.single { it.id != first.id }
        a.sync()
        b.sync()

        a.update(id, Change.Save(first.copy(amount = 875L, quotes = mapOf(MoneyUnit.USD to Quote(1_050L, "1.2")))))
        val wallets = a.update(id, Change.Wallet(null, "Cash", 5_000L, MoneyUnit.KZT))
        val cash = wallets.accounts.single { it.unit == MoneyUnit.KZT }
        val transfer = first.extra("Cash withdrawal", 1_500).copy(
            kind = Kind.TRANSFER, category = Category.TRANSFER, toAccountId = cash.id,
            quotes = mapOf(MoneyUnit.KZT to Quote(750_000L))
        )
        a.update(id, Change.Save(transfer))

        b.update(id, Change.Save(second.copy(amount = 400L)))
        val salary = initial.categories.first { it.kind == Kind.INCOME }
        b.update(id, Change.Save(first.extra("Pay", 2_000).copy(kind = Kind.INCOME, category = salary)))
        a.sync()
        b.restart()
        b.sync()
        a.sync()
        val stable = remote.heads()
        b.sync()
        assertEquals(stable, remote.heads())
        assertEquals(a.profile(id).entries, b.profile(id).entries)
        for (device in listOf(a, b)) {
            val result = device.signedIn.profiles.first().single()
            assertEquals(4, result.entries.size)
            assertEquals(Quote(1_050L, "1.2"), result.entries.single { it.id == first.id }.quotes[MoneyUnit.USD])
            assertEquals(400L, result.entries.single { it.id == second.id }.amount)
            val moved = result.entries.single { it.kind == Kind.TRANSFER }
            assertEquals(cash.id, moved.toAccountId)
            assertEquals(750_000L, moved.amountIn(MoneyUnit.KZT))
            assertEquals(mapOf(MoneyUnit.USD to 9_050L, MoneyUnit.KZT to 755_000L), result.balances)
            val totals = result.monthSummary(YearMonth.from(first.date))
            assertEquals(2_000L, totals.income)
            assertEquals(1_450L, totals.spent)
            assertTrue(device.db.journal().pending(id).isEmpty())
        }
    }

    @Test
    fun concurrentBudgetsMergeWithoutDuplicatingSpendingOrResettingCurrency() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val expense = a.profile(id).entries.single()
        val month = YearMonth.from(expense.date)
        val overallId = newId()
        val categoryId = newId()
        val overall = BudgetPlan(overallId, overallId, null, 1_500L, MoneyUnit.EUR, BudgetPeriod.MONTHLY,
            month.atDay(1), month.atEndOfMonth(), repeating = true, rollover = true)
        val category = BudgetPlan(categoryId, categoryId, expense.category.id, 900L, MoneyUnit.USD,
            BudgetPeriod.CUSTOM, expense.date.minusDays(1), expense.date.plusDays(3), false, false)
        a.update(id, Change.Plan(overall))
        b.update(id, Change.Plan(category))
        a.sync()
        b.restart()
        b.sync()
        a.sync()
        val settled = remote.heads()
        b.restart()
        b.sync()
        assertEquals(settled, remote.heads())
        for (device in listOf(a, b)) {
            val profile = device.profile(id)
            assertEquals(setOf(overall, category), profile.plans.toSet())
            assertEquals(2, profile.plans.size)
            val results = profile.budgetResults(expense.date).associateBy { it.plan.id }
            assertEquals(625L, results.getValue(overallId).spent)
            assertEquals(750L, results.getValue(categoryId).spent)
            val next = profile.budgetResults(month.plusMonths(1).atDay(1)).single()
            assertEquals(875L.toBigInteger(), next.carry)
            assertEquals(750L, profile.monthSummary(month).spent)
            assertEquals(9_250L, profile.balances.getValue(MoneyUnit.USD))
            assertEquals(profile.revision, device.db.sync().binding(id)?.acknowledged)
        }
    }

    @Test
    fun sameBudgetRevisionConflictsAndRemoteChoiceKeepsPrivateOwnerHistory() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val expense = a.profile(id).entries.single()
        val month = YearMonth.from(expense.date)
        val next = month.plusMonths(1).atDay(1)
        val series = newId()
        val first = BudgetPlan(series, series, expense.category.id, 1_000L, MoneyUnit.USD,
            BudgetPeriod.MONTHLY, month.atDay(1), month.atEndOfMonth(), true, true)
        a.update(id, Change.Plan(first))
        a.sync()
        b.sync()
        val remoteEdit = first.replace(next, 1_250L, MoneyUnit.USD, true, true)
        val localEdit = first.replace(next, 950L, MoneyUnit.EUR, true, false)
        assertEquals(remoteEdit.id, localEdit.id)
        assertEquals(2L, localEdit.revision)
        a.update(id, Change.Plan(remoteEdit))
        b.update(id, Change.Plan(localEdit))
        a.sync()
        b.restart()
        val conflict = b.engine.sync().single()
        assertEquals(setOf("plans_" + localEdit.id), conflict.keys)
        assertEquals(remoteEdit, conflict.remote.budgetResults(next).single().plan)
        assertEquals(localEdit, conflict.local.budgetResults(next).single().plan)
        b.engine.resolve(conflict, keepLocal = false)
        b.restart()
        b.sync()
        a.sync()
        for (device in listOf(a, b)) {
            val profile = device.profile(id)
            assertEquals(first, profile.budgetResults(expense.date).single().plan)
            assertEquals(remoteEdit, profile.budgetResults(next).single().plan)
            assertEquals(250L.toBigInteger(), profile.budgetResults(next).single().carry)
        }
        val recovery = b.signedIn.profiles.first().single { it.id != id }
        val recovered = recovery.budgetResults(next).single().plan
        assertEquals(2, recovery.plans.size)
        assertEquals(950L, recovered.amount)
        assertEquals(MoneyUnit.EUR, recovered.unit)
        assertNotEquals(series, recovered.seriesId)
        assertEquals(recovery.entries.single().category.id, recovered.categoryId)
        assertEquals(budgetPlanId(recovered.seriesId, 2L, false), recovered.id)
        assertEquals(750L, recovery.budgetResults(expense.date).single().spent)
        assertFalse(checkNotNull(b.db.sync().binding(recovery.id)).linked)
        assertTrue(b.other.profiles.first().isEmpty())
        assertTrue(b.local.profiles.first().isEmpty())
        assertEquals(setOf(id), remote.heads().keys)
    }

    @Test
    fun keepDeleteWithoutLosingUnrelatedChanges() = runBlocking(Dispatchers.IO) { deleteAgainstEdit(false) }

    @Test
    fun restoreAndRebaseEditWithoutLosingUnrelatedChanges() = runBlocking(Dispatchers.IO) { deleteAgainstEdit(true) }

    private suspend fun deleteAgainstEdit(keepEdit: Boolean) {
        remote.journaled = true
        val id = paired()
        val first = a.profile(id).entries.single()
        a.update(id, Change.Trash(first, true))
        a.update(id, Change.Save(first.extra("A", 300)))
        b.update(id, Change.Save(first.copy(amount = 1_000, quotes = mapOf(MoneyUnit.USD to Quote(1_200L, "1.2")))))
        b.update(id, Change.Save(first.extra("B", 200)))
        a.sync()
        val conflict = b.engine.sync().single()
        assertEquals(setOf("entries_" + first.id), conflict.keys)
        assertEquals(first.id, conflict.remote.trash.single().id)
        assertEquals(2, b.db.journal().pending(id).size)
        b.engine.resolve(conflict, keepEdit)
        b.restart()
        b.sync()
        a.sync()

        for (device in listOf(a, b)) {
            val result = device.profile(id)
            assertEquals(setOf("A", "B"), result.entries.filterNot { it.id == first.id }.map { it.note.en }.toSet())
            assertEquals(if (keepEdit) 8_300L else 9_500L, result.balances.getValue(MoneyUnit.USD))
            if (keepEdit) {
                assertTrue(result.trash.isEmpty())
                assertEquals(1_000L, result.entries.single { it.id == first.id }.amount)
            } else {
                assertEquals(first.id, result.trash.single().id)
                assertEquals(625L, result.trash.single().amount)
            }
            val versions = device.db.journal().history(id, first.id).first()
                .filter { it.generation > 0 }.sortedBy { it.generation }.map { it.afterJson.fields() }
            val expected = if (keepEdit) listOf(false, true, false, false) else listOf(false, true)
            assertEquals(expected, versions.map { it["deletedAt"] != null })
            if (keepEdit) assertEquals(listOf(625L, 625L, 625L, 1_000L), versions.map { it["amount"] })
            assertTrue(device.db.journal().pending(id).isEmpty())
        }
    }

    private fun guest(profile: Profile) = Participant(
        "other-B", "member@example.invalid", owner, profile.id,
        setOf(Right.VIEW, Right.CREATE, Right.EDIT_OWN, Right.DELETE_OWN, Right.RESTORE_OWN),
        true, profile.members.single().id, "a".repeat(64), 1_000L
    )

    @Test
    fun grantRequiredAndOwnEntryRightsSurviveServerAcknowledgement() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val source = uploadOrigin()
        val grant = guest(source)
        for (invalid in listOf(grant.copy(active = false), grant.copy(rights = setOf(Right.CREATE)))) {
            assertTrue(runCatching { b.sharedSync(invalid) }.isFailure)
            assertTrue(b.other.profiles.first().isEmpty())
            assertNull(b.db.sync().binding(source.id))
        }
        b.sharedSync(grant)
        val shared = b.other.profiles.first().single()
        assertEquals(owner, shared.ownerUid)
        assertEquals(grant.payerId, shared.payerId)
        val original = shared.entries.single()
        for (forbidden in listOf(
            Change.Save(original.copy(note = LocalName("Not mine"))), Change.Trash(original, true),
            Change.Rename("Not allowed"), Change.Wallet(null, "Cash", 0, MoneyUnit.USD), Change.Delete(true)
        )) {
            assertTrue(runCatching { b.other.change(shared, forbidden) }.isFailure)
        }
        assertEquals(shared, b.other.profiles.first().single())
        assertTrue(b.db.journal().pending(source.id).isEmpty())
        b.other.change(shared, Change.Save(original.extra("Mine", 125)))
        b.sharedSync(grant)
        b.restart()
        val current = b.other.profiles.first().single()
        val mine = current.entries.single { it.id != original.id }
        assertEquals(setOf(mine.id), current.recordedHere)
        b.other.change(current, Change.Trash(mine, true))
        val trashed = b.other.profiles.first().single()
        b.other.change(trashed, Change.Trash(trashed.trash.single(), false))
        b.sharedSync(grant)
        a.sync()
        assertEquals(9_125L, a.profile(source.id).balances.getValue(MoneyUnit.USD))
        assertEquals(3, a.db.journal().history(source.id, mine.id).first().count { it.actor == grant.uid })
        assertTrue(b.signedIn.profiles.first().isEmpty())
        assertTrue(b.local.profiles.first().isEmpty())
    }

    @Test
    fun sharedConflictRetainsSupersededReceiptWithoutAnUnrevocablePrivateCopy() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val source = uploadOrigin()
        val grant = guest(source).copy(rights = setOf(Right.VIEW, Right.EDIT_OTHERS))
        val id = source.id
        val engine = SyncEngine(b.db, grant.uid, remote.asMember(grant, false))
        assertTrue(engine.sync().isEmpty())
        val memberView = b.other.profiles.first().single()
        val first = memberView.entries.single()
        b.other.change(memberView, Change.Save(first.copy(note = LocalName("Offline edit"))))
        a.update(id, Change.Save(first.copy(note = LocalName("Owner edit"))))
        a.sync()
        val conflict = engine.sync().single()
        assertTrue(conflict.shared)
        engine.resolve(conflict, keepLocal = false)
        b.restart()
        b.sharedSync(grant)
        assertEquals("Owner edit", b.other.profiles.first().single().entries.single().note.en)
        val retained = b.db.journal().history(id, first.id).first().single { it.generation == -2L }
        assertEquals("Offline edit", retained.afterJson.fields()["note"])
        assertTrue(b.db.journal().pending(id).isEmpty())
        assertEquals(2, remote.commits.size)
        b.db.sync().block(grant.uid, owner, id)
        assertTrue(b.other.profiles.first().isEmpty())
        assertTrue(b.local.profiles.first().isEmpty())
        assertTrue(b.signedIn.profiles.first().isEmpty())
    }

    @Test
    fun offlineQueueSurvivesDenialButStaleGrantCannotReopenRevokedProfile() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val source = uploadOrigin()
        val grant = guest(source)
        val id = source.id
        b.sharedSync(grant)
        val initial = b.other.profiles.first().single()
        b.other.change(initial, Change.Save(initial.entries.single().extra("Offline", 185)))
        val changed = b.other.profiles.first().single()
        val offline = changed.entries.single { it.note.en == "Offline" }
        val pending = b.db.journal().pending(id).single()
        val before = remote.heads()

        val downgraded = grant.copy(rights = setOf(Right.VIEW), changed = 2_000L)
        assertTrue(runCatching { b.sharedSync(downgraded, denied = true) }.isFailure)
        val restricted = b.other.profiles.first().single()
        assertEquals(downgraded.rights, restricted.rights)
        assertTrue(runCatching { b.other.change(changed, Change.Save(offline.copy(amount = 999L))) }.isFailure)
        assertEquals(listOf(pending), b.db.journal().pending(id))
        assertEquals(before, remote.heads())

        b.db.sync().block(grant.uid, grant.owner, id)
        b.restart()
        assertTrue(b.other.profiles.first().isEmpty())
        assertTrue(runCatching { b.other.change(restricted, Change.Trash(offline, true)) }.isFailure)
        for (stale in listOf(grant, downgraded)) {
            runCatching { b.sharedSync(stale) }
            assertTrue(b.other.profiles.first().isEmpty())
            assertEquals(before, remote.heads())
        }
        assertEquals(listOf(pending), b.db.journal().pending(id))

        val newGrant = grant.copy(changed = 3_000L, token = "b".repeat(64))
        b.sharedSync(newGrant)
        b.sharedSync(newGrant)
        a.sync()
        assertEquals(offline.id, a.profile(id).entries.single { it.note.en == "Offline" }.id)
        assertTrue(b.db.journal().pending(id).isEmpty())
        assertEquals(2, remote.commits.size)
    }

    @Test
    fun oneFailedDownloadDoesNotMaskAnotherConflict() = runBlocking(Dispatchers.IO) {
        val id = paired()
        a.update(id, Change.Rename("New server title"))
        b.update(id, Change.Rename("Keep my edits"))
        a.sync()
        val unavailable = UUID.randomUUID().toString()
        val heads = remote.heads() + (unavailable to Head(1, UUID.randomUUID().toString(), 2))
        val failure = runCatching { b.engine.reconcile(heads) }.exceptionOrNull()
        assertEquals(id, (failure as PartialSync).conflicts.single().profileId)
        assertEquals("Keep my edits", b.profile(id).name.en)
        assertEquals(id, b.engine.sync().single().profileId)
    }

    @Test
    fun keepLocalConflict() = runBlocking(Dispatchers.IO) { verifyConflict(keepLocal = true) }

    @Test
    fun keepServerConflict() = runBlocking(Dispatchers.IO) { verifyConflict(keepLocal = false) }

    @Test
    fun serverRevertCannotStrandQueuedRevisionsBelowTheRemoteCounter() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val original = a.profile(id).entries.single()
        val temporary = a.update(id, Change.Save(original.copy(note = LocalName("Transient"))))
        a.update(id, Change.Save(temporary.entries.single().copy(note = original.note)))
        a.sync()
        for (note in listOf("First", "Second", "Keep")) {
            val row = b.profile(id).entries.single()
            b.update(id, Change.Save(row.copy(note = LocalName(note))))
        }
        // B's last version is newer than A's, but B's first staged revision is stale.
        val conflict = b.engine.sync().single()
        assertEquals(setOf("entries_${original.id}"), conflict.keys)
        assertEquals(3, b.db.journal().pending(id).size)
        b.engine.resolve(conflict, keepLocal = true)
        b.sync()
        a.sync()
        val entry = a.profile(id).entries.single()
        assertEquals("Keep", entry.note.en)
        assertTrue(entry.revision > conflict.remote.entries.single().revision)
        assertTrue(b.db.journal().pending(id).isEmpty())
    }

    @Test
    fun mismatchedReceiptDoesNotRetirePendingEdit() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val first = a.profile(id).entries.single()
        a.update(id, Change.Save(first.copy(note = LocalName("Committed once"))))
        val failed = object : Remote by remote {
            override suspend fun events(id: String, since: Long, through: Long) =
                remote.events(id, since, through).map { receipt ->
                    receipt.copy(afterJson = (receipt.afterJson.fields() + ("amount" to 1L)).json())
                }
        }
        assertTrue(runCatching { SyncEngine(a.db, owner, failed).sync() }.isFailure)
        assertEquals(1, a.db.journal().pending(id).size)
        assertEquals(1L, a.db.sync().metadata(id)?.generation)
        a.restart()
        a.sync()
        assertEquals(2, remote.commits.size)
        assertTrue(a.db.journal().pending(id).isEmpty())
        b.sync()
        assertEquals("Committed once", b.profile(id).entries.single().note.en)
    }

    @Test
    fun staleGrantCannotCancelOtherRevocationsOrReopenWithOlderVersion() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val first = guest(uploadOrigin())
        val secondId = a.signedIn.create("Another", MoneyUnit.USD, "Cash", 0)
        val second = guest(a.profile(secondId))
        a.engine.link(a.profile(secondId))
        a.sync()
        b.sharedSync(first)
        b.sharedSync(second)
        val stamps = b.db.sync().binding(first.profile)?.stamps
        b.db.sync().block(first.uid, owner, first.profile)
        val removed = second.copy(active = false, changed = 2_000)
        assertTrue(b.db.authorizeMemberships(first.uid, listOf(first, removed)) { true }.isEmpty())
        b.restart()
        assertTrue(b.other.profiles.first().isEmpty())
        val stale = second.copy(changed = 1_500)
        assertTrue(b.db.authorizeMemberships(first.uid, listOf(first, stale)) { true }.isEmpty())
        assertTrue(b.other.profiles.first().isEmpty())
        val renewed = first.copy(changed = 3_000)
        b.db.authorizeMemberships(first.uid, listOf(renewed, removed)) { true }
        assertEquals(first.profile, b.other.profiles.first().single().id)
        assertEquals(stamps, b.db.sync().binding(first.profile)?.stamps)
    }

    @Test
    fun staleHeaderCannotReplaceInitialTokenAfterLostAcknowledgement() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val original = localExpense()
        val id = original.id
        a.signedIn.claim(original)
        repeat(3) { a.update(id, Change.Save(original.entries.single().extra("Offline $it", 100L))) }
        val source = a.profile(id)
        a.engine.link(source)
        // The background worker fetched empty heads before the foreground upload took the lock.
        val stale = remote.heads()
        remote.dropNextAck = true
        assertTrue(runCatching { a.sync() }.isFailure)
        assertEquals(INITIAL_UPLOAD_COUNT, remote.heads().getValue(id).count)
        a.update(id, Change.Rename("Edited while offline"))
        // A stale attempt may fail. It must never overwrite the first operation's only receipt key.
        runCatching { a.engine.reconcile(stale) }
        a.restart()
        a.sync()
        b.sync()
        assertEquals(2, remote.commits.size)
        assertEquals("Edited while offline", b.profile(id).name.en)
        assertEquals(source.balances, b.profile(id).balances)
        assertEquals(4, b.db.journal().portableHistory(id).size)
    }

    @Test
    fun interruptedRestoredProfileCannotPostMissingSlotsOnAnotherInstall() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val profile = syntheticLedger(a.db)
        val backup = backupFixture(a.db, profile)
        val id = RestoreStore(a.db, owner).restore(backup, "Imported")
        val imported = a.profile(id)
        assertTrue(remote.heads().isEmpty())
        a.engine.link(imported)
        remote.dropNextAck = true
        assertTrue(runCatching { a.sync() }.isFailure)
        // A partial ledger may contain a schedule with some original posting slots still missing.
        assertEquals(INITIAL_UPLOAD_COUNT, remote.heads().getValue(id).count)
        assertTrue(runCatching { b.sync() }.isFailure)
        assertTrue(remote.pulls.isEmpty())
        assertTrue(b.signedIn.profiles.first().isEmpty())
        assertEquals(0, b.signedIn.postDue(java.time.Instant.parse("2024-05-01T00:00:00Z")))
        a.restart()
        a.sync()
        b.sync()
        b.restart()
        val downloaded = b.profile(id)
        assertEquals(imported.balances, downloaded.balances)
        assertEquals(imported.entries, downloaded.entries)
        assertEquals(imported.trash, downloaded.trash)
        assertEquals(imported.skips, downloaded.skips)
        assertEquals(0, b.signedIn.postDue(java.time.Instant.parse("2024-05-01T00:00:00Z")))
        assertEquals(backup.events.size, a.db.journal().portableHistory(id).count { it.generation == -1L })
    }

    @Test
    fun boundedInitialSyncResumesRepeatedDropsAndThenReadsOnlyDelta() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val original = localExpense()
        val id = original.id
        a.db.withTransaction {
            val template = a.db.ledger().entries(id).single()
            repeat(599) {
                a.db.sync().addEntry(template.copy(id = UUID.randomUUID().toString(), note = "Row $it"))
            }
        }
        a.signedIn.claim(original)
        a.engine.link(a.profile(id))
        repeat(3) {
            remote.dropNextAck = true
            assertTrue(runCatching { a.sync() }.isFailure)
            assertEquals(it, a.db.sync().deltas(id).size)
            a.restart()
        }
        a.sync()
        assertEquals(200, remote.commits.size)
        assertTrue(a.db.sync().deltas(id).isEmpty())
        b.sync()
        val received = b.profile(id)
        assertEquals(600, received.entries.size)
        assertEquals(10_000L - 600L * 750L, received.balances.getValue(MoneyUnit.USD))
        assertEquals(600, b.db.journal().portableHistory(id).size)
        val first = received.entries.first()
        b.update(id, Change.Save(first.copy(note = LocalName("Only this row"))))
        b.sync()
        remote.pulls.clear()
        val sql = a.db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER reject_reset BEFORE DELETE ON entries BEGIN SELECT RAISE(ABORT, 'reset'); END")
        sql.execSQL("CREATE TABLE touched(id TEXT)")
        sql.execSQL("CREATE TRIGGER count_patch AFTER UPDATE ON entries BEGIN INSERT INTO touched VALUES (NEW.id); END")
        a.sync()
        sql.query("SELECT id FROM touched").use {
            assertEquals(1, it.count)
            assertTrue(it.moveToFirst())
            assertEquals(first.id, it.getString(0))
        }
        assertEquals(setOf("profiles_$id", "entries_${first.id}"), remote.pulls.single().keys)
        assertEquals(200L, remote.pulls.single().since)
        assertEquals("Only this row", a.profile(id).entries.single { it.id == first.id }.note.en)
        a.sync()
        assertEquals(1, remote.pulls.size)
    }

    @Test
    fun sameCountEditsRemainReadableIfMemberIsRevokedMidUpload() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val original = localExpense()
        val id = original.id
        a.signedIn.claim(original)
        repeat(5) { a.update(id, Change.Save(original.entries.single().extra("Old $it", 10L))) }
        val source = a.profile(id)
        a.engine.link(source)
        a.sync()
        val grant = guest(source).copy(rights = setOf(Right.VIEW, Right.EDIT_OTHERS))
        b.sharedSync(grant)
        for (entry in source.entries) {
            val shown = b.other.profiles.first().single()
            b.other.change(shown, Change.Save(entry.copy(note = LocalName("Revised"))))
        }
        val pending = b.db.sync().observe(grant.uid).first().pendingRevisions()
        val prior = remote.heads().getValue(id)
        remote.dropNextAck = true
        assertTrue(runCatching { b.sharedSync(grant) }.isFailure)
        assertEquals(prior.count, remote.heads().getValue(id).count)
        assertEquals(pending, b.db.sync().observe(grant.uid).first().pendingRevisions())
        val revoked = grant.copy(active = false, changed = 2_000)
        b.db.authorizeMemberships(grant.uid, listOf(revoked)) { true }
        b.restart()
        assertTrue(b.other.profiles.first().isEmpty())
        assertEquals(6, b.db.journal().pending(id).size)
        a.sync()
        val partial = a.profile(id)
        assertEquals(3, partial.entries.count { it.note.en == "Revised" })
        assertEquals(source.balances, partial.balances)
        val renewed = grant.copy(changed = 3_000)
        b.db.authorizeMemberships(grant.uid, listOf(renewed)) { true }
        b.sharedSync(renewed)
        assertTrue(b.db.sync().observe(grant.uid).first().pendingRevisions().isEmpty())
        a.sync()
        assertEquals(6, a.profile(id).entries.count { it.note.en == "Revised" })
        assertEquals(prior.generation + 2, remote.heads().getValue(id).generation)
    }

    @Test
    fun fiftyThousandRowPlanAndCheckpointsSurviveDatabaseReopen() = runBlocking(Dispatchers.IO) {
        val id = a.signedIn.create("Many", MoneyUnit.USD, "Card", 0)
        val binding = Binding(id, owner, linked = true)
        val records = linkedMapOf<String, Fields>("profiles_$id" to mapOf("id" to id))
        repeat(50_000) {
            val key = UUID.randomUUID().toString()
            records["entries_$key"] = mapOf("id" to key, "amount" to (it + 1L))
        }
        repeat(700) {
            val key = UUID.randomUUID().toString()
            records["accounts_$key"] = mapOf("id" to key, "opening" to 0L)
        }
        val plan = UploadPlan(binding, records, emptyList(), true, 1L)
        var seen = 0
        var batches = 0
        do {
            val batch = plan.next()
            assertEquals(if (batch.attemptedRevision > 0) records.size else INITIAL_UPLOAD_COUNT, batch.count)
            assertTrue(batch.changes.size <= 68)
            seen += batch.changes.size - 1
            batches++
        } while (batch.attemptedRevision != 1L)
        assertEquals(16_677, batches)
        assertEquals(records.size - 1, seen)
        val baseline = plan.compact()
        assertTrue(baseline.length > 4 * 1024 * 1024)
        val prior = binding.copy(stamps = baseline, attemptedStamps = baseline + "suffix")
        a.db.sync().put(prior)
        a.restart()
        assertEquals(prior, a.db.sync().binding(id))
        assertTrue(a.db.sync().observe(owner).first().single().binding.stamps.isEmpty())
        val key = records.keys.first { it.startsWith("entries_") }
        records[key] = records.getValue(key) + ("amount" to 400L)
        val next = UploadPlan(prior.copy(generation = 1L), records, emptyList(), true, 2L).next()
        assertEquals(setOf(key, "profiles_$id"), next.changes.keys)
        assertEquals(2L, next.attemptedRevision)
    }

    @Test fun collidingWalletNamesDoNotPutIndependentPostingsUpForDeletion() = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val first = a.update(id, Change.Wallet(null, "Cash", 0L, MoneyUnit.USD))
            .accounts.single { it.name.en == "Cash" }
        val local = b.update(id, Change.Wallet(null, "CASH", 0L, MoneyUnit.USD))
        val second = local.accounts.single { it.name.en == "CASH" }
        val draft = local.entries.single()
        b.update(id, Change.Save(draft.extra("Independent", 125L)))
        b.update(id, Change.Save(draft.extra("New wallet", 75L).copy(accountId = second.id)))
        a.sync()
        val collision = b.engine.sync().single()
        assertTrue(collision.renameRequired)
        assertEquals(setOf("accounts_${first.id}", "accounts_${second.id}"), collision.keys)
        for (keep in listOf(false, true)) {
            assertTrue(runCatching { b.engine.resolve(collision, keep) }.isFailure)
        }
        b.restart()
        assertEquals(2, b.db.journal().pending(id).size)
        b.update(id, Change.Wallet(second.id, "Travel", 0L, MoneyUnit.USD))
        b.sync()
        a.sync()
        for (device in listOf(a, b)) {
            val profile = device.profile(id)
            assertEquals(3, profile.accounts.size)
            assertEquals(3, profile.entries.size)
            assertEquals(9_050L, profile.balances.getValue(MoneyUnit.USD))
            assertEquals(second.id, profile.entries.single { it.note.en == "New wallet" }.accountId)
            assertTrue(device.db.journal().pending(id).isEmpty())
        }
    }

    @Test fun opposingArchivesKeepLocalWalletAndIndependentExpense() = competingArchives(true)
    @Test fun opposingArchivesKeepServerWalletAndIndependentExpense() = competingArchives(false)

    private fun competingArchives(keepLocal: Boolean) = runBlocking(Dispatchers.IO) {
        remote.journaled = true
        val id = paired()
        val renamed = "A".repeat(24) + "💰"
        a.update(id, Change.Rename(renamed))
        val start = a.update(id, Change.Wallet(null, "Cash", 0L, MoneyUnit.USD))
        a.sync()
        b.sync()
        val card = start.entries.single().accountId
        val cash = start.accounts.single { it.id != card }.id
        val income = start.activeCategories.filter { it.kind == Kind.INCOME }
        a.update(id, Change.ArchiveWallet(card, true))
        a.update(id, Change.Group(income.first().copy(archived = true)))
        b.update(id, Change.ArchiveWallet(cash, true))
        b.update(id, Change.Group(income.last().copy(archived = true)))
        b.update(id, Change.Save(start.entries.single().extra("Independent", 125L)))
        a.sync()
        val conflict = b.engine.sync().single()
        assertEquals(setOf("accounts_$card", "accounts_$cash", "categories_${income.first().id}",
            "categories_${income.last().id}"), conflict.keys)
        b.engine.resolve(conflict, keepLocal)
        b.restart()
        b.sync()
        a.sync()
        for (device in listOf(a, b)) {
            val result = device.profile(id)
            assertEquals(if (keepLocal) card else cash, result.activeAccounts.single().id)
            assertEquals(if (keepLocal) income.first().id else income.last().id,
                result.activeCategories.single { it.kind == Kind.INCOME }.id)
            assertEquals(9_125L, result.balances.getValue(MoneyUnit.USD))
            val entry = result.entries.single { it.note.en == "Independent" }
            assertEquals(1, device.db.journal().history(id, entry.id).first().size)
        }
        val copy = b.signedIn.profiles.first().single { it.id != id }
        assertEquals("A".repeat(24) + " · " + copy.id.take(8), copy.name.en)
    }

    private suspend fun verifyConflict(keepLocal: Boolean) {
        val id = paired()
        suspend fun edit(device: Device, note: String, value: Long) {
            val entry = device.profile(id).entries.single()
            device.update(id, Change.Save(entry.copy(note = LocalName(note), amount = value,
                quotes = mapOf(MoneyUnit.USD to Quote(value + 100L)))))
        }
        edit(a, "A", 800L)
        edit(b, "B", 900L)
        a.sync()
        assertEquals(1, b.engine.sync().size)
        assertEquals("B", b.profile(id).entries.single().note.en)
        b.restart()
        val engine = b.engine
        val conflict = engine.sync().single()
        assertEquals(id, conflict.profileId)
        assertEquals("B", conflict.local.entries.single().note.en)
        assertEquals("A", conflict.remote.entries.single().note.en)
        engine.resolve(conflict, keepLocal)
        b.sync()
        a.sync()
        val winningNote = if (keepLocal) "B" else "A"
        assertEquals(winningNote, a.profile(id).entries.single().note.en)
        assertEquals(winningNote, b.profile(id).entries.single().note.en)
        b.restart()
        val copies = b.signedIn.profiles.first()
        assertEquals(2, copies.size)
        assertEquals(setOf("A" to 800L, "B" to 900L), copies.map {
            val retained = it.entries.single()
            retained.note.en to retained.amount
        }.toSet())
        assertEquals(setOf(9_000L, 9_100L), copies.map { it.balances.getValue(MoneyUnit.USD) }.toSet())
        assertEquals(1, a.signedIn.profiles.first().size)
        assertEquals(setOf(id), remote.heads().keys)
        assertTrue(b.local.profiles.first().isEmpty())
        assertTrue(b.other.profiles.first().isEmpty())
    }
}

/** Models per-row generations, compare-and-set and a lost response *after* an atomic commit. */
internal class RecordingRemote : Remote {
    fun versioned(id: String): Map<String, Pair<Long, Fields>> = records.getValue(id).toMap()
    data class Pull(val since: Long, val keys: Set<String>)
    private val heads = MutableStateFlow<Map<String, Head>>(emptyMap())
    private val records = mutableMapOf<String, MutableMap<String, Pair<Long, Fields>>>()
    val commits = mutableListOf<Set<String>>()
    val pulls = mutableListOf<Pull>()
    override var journaled = false
    private val history = mutableListOf<LedgerEvent>()
    var dropNextAck = false
    var breakAccountLink = false
    var corrupted = false

    override fun watch(): Flow<Map<String, Head>> = heads
    override suspend fun heads() = heads.value
    override suspend fun admin() = true
    override suspend fun events(id: String, since: Long, through: Long) =
        history.filter { it.profileId == id && it.generation > since && it.generation <= through }

    /** A second user's view of the same records. Access changes do not advance financial generations. */
    fun asMember(grant: Participant, denied: Boolean): Remote = object : Remote by this {
        override val member = grant
        override suspend fun admin() = false
        override suspend fun canCreate() = false
        override suspend fun heads() = mapOf(grant.profile to
            this@RecordingRemote.heads().getValue(grant.profile).copy(member = grant))

        override suspend fun rows(id: String, head: Head, since: Long): Records {
            check(id == grant.profile && head.member == grant)
            return this@RecordingRemote.rows(id, head.copy(member = null), since)
        }

        override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head {
            check(id == grant.profile)
            if (denied) throw SecurityException("Access changed while offline")
            return commit(grant.uid, id, base, operation, count, changes).copy(member = grant)
        }
    }

    override suspend fun rows(id: String, head: Head, since: Long): Map<String, Fields> {
        check(heads.value[id] == head)
        val result = records.getValue(id).filterValues { it.first > since }.mapValues { (key, row) ->
            if (breakAccountLink && key.startsWith("entries_") && row.second.isNotEmpty()) {
                corrupted = true
                row.second + ("accountId" to UUID.randomUUID().toString())
            } else row.second
        }
        pulls.add(Pull(since, result.keys.toSet()))
        return result
    }

    override suspend fun push(
        id: String, base: Long, operation: String, count: Int, changes: Map<String, Fields>
    ): Head = commit("owner-A", id, base, operation, count, changes)

    private fun commit(
        uid: String, id: String, base: Long, operation: String, count: Int, changes: Records
    ): Head {
        val previous = heads.value[id]
        val next = Head(base + 1, operation, count)
        if (previous == next) return next
        check((previous?.generation ?: 0L) == base)
        check(changes["profiles_$id"]?.isNotEmpty() == true)
        val rows = records[id].orEmpty().toMutableMap()
        changes.forEach { (key, data) -> rows[key] = next.generation to data.toMap() }
        check(count == INITIAL_UPLOAD_COUNT || count == rows.values.count { it.second.isNotEmpty() })
        if (journaled) {
            val entries = changes.filterKeys { it.startsWith("entries_") }
            check(entries.size <= 3)
            for ((key, data) in entries) {
                val before = records[id]?.get(key)?.second
                history += LedgerEvent("${operation}_${key.removePrefix("entries_")}", id, key.removePrefix("entries_"),
                    uid, "", next.generation, before?.json(), data.json(), next.generation)
            }
        }
        records[id] = rows
        commits.add(changes.keys.toSet())
        heads.value = heads.value + (id to next)
        if (dropNextAck) {
            dropNextAck = false
            throw IOException("Injected disconnect after commit")
        }
        return next
    }
}
