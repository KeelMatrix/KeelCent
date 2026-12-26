package io.github.keelmatrix.keelcent.cloud

import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import io.github.keelmatrix.keelcent.BuildConfig
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** One opt-in phase per process. A dedicated Room file keeps the app database out of this test. */
@RunWith(AndroidJUnit4::class)
class DeviceSyncTest {
    @Test
    fun validate() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("phase"))
        val phase = requireNotNull(args.getString("phase"))
        val fixture = requireNotNull(args.getString("profile"))
        val project = requireNotNull(args.getString("project"))
        val id = args.getString("id")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val variant = when (phase) {
            "seed", "first", "second", "verify", "publish" -> "debug"
            "offline", "resume", "local", "server", "listen", "signout", "signedout" -> "debug2"
            else -> error("Unknown validation phase")
        }
        require(BuildConfig.DEBUG && BuildConfig.CLOUD_CONFIGURED)
        require(context.packageName == "io.github.keelmatrix.keelcent.$variant")
        require(BuildConfig.APPLICATION_ID == context.packageName)
        require(fixture.matches(Regex("M4-validation-[0-9a-f]{16}")))
        require(project.matches(Regex("[a-z][a-z0-9-]*-dev(-[a-z0-9-]+)?")))
        require(FirebaseApp.getInstance().options.projectId == project)
        if (phase == "seed") require(id == null) else require(id != null && UUID.fromString(id).toString() == id)

        // No tokens, user IDs, paths or authentication error messages in instrumentation results.
        try {
            runBlocking(Dispatchers.IO) {
                withTimeout(90_000L) {
                    val db = KeelDatabase.open(context, "$fixture.db")
                    try {
                        validatePhase(context, db, phase, fixture, id)
                    } finally {
                        db.close()
                    }
                }
            }
        } catch (failure: Exception) {
            val line = failure.stackTrace.firstOrNull { it.fileName == "DeviceSyncTest.kt" }?.lineNumber
            val code = (failure as? FirebaseFirestoreException)?.code?.name.orEmpty()
            val type = failure.javaClass.simpleName
            throw AssertionError("Device validation $phase failed at $line ($type $code)")
        }
    }

    private suspend fun validatePhase(context: Context, db: KeelDatabase, phase: String, fixture: String, id: String?) {
        val auth = FirebaseAuth.getInstance()
        CloudAuth(auth).use { session ->
            if (phase == "signedout") {
                check(auth.currentUser == null && session.user.value == null)
                check(db.sync().binding(requireNotNull(id))?.linked == true)
                check(LedgerStore(db).profiles.first().isEmpty())
                return
            }
            val uid = checkNotNull(session.user.value).uid
            val store = LedgerStore(db, uid)
            val firestore = FirebaseFirestore.getInstance()
            firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
            val transport = FirestoreRemote(firestore, auth, uid)
            val key = if (phase == "seed") {
                check(transport.admin() && db.ledger().profiles().isEmpty())
                val created = store.create(fixture, MoneyUnit.USD, "Card", 10_000L)
                InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
                    putString("stream", "\nM4_ID=$created\n")
                })
                created
            } else requireNotNull(id)
            val remote = FixtureRemote(transport, key, fixture)
            val engine = SyncEngine(db, uid, remote) { auth.currentUser?.uid == uid }
            val run = Validation(db, store, key, fixture, engine)
            when (phase) {
                "seed" -> {
                    check(remote.heads().isEmpty())
                    run.seed()
                    val initial = remote.heads().getValue(key)
                    check(initial.generation == 1L)
                    run.sync()
                    check(remote.heads().getValue(key) == initial)
                }
                "offline" -> {
                    check(db.ledger().profiles().isEmpty())
                    run.sync()
                    run.checkCurrent(625)
                    firestore.disableNetwork().await()
                    run.edit(675)
                    val failure = runCatching { engine.sync() }.exceptionOrNull()
                    check(failure is FirebaseFirestoreException &&
                        failure.code == FirebaseFirestoreException.Code.UNAVAILABLE)
                    run.checkCurrent(675, pending = true)
                    // Leave this process offline until the instrumentation runner exits.
                }
                "resume" -> {
                    run.checkCurrent(675, pending = true)
                    firestore.enableNetwork().await()
                    run.sync()
                    run.checkCurrent(675)
                }
                "first" -> run.publish(675, 725)
                "local" -> run.conflict(675, 775, 725, keepLocal = true)
                "second" -> run.publish(775, 825)
                "server" -> run.conflict(775, 875, 825, keepLocal = false)
                "verify" -> {
                    val head = remote.watch().first().getValue(key)
                    check(head == remote.heads().getValue(key))
                    run.sync()
                    run.checkCurrent(825)
                    check(store.profiles.first().size == 1)
                }
                "listen", "publish" -> autoRoundTrip(context, db, uid, key, remote, run, phase == "publish")
                "signout" -> {
                    run.checkCurrent(825)
                    run.checkCopies(setOf(725L, 875L))
                    session.signOut(context)
                    check(auth.currentUser == null && session.user.value == null)
                    check(LedgerStore(db).profiles.first().isEmpty())
                    check(db.sync().binding(key)?.linked == true)
                    return
                }
            }
            check(auth.currentUser?.uid == uid)
            check(LedgerStore(db).profiles.first().isEmpty())
            check(LedgerStore(db, "isolated-other-user").profiles.first().isEmpty())
        }
    }

    /** Both real sessions must use their own Room observer and Firestore listener.
     * No explicit engine synchronization, app database, real worker or change to sync preferences.
     */
    private suspend fun autoRoundTrip(
        context: Context, db: KeelDatabase, uid: String, key: String, remote: Remote,
        ledger: Validation, publisher: Boolean
    ) = withContext(Dispatchers.Main) {
        ledger.checkCurrent(825)
        val base = db.sync().observe(uid).first().single().binding
        check(base.profileId == key && base.conflictAt == null)
        val generation = MutableStateFlow(0L)
        val scoped = object : Remote by remote {
            override fun watch() = remote.watch().onEach { generation.value = it.getValue(key).generation }
        }
        val job = Job(coroutineContext[Job])
        var scheduled = false
        val session = CloudSession(
            context.applicationContext as Application, db, CoroutineScope(coroutineContext + job),
            onSession = { check(it == uid) },
            remoteFor = { firebase, owner ->
                check(firebase.currentUser?.uid == uid && owner == uid)
                scoped
            },
            scheduleRetry = { _, owner -> check(owner == uid); scheduled = true }
        )
        suspend fun accepted(step: Long) {
            val target = base.generation + step
            generation.first { it >= target }
            db.sync().observe(uid).first { states ->
                val state = states.single()
                check(state.binding.profileId == key && state.binding.conflictAt == null)
                state.binding.generation >= target && state.binding.acknowledged == state.revision
            }
        }
        try {
            accepted(0)
            while (session.status.syncing || !session.status.admin) delay(50)
            check(!session.status.paused && generation.value == base.generation)
            if (publisher) {
                ledger.edit(925)
            } else {
                InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
                    putString("stream", "\nM4_LISTENING\n")
                })
                accepted(1)
                ledger.checkCurrent(925)
                ledger.edit(825)
            }
            accepted(2)
            ledger.checkCurrent(825)
            while (session.status.syncing || session.status.pending != 0) delay(50)
            val final = session.status
            check(scheduled && final.linked == setOf(key) && final.lastSuccess != null)
            check(!final.failed && final.conflicts.isEmpty() && final.storedConflicts == 0)
        } finally {
            session.close()
            job.cancelAndJoin()
        }
    }
}

/** No account, network, app database or installation settings are used in this check. */
@RunWith(AndroidJUnit4::class)
class DeviceOfflineTest {
    private suspend fun <T> withFile(context: Context, file: String, block: suspend (KeelDatabase) -> T): T {
        val db = KeelDatabase.open(context, file)
        return try { block(db) } finally { db.close() }
    }

    @Test
    fun exactAmountsAcrossReopen() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "offline-fixture"
        val name = "test-" + UUID.randomUUID().toString().take(16)
        val file = "$name.db"
        // Acknowledge the initial snapshot only. Keep subsequent edits entirely in Room.
        val transport = object : Remote {
            override suspend fun admin() = true
            override fun watch() = flowOf(emptyMap<String, Head>())
            override suspend fun heads() = emptyMap<String, Head>()
            override suspend fun rows(id: String, head: Head, since: Long): Records = error("Unexpected read")
            override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head {
                check(base == 0L && changes.size == count && changes.values.count { it["kind"] == "TRANSFER" } == 1)
                return Head(1, operation, count)
            }
        }
        try {
            val id = withFile(context, file) { db ->
                val device = LedgerStore(db)
                val key = device.create(name, MoneyUnit.USD, "Card", 10_000L)
                val store = LedgerStore(db, owner)
                check(store.profiles.first().isEmpty())
                store.claim(device.profiles.first().single())
                check(device.profiles.first().isEmpty())
                val ledger = Validation(db, store, key, name, SyncEngine(db, owner, transport))
                ledger.seed()
                ledger.edit(675)
                key
            }
            withFile(context, file) { db ->
                val store = LedgerStore(db, owner)
                Validation(db, store, id, name, SyncEngine(db, owner, transport)).checkCurrent(675, pending = true)
                check(LedgerStore(db).profiles.first().isEmpty())
                check(LedgerStore(db, "another-fixture").profiles.first().isEmpty())
            }
        } finally {
            context.deleteDatabase(file)
        }
    }
}

/** Filter before reconciliation and reject any attempt to read or write another profile. */
private class FixtureRemote(
    private val source: Remote, private val id: String, private val name: String
) : Remote by source {
    override suspend fun heads() = source.heads().filterKeys { it == id }
    override fun watch() = source.watch().map { heads -> heads.filterKeys { it == id } }

    override suspend fun rows(id: String, head: Head, since: Long): Records {
        require(id == this.id)
        val records = source.rows(id, head, since)
        check(records.getValue("profiles_$id")["name"] == name)
        return records
    }

    override suspend fun push(id: String, base: Long, operation: String, count: Int, changes: Records): Head {
        require(id == this.id && changes.getValue("profiles_$id")["name"] == name)
        return source.push(id, base, operation, count, changes)
    }
}

private class Validation(
    private val db: KeelDatabase,
    private val store: LedgerStore,
    private val id: String,
    private val name: String,
    private val engine: SyncEngine
) {
    private val date = LocalDate.of(2026, 4, 4)
    private suspend fun current() = store.profiles.first().single { it.id == id && it.name.en == name }
    private suspend fun change(change: Change) = store.change(current(), change)

    suspend fun seed() {
        change(Change.Wallet(null, "Cash", 5_000L, MoneyUnit.KZT))
        val profile = current()
        val card = profile.accounts.single { it.unit == MoneyUnit.USD }
        val cash = profile.accounts.single { it.unit == MoneyUnit.KZT }
        val expense = Entry(
            id = "", kind = Kind.EXPENSE, amount = 625L, unit = MoneyUnit.EUR,
            quotes = mapOf(MoneyUnit.USD to Quote(750L, "1.2")),
            accountId = card.id, toAccountId = null, memberId = profile.members.single().id,
            category = profile.categories.first { it.icon == Symbol.GROCERIES },
            date = date, note = LocalName("Хлеб")
        )
        change(Change.Save(expense))
        change(Change.Save(expense.copy(unit = MoneyUnit.JPY, amount = 125L, quotes = emptyMap())))
        change(Change.Save(expense.copy(
            kind = Kind.TRANSFER, category = Category.TRANSFER, unit = MoneyUnit.USD,
            amount = 1_500L, toAccountId = cash.id, quotes = mapOf(MoneyUnit.KZT to Quote(750_000L))
        )))
        engine.link(current())
        sync()
        checkCurrent(625)
    }

    suspend fun sync() = check(engine.sync().isEmpty())

    suspend fun edit(value: Long) {
        val item = current().entries.single { it.unit == MoneyUnit.EUR }
        change(Change.Save(item.copy(amount = value, quotes = mapOf(MoneyUnit.USD to Quote(value * 6 / 5, "1.2")))))
    }

    suspend fun publish(before: Long, after: Long) {
        sync()
        checkCurrent(before)
        edit(after)
        sync()
        checkCurrent(after)
    }

    suspend fun conflict(before: Long, local: Long, server: Long, keepLocal: Boolean) {
        checkCurrent(before)
        edit(local)
        val conflict = engine.sync().single()
        check(conflict.profileId == id)
        validate(conflict.local, local)
        validate(conflict.remote, server)
        checkCurrent(local, pending = true)
        engine.resolve(conflict, keepLocal)
        sync()
        checkCurrent(if (keepLocal) local else server)
        checkCopies(if (keepLocal) setOf(server) else setOf(725L, local))
    }

    suspend fun checkCopies(expected: Set<Long>) {
        val copies = store.profiles.first().filterNot { it.id == id }
        check(copies.size == expected.size)
        for (amount in expected) {
            val copy = copies.single { profile -> profile.entries.single { it.unit == MoneyUnit.EUR }.amount == amount }
            check(db.sync().binding(copy.id)?.linked == false)
            validate(copy, amount)
        }
    }

    suspend fun checkCurrent(amount: Long, pending: Boolean = false) {
        val profile = current()
        validate(profile, amount)
        val binding = checkNotNull(db.sync().binding(id))
        check(binding.linked && (binding.acknowledged != profile.revision) == pending)
    }

    private fun validate(profile: Profile, amount: Long) {
        val converted = amount * 6 / 5
        check(profile.entries.size == 3)
        val row = profile.entries.single { it.unit == MoneyUnit.EUR }
        check(row.amount == amount && row.note.en == "Хлеб" && row.quotes[MoneyUnit.USD] == Quote(converted, "1.2"))
        check(profile.pending(MoneyUnit.USD) == 1 && profile.pending(MoneyUnit.KZT) == 0)
        check(profile.balances == mapOf(MoneyUnit.USD to 8_500L - converted, MoneyUnit.KZT to 755_000L))
        val month = profile.monthSummary(YearMonth.from(date))
        check(month.income == 0L && month.spent == converted && month.missingExpenses == 1)
        check(month.spendingByUnit == mapOf(MoneyUnit.EUR to amount, MoneyUnit.JPY to 125L))
    }
}
