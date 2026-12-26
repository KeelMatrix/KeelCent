package io.github.keelmatrix.keelcent.portability

import android.os.Bundle
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.data.*
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Only for a dedicated instrumented process. Stop the package after the marker, then run verify. */
@RunWith(AndroidJUnit4::class)
class InterruptedRestoreTest {
    @Test fun interruption() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("interruption")
        assumeTrue(mode == "stage" || mode == "verify")
        val fixture = requireNotNull(args.getString("fixture"))
        require(context.packageName.endsWith(".debug2") && fixture.matches(Regex("M9-[0-9a-f]{16}")))
        val name = "$fixture-test.db"
        check(context.getDatabasePath(name).exists() == (mode == "verify"))
        val db = KeelDatabase.open(context, name)
        try {
            runBlocking(Dispatchers.IO) {
                val store = LedgerStore(db)
                if (mode == "stage") {
                    store.create(fixture, MoneyUnit.USD, "Synthetic", 800)
                    val p = store.profiles.first().single()
                    store.change(p, Change.Save(Entry("", Kind.EXPENSE, 125, p.categories.first { it.kind == Kind.EXPENSE },
                        p.accounts.single().id, null, p.members.single().id, LocalDate.of(2024, 2, 29),
                        LocalName("Original"), unit = MoneyUnit.USD)))
                }
                val original = store.profiles.first().single()
                check(original.name.en == fixture && original.balances[MoneyUnit.USD] == 675L)
                val file = ByteArrayOutputStream()
                PortableStore(db, null, original, { true }).write(file, HistoryFilter(), null)
                val archive = BackupJson.read(file.toByteArray().inputStream())
                val importer = RestoreStore(db, null)
                check(!importer.duplicate(archive))
                db.withTransaction {
                    val id = importer.restore(archive, "New")
                    check(importer.duplicate(archive) && db.journal().portableHistory(id).size == 1)
                    if (mode == "stage") {
                        runner.sendStatus(1, Bundle().apply { putString("stream", "\nM9_UNCOMMITTED\n") })
                        delay(90_000)
                        error("Timed out waiting for forced process termination")
                    }
                }
                check(store.profiles.first().let { rows -> rows.size == 2 && rows.all { it.balances == original.balances } })
                check(importer.duplicate(archive))
            }
        } finally {
            db.close()
        }
        if (mode == "verify") check(context.deleteDatabase(name))
    }
}
