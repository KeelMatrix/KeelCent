package io.github.keelmatrix.keelcent.rates

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import io.github.keelmatrix.keelcent.BuildConfig
import io.github.keelmatrix.keelcent.cloud.LedgerWorker
import io.github.keelmatrix.keelcent.interfacePreferences
import io.github.keelmatrix.keelcent.storage.KeelDatabase
import io.github.keelmatrix.keelcent.storage.LedgerStore
import kotlinx.coroutines.CancellationException
import androidx.work.*
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class RateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!RateRepository.enabled(applicationContext)) return Result.success()
        val app = applicationContext
        val auth = if (BuildConfig.CLOUD_CONFIGURED) FirebaseAuth.getInstance() else null
        val uid = auth?.currentUser?.uid
        fun active() = auth?.currentUser?.uid == uid && app.interfacePreferences.getString("activeIdentity", null) == uid &&
            RateRepository.enabled(app)
        if (!active()) return Result.success()
        return try {
            val repository = RateRepository.get(app)
            val cache = mutableMapOf<LocalDate, RateSnapshot?>()
            var failed = false
            suspend fun fetch(day: LocalDate): RateSnapshot? {
                if (day !in cache) {
                    val rates = repository.snapshot(day, automatic = true)
                    if (rates == null || rates.refreshFailed) failed = true
                    cache[day] = rates
                }
                return cache[day]
            }
            if (!inputData.getBoolean(PENDING, false)) fetch(LocalDate.now())
            val email = auth?.currentUser?.email.orEmpty()
            for (db in listOfNotNull(KeelDatabase.instance(app), uid?.let { KeelDatabase.shared(app, it) })) {
                val count = LedgerStore(db, uid, email).completeRates(::active, ::fetch)
                if (count > 0 && uid != null && active()) LedgerWorker.schedule(app, uid)
            }
            if (failed && runAttemptCount < 3) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val PENDING = "pending-reference-rates"

        internal fun pending(context: Context) {
            if (!RateRepository.enabled(context)) return
            val work = OneTimeWorkRequestBuilder<RateWorker>()
                .setInputData(workDataOf(PENDING to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(PENDING, ExistingWorkPolicy.KEEP, work)
        }

        private const val JOB = "public-reference-rates"

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context.applicationContext)
            val hours = RateRepository.interval(context)
            if (hours == 0) {
                manager.cancelUniqueWork(JOB)
                manager.cancelUniqueWork(PENDING)
                return
            }
            val request = PeriodicWorkRequestBuilder<RateWorker>(hours.toLong(), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniquePeriodicWork(JOB, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
