package io.github.keelmatrix.keelcent.portability

import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.data.HistoryFilter
import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Kill the test process between writing the complete private archive and opening its destination. */
@RunWith(AndroidJUnit4::class)
class InterruptedBackupTest {
    @Test fun interruption() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("interruption")
        assumeTrue(mode == "stage" || mode == "verify")
        val fixture = requireNotNull(args.getString("fixture"))
        require(context.packageName.endsWith(".debug2") && fixture.matches(Regex("M9-[0-9a-f]{16}")))
        val name = "$fixture-backup.db"
        val scratch = File(context.cacheDir, "$fixture-stage")
        val target = File(context.cacheDir, "invitation-qr/$fixture.json")
        check(!target.exists() && context.getDatabasePath(name).exists() == (mode == "verify"))
        if (mode == "stage") {
            check(scratch.mkdir())
            check(target.parentFile!!.let { it.isDirectory || it.mkdirs() })
        }
        check(scratch.list()?.isEmpty() == true)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".invitation-files", target)
        val db = KeelDatabase.open(context, name)
        try {
            runBlocking(Dispatchers.IO) {
                val ledger = LedgerStore(db)
                if (mode == "stage") ledger.create(fixture, MoneyUnit.USD, "Synthetic", 903)
                val profile = ledger.profiles.first().single()
                check(profile.name.en == fixture && profile.balances[MoneyUnit.USD] == 903L)
                val io = DocumentIO(context.contentResolver, scratch)
                val output = PortableStore(db, null, profile, { true })
                io.save(uri, output, HistoryFilter(), null) {
                    if (mode == "stage") {
                        check(!target.exists() && scratch.list()?.isEmpty() == true)
                        runner.sendStatus(1, Bundle().apply { putString("stream", "\nM9_UNCOMMITTED\n") })
                        CountDownLatch(1).await(90, TimeUnit.SECONDS)
                        error("Expected test process termination")
                    }
                    true
                }
                val restored = io.read(uri) { true }.snapshot.domain()
                check(restored.balances == profile.balances && restored.name == profile.name)
            }
        } finally {
            db.close()
        }
        if (mode == "verify") {
            check(context.deleteDatabase(name))
            check(target.delete() && scratch.delete())
        }
    }
}
