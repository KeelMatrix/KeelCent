package io.github.keelmatrix.keelcent.storage

import android.content.Context
import androidx.work.*
import com.google.firebase.auth.FirebaseAuth
import io.github.keelmatrix.keelcent.BuildConfig
import io.github.keelmatrix.keelcent.cloud.LedgerWorker
import io.github.keelmatrix.keelcent.interfacePreferences
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** The same idempotent Room operation runs on foreground wakeup and after a sync. */
class RecurringWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val auth = if (BuildConfig.CLOUD_CONFIGURED) FirebaseAuth.getInstance() else null
        val uid = auth?.currentUser?.uid
        fun active() = auth?.currentUser?.uid == uid && app.interfacePreferences.getString("activeIdentity", null) == uid
        if (!active()) return Result.success()
        val now = Instant.now()
        return try {
            val email = auth?.currentUser?.email.orEmpty()
            val stores = listOfNotNull(KeelDatabase.instance(app), uid?.let { KeelDatabase.shared(app, it) })
            for (database in stores) {
                if (LedgerStore(database, uid, email).postDue(now, ::active) > 0 && uid != null && active())
                    LedgerWorker.schedule(app, uid)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(app: Context) {
            val request = PeriodicWorkRequestBuilder<RecurringWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork("recurring", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
