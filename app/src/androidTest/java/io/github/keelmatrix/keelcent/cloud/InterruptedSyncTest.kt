package io.github.keelmatrix.keelcent.cloud

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.*
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Stop after the simulated server commits, before the app receives the acknowledgement. */
@RunWith(AndroidJUnit4::class)
class InterruptedSyncTest {
    @Test fun interruption() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("interruption")
        assumeTrue(mode == "stage" || mode == "verify")
        val fixture = requireNotNull(args.getString("fixture"))
        require(context.packageName == "io.github.keelmatrix.keelcent.debug2")
        require(fixture.matches(Regex("M9-[0-9a-f]{16}")))
        val name = "$fixture-sync.db"
        check(context.getDatabasePath(name).exists() == (mode == "verify"))
        val db = KeelDatabase.open(context, name)
        try {
            runBlocking(Dispatchers.IO) {
                val uid = "synthetic-owner"
                val store = LedgerStore(db, uid)
                // Independent test-only receipt, committed outside the application's Room transactions.
                val sql = db.openHelper.writableDatabase
                if (mode == "stage") {
                    sql.execSQL("CREATE TABLE simulated_server(pid TEXT PRIMARY KEY, token TEXT, n INTEGER, entry TEXT, payload TEXT)")
                    store.create(fixture, MoneyUnit.USD, "Synthetic", 800)
                }
                val profile = store.profiles.first().single()
                check(profile.name.en == fixture)
                val remote = object : Remote {
                    override val journaled = true
                    override suspend fun admin() = true
                    override fun watch() = flowOf(emptyMap<String, Head>())
                    override suspend fun heads(): Map<String, Head> =
                        sql.query("SELECT pid,token,n FROM simulated_server").use {
                            if (!it.moveToFirst()) emptyMap()
                            else mapOf(it.getString(0) to Head(1L, it.getString(1), it.getInt(2)))
                        }

                    override suspend fun rows(id: String, head: Head, since: Long): Records =
                        error("Unexpected download of our own operation")

                    override suspend fun events(id: String, since: Long, through: Long): List<LedgerEvent> {
                        check(id == profile.id && since == 0L && through == 1L)
                        return sql.query("SELECT token,entry,payload FROM simulated_server").use {
                            check(it.count == 1 && it.moveToFirst())
                            val entry = it.getString(1)
                            listOf(LedgerEvent("${it.getString(0)}_$entry", id, entry, uid, "", 1L, null, it.getString(2), 1L))
                        }
                    }

                    override suspend fun push(
                        id: String, base: Long, operation: String, count: Int, changes: Records
                    ): Head {
                        check(mode == "stage" && id == profile.id && base == 0L && count == changes.size)
                        check(db.sync().metadata(id)?.pendingToken == operation)
                        val queued = db.journal().pending(id).single()
                        val payload = changes.getValue("entries_${queued.entryId}")
                        check(payload == queued.afterJson.fields())
                        sql.execSQL("INSERT INTO simulated_server VALUES (?,?,?,?,?)",
                            arrayOf<Any>(id, operation, count, queued.entryId, payload.json()))
                        runner.sendStatus(1, Bundle().apply { putString("stream", "\nM9_UNCOMMITTED\n") })
                        delay(90_000)
                        error("Timed out waiting for forced process termination")
                    }
                }
                val engine = SyncEngine(db, uid, remote)
                if (mode == "stage") {
                    engine.link(profile)
                    store.change(profile, Change.Save(Entry("", Kind.EXPENSE, 125,
                        profile.categories.first { it.kind == Kind.EXPENSE }, profile.accounts.single().id,
                        null, profile.members.single().id, LocalDate.of(2024, 2, 29), LocalName("Offline"),
                        unit = MoneyUnit.USD)))
                    engine.sync()
                    error("Unexpected acknowledgement")
                }
                val id = profile.id
                val before = checkNotNull(db.sync().metadata(id))
                check(before.generation == 0L && before.pendingToken == remote.heads().getValue(id).operation)
                val entry = profile.entries.single()
                check(entry.amount == 125L && db.journal().pending(id).single().entryId == entry.id)
                repeat(2) { check(engine.sync().isEmpty()) }
                val after = checkNotNull(db.sync().metadata(id))
                check(after.generation == 1L && after.historyCursor == 1L && after.pendingToken == null)
                check(after.acknowledged == profile.revision && db.journal().pending(id).isEmpty())
                val receipt = db.journal().portableHistory(id).single()
                check(receipt.eventId == "${before.pendingToken}_${entry.id}" && receipt.generation == 1L)
                val recovered = store.profiles.first().single()
                check(recovered.entries.single() == entry && recovered.balances[MoneyUnit.USD] == 675L)
            }
        } finally {
            db.close()
        }
        if (mode == "verify") check(context.deleteDatabase(name))
    }
}
