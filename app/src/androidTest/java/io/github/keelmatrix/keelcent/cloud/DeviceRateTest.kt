package io.github.keelmatrix.keelcent.cloud

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.data.Quote
import io.github.keelmatrix.keelcent.rates.Frankfurter
import io.github.keelmatrix.keelcent.rates.RateProvider
import io.github.keelmatrix.keelcent.rates.RateRepository
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in public reference lookup. No account, Room database or user cache is accessed. */
@RunWith(AndroidJUnit4::class)
class DeviceRateTest {
    @Test
    fun historicalReferenceRates() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("checkRates") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "rates-test-${UUID.randomUUID()}")
        val day = LocalDate.of(2025, 2, 28)
        try {
            runBlocking {
                val provider = RateProvider { start, end ->
                    check(start == LocalDate.of(2025, 2, 17) && end == LocalDate.of(2025, 3, 2))
                    Frankfurter.fetch(start, end)
                }
                val result = checkNotNull(RateRepository(directory, provider).snapshot(day, automatic = true))
                check(result.latest == day && !result.refreshFailed)
                val offline = RateRepository(directory, RateProvider { _, _ -> error("Unexpected download") })
                val saved = checkNotNull(offline.snapshot(day, automatic = false))
                check(saved.fetchedAt == result.fetchedAt)
                for (target in listOf(MoneyUnit.KZT, MoneyUnit.RUB, MoneyUnit.EUR)) {
                    val quote = checkNotNull(result.quote(100, MoneyUnit.USD, target))
                    check(quote.estimated && quote.effectiveDate == day && quote.amount > 0)
                    check(quote == saved.quote(100, MoneyUnit.USD, target))
                    check(Quote.decode(Quote.encode(mapOf(target to quote)))[target] == quote)
                }
                val cross = checkNotNull(saved.quote(100, MoneyUnit.RUB, MoneyUnit.KZT))
                check(cross.effectiveDate == day)
                val missing = RateRepository(directory, RateProvider { _, _ -> throw java.io.IOException() })
                val fallback = checkNotNull(missing.snapshot(day, automatic = false, force = true))
                check(fallback.refreshFailed && fallback.quote(100, MoneyUnit.RUB, MoneyUnit.KZT) == cross)
            }
        } finally {
            File(directory, "2025-02-24.csv").delete()
            directory.delete()
        }
    }
}
