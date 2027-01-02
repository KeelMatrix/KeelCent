package io.github.keelmatrix.keelcent.rates

import android.content.Context
import androidx.core.content.edit
import io.github.keelmatrix.keelcent.interfacePreferences
import io.github.keelmatrix.keelcent.personalPreferences
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_TABLE_BYTES = 512 * 1024
private const val MAX_WEEKS = 64
private const val HOUR = 3_600_000L

internal fun interface RateProvider {
    fun fetch(start: LocalDate, end: LocalDate): String
}

/** A request is always a public calendar window, never a transaction or a selected pair. */
internal object Frankfurter : RateProvider {
    override fun fetch(start: LocalDate, end: LocalDate): String {
        val url = URL("https://api.frankfurter.dev/v2/rates.csv?base=USD&from=$start&to=$end")
        val http = url.openConnection() as HttpsURLConnection
        try {
            http.connectTimeout = 6_000
            http.readTimeout = 8_000
            http.instanceFollowRedirects = false
            http.useCaches = false
            http.setRequestProperty("Accept", "text/csv")
            http.setRequestProperty("User-Agent", "KeelCent")
            if (http.responseCode != 200 || http.contentLengthLong > MAX_TABLE_BYTES) {
                throw IOException("Rates unavailable")
            }
            return http.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        require(length + n <= MAX_TABLE_BYTES)
                        append(buffer, 0, n)
                    }
                }
            }
        } finally {
            http.disconnect()
        }
    }
}

/**
 * Reusable private cache, independent of user identity and of the financial database.
 * Successful refreshes replace a complete week atomically. Historical quotes live on entries.
 */
internal class RateRepository(
    private val directory: File,
    private val provider: RateProvider,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val today: () -> LocalDate = { LocalDate.now() },
    private val interval: () -> Int = { 12 }
) {
    private val mutex = Mutex()
    private val failures = mutableMapOf<LocalDate, Long>()

    private data class Week(val end: LocalDate, val fetchedAt: Long, val rows: RateTable)

    private fun read(week: LocalDate): Week? {
        val file = File(directory, "$week.csv")
        if (!file.isFile || file.length() > MAX_TABLE_BYTES + 128) return null
        return try {
            file.bufferedReader().use { input ->
                val (end, timestamp) = input.readLine().split(',')
                val through = LocalDate.parse(end)
                require(through in week..week.plusDays(6))
                Week(through, timestamp.toLong(), parseTable(input.readText(), week.minusDays(7), through))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun save(week: LocalDate, through: LocalDate, fetchedAt: Long, csv: String) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("No private rate cache")
        val temp = File.createTempFile("rates", ".tmp", directory)
        try {
            temp.writeText("$through,$fetchedAt\n$csv")
            Files.move(temp.toPath(), File(directory, "$week.csv").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        directory.listFiles()?.filter { it.isFile && it.extension == "csv" }
            ?.sortedByDescending { it.lastModified() }?.drop(MAX_WEEKS)?.forEach { it.delete() }
    }

    /** Manual refresh bypasses the normal freshness check, never the transaction date. */
    suspend fun snapshot(date: LocalDate, automatic: Boolean, force: Boolean = false): RateSnapshot? =
        weekSnapshot(date, automatic, force)?.forDay(date)

    /** Keep the week's lookback for many read-only report days in the same provider window. */
    internal suspend fun weekSnapshot(date: LocalDate, automatic: Boolean, force: Boolean = false): RateSnapshot? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val currentDay = today()
                if (date > currentDay) return@withLock null
                val week = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val end = minOf(week.plusDays(6), currentDay)
                val time = now()
                var cached = read(week)
                val age = time - (cached?.fetchedAt ?: 0L)
                val fresh = cached != null && cached.end >= date && age >= 0 &&
                    (age < interval().coerceAtLeast(1) * HOUR || date < currentDay.minusDays(7))
                failures.entries.removeAll { time - it.value !in 0L..300_000L }
                var failed = failures.containsKey(week)
                if (force || automatic && !fresh && !failed) {
                    try {
                        val start = week.minusDays(7)
                        val csv = provider.fetch(start, end)
                        val rows = parseTable(csv, start, end)
                        save(week, end, time, csv)
                        failures.remove(week)
                        failed = false
                        cached = Week(end, time, rows)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failures[week] = time
                        failed = true
                    }
                }
                // The requested end date says nothing about which observations were published.
                // An adjacent week's lookback may contain a later publication or correction.
                // Keep each daily table intact so a cross always uses one provider observation.
                val sources = listOfNotNull(cached, read(week.plusWeeks(1)), read(week.minusWeeks(1)))
                val days = mutableMapOf<LocalDate, Week>()
                val eligible = week.minusDays(7)..date
                for (source in sources) for (day in source.rows.keys) {
                    if (day !in eligible) continue
                    val prior = days[day]
                    if (prior == null || source.fetchedAt > prior.fetchedAt) days[day] = source
                }
                val latest = days.keys.maxOrNull()?.let { days.getValue(it) } ?: sources.firstOrNull()
                latest?.let { RateSnapshot(date, it.fetchedAt,
                    days.mapValues { (day, source) -> source.rows.getValue(day) }, failed) }
            }
        }

    companion object {
        @Volatile private var instance: RateRepository? = null

        fun get(context: Context): RateRepository = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: RateRepository(File(app.noBackupFilesDir, "reference-rates"), Frankfurter,
                interval = { interval(app) }).also { instance = it }
        }

        private fun preferences(context: Context) =
            context.personalPreferences(context.interfacePreferences.getString("activeIdentity", null))

        fun interval(context: Context): Int = preferences(context).getInt("rateHours", 12)

        fun enabled(context: Context): Boolean = interval(context) > 0

        fun configure(context: Context, hours: Int) {
            require(hours in listOf(0, 6, 12, 24))
            preferences(context).edit { putInt("rateHours", hours) }
            RateWorker.schedule(context)
        }
    }
}
