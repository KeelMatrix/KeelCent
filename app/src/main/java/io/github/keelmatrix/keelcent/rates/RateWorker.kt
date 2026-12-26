package io.github.keelmatrix.keelcent.rates

import android.content.Context
import androidx.work.*
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class RateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!RateRepository.enabled(applicationContext)) return Result.success()
        val rates = RateRepository.get(applicationContext).snapshot(LocalDate.now(), automatic = true)
        return if ((rates?.latest == null || rates.refreshFailed) && runAttemptCount < 3) {
            Result.retry()
        } else Result.success()
    }

    companion object {
        private const val JOB = "public-reference-rates"

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context.applicationContext)
            val hours = RateRepository.interval(context)
            if (hours == 0) {
                manager.cancelUniqueWork(JOB)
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
