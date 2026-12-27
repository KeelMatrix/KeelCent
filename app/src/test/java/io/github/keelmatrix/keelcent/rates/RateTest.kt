package io.github.keelmatrix.keelcent.rates

import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.data.Quote
import io.github.keelmatrix.keelcent.ui.ConversionDraft
import io.github.keelmatrix.keelcent.ui.QuoteInput
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RateTest {
    @get:Rule val storage = TemporaryFolder()

    private val friday = LocalDate.of(2025, 2, 28)
    private val sunday = friday.plusDays(2)
    private val monday = sunday.plusDays(1)
    private val usd = MoneyUnit.USD
    private val eur = MoneyUnit.EUR
    private val kzt = MoneyUnit.KZT
    private val rub = MoneyUnit.RUB
    private val jpy = MoneyUnit.JPY
    private val kwd = MoneyUnit.valueOf("KWD")
    private val header = "date,base,quote,rate\n"
    private val table = header + """
        $friday,USD,EUR,0.8
        $friday,USD,KZT,500.01
        $friday,USD,RUB,87.123
        $friday,USD,JPY,152.5
        $friday,USD,KWD,0.30865
        $friday,USD,UNKNOWN,0.001
        $monday,USD,KZT,600
    """.trimIndent()

    private fun rates(day: LocalDate = sunday) =
        RateSnapshot(day, 1L, parseTable(table, friday, monday))

    @Test fun historicalCrossUsesOneCommonDayAndNeverLooksForward() {
        val snapshot = rates(monday)
        assertEquals(60_000L, snapshot.quote(100, usd, kzt)?.amount)
        val cross = snapshot.quote(800, eur, kzt)!!
        assertEquals(500_010L, cross.amount)
        assertEquals(friday, cross.effectiveDate)
        assertEquals(Quote.FRANKFURTER, cross.source)
        assertEquals(87123L, snapshot.quote(800, eur, rub)?.amount)
        assertEquals(800L, snapshot.quote(500_010L, kzt, eur)?.amount)
        assertEquals(friday, rates().quote(100, usd, kzt)?.effectiveDate)
        assertNull(rates(friday.minusDays(1)).quote(100, usd, eur))
        assertNotNull(rates(friday.plusDays(7)).quote(100, usd, eur))
        assertNull(rates(friday.plusDays(8)).quote(100, usd, eur))
    }

    @Test fun fractionalScalesRoundOnceAndReplayExactHalfEvenCrosses() {
        val reference = rates()
        assertEquals(152L, reference.quote(100, usd, jpy)?.amount)
        assertEquals(458L, reference.quote(300, usd, jpy)?.amount)
        assertEquals(309L, reference.quote(100, usd, kwd)?.amount)
        // 0.15 EUR / 3.00 × 50.00 JPY = 2.5 yen. Decimal replay must preserve the even tie.
        val repeating = RateSnapshot(friday, 1L, parseTable(header +
            "$friday,USD,EUR,3\n$friday,USD,JPY,50", friday, friday))
        for ((amount, expected) in listOf(15L to 2L, 45L to 8L, 75L to 12L)) {
            val quote = repeating.quote(amount, eur, jpy)!!
            assertEquals(expected, quote.amount)
            assertEquals(expected, Quote.fromRate(amount, eur, jpy, quote.rate!!)?.amount)
        }
    }

    @Test fun unsupportedAndUnrepresentableAmountsStayUnresolved() {
        val snapshot = rates()
        assertNull(snapshot.quote(100, usd, MoneyUnit.CHF))
        assertNull(snapshot.quote(1, kzt, usd))
        assertNull(snapshot.quote(0, eur, usd))
        assertNull(snapshot.quote(-1, usd, kzt))
        assertNull(snapshot.quote(100, usd, usd))
        assertNull(snapshot.quote(usd.maximum, usd, kzt))
        assertNull(snapshot.quote(Long.MAX_VALUE, usd, eur))
    }

    @Test fun rejectsMalformedOrMislabelledTables() {
        for (value in listOf("invalid", header, header + "$friday,USD,EUR,-1",
            header + "$friday,USD,USD,1", header + "$friday,EUR,KZT,1",
            header + "$friday,USD,EUR,1E99", header + "$monday,USD,KZT,1",
            header + "$friday,USD,EUR,1\n$friday,USD,EUR,2")) {
            assertThrows(RuntimeException::class.java) { parseTable(value, friday, friday) }
        }
    }

    @Test fun serializationPreservesManualSettlementAndEstimateProvenance() {
        val price = rates().quote(100, usd, kzt)!!
        val quotes = mapOf(kzt to price, eur to Quote(80), rub to Quote(9_000, "90.0"))
        val stored = Quote.encode(quotes)
        assertEquals("EUR:2:80:;KZT:2:50001:500.01:F:2025-02-28;RUB:2:9000:90.0", stored)
        assertEquals(quotes, Quote.decode(stored))
        assertEquals(mapOf(eur to Quote(80)), Quote.decode("EUR:2:80:"))
        for (bad in listOf("KZT:2:50001::F:2025-02-28", "KZT:2:50001:1:X:2025-02-28",
            "KZT:2:50001:1:F", "USD:2:100:;USD:2:100:")) {
            assertThrows(IllegalArgumentException::class.java) { Quote.decode(bad) }
        }
        val manual = QuoteInput("0.80")
        val estimate = QuoteInput("500.01", true, friday)
        val draft = ConversionDraft(mapOf(eur to manual, kzt to estimate))
        assertEquals(price, draft.quotes(100, usd)[kzt])
        assertEquals(mapOf(eur to Quote(80)), draft.withoutEstimates().quotes(100, usd))
        assertNull(estimate.copy(text = "501", effectiveDate = null).resolve(100, usd, kzt)?.source)
    }

    @Test fun weeklyCacheSurvivesReopenOfflineAndDiscardsNoSavedPrices() = runBlocking {
        val dir = storage.newFolder()
        val requests = mutableListOf<Pair<LocalDate, LocalDate>>()
        var result = table.substringBefore("$monday,USD")
        var time = 1_000L
        val provider = RateProvider { start, end ->
            requests += start to end
            if (result.isEmpty()) throw IOException()
            result
        }
        fun reopen() = RateRepository(dir, provider, { time }, { monday })
        val first = reopen()
        assertNull(first.snapshot(friday, false))
        val original = first.snapshot(friday, true)!!.quote(100, usd, kzt)
        assertEquals(50_001L, original?.amount)
        assertEquals(listOf(LocalDate.of(2025, 2, 17) to sunday), requests)
        val second = reopen()
        assertEquals(original, second.snapshot(sunday, true)?.quote(100, usd, kzt))
        assertEquals(original, second.snapshot(monday, false)?.quote(100, usd, kzt))
        assertNull(second.snapshot(monday.plusDays(1), true, true))
        assertEquals(1, requests.size)
        time += 13 * 3_600_000L
        result = ""
        val stale = second.snapshot(friday, true)!!
        assertTrue(stale.refreshFailed)
        assertEquals(original, stale.quote(100, usd, kzt))
        assertEquals(original, second.snapshot(sunday, true)?.quote(100, usd, kzt))
        assertEquals(2, requests.size)
        result = "bad response"
        assertTrue(second.snapshot(sunday, false, force = true)!!.refreshFailed)
        assertEquals(original, reopen().snapshot(friday, false)?.quote(100, usd, kzt))
        result = header + "$friday,USD,KZT,550.00"
        assertEquals(55_000L, second.snapshot(friday, false, force = true)?.quote(100, usd, kzt)?.amount)
        assertEquals(50_001L, original?.amount)
        assertEquals(4, requests.size)
    }

    @Test fun partialWeekDoesNotMaskNewerDatedLookbackWhenReopenedOffline() = runBlocking {
        val dir = storage.newFolder()
        val early = monday.minusWeeks(1)
        var today = early
        var requests = 0
        val provider = RateProvider { _, _ ->
            requests++
            if (today == early) header + "$early,USD,KZT,450\n$early,USD,GBP,0.75" else table
        }
        fun open() = RateRepository(dir, provider, { today.toEpochDay() * 86400000L }, { today })
        assertEquals(45000L, open().snapshot(early, true)!!.quote(100, usd, kzt)?.amount)
        today = monday
        assertEquals(60000L, open().snapshot(monday, true)!!.quote(100, usd, kzt)?.amount)
        val offline = open()
        val observed = offline.snapshot(friday, false)!!.quote(100, usd, kzt)!!
        assertEquals(friday, observed.effectiveDate)
        assertEquals(50001L, observed.amount)
        val alternate = offline.snapshot(friday, false)!!.quote(100, MoneyUnit.GBP, kzt)!!
        assertEquals(early, alternate.effectiveDate)
        assertEquals(60000L, alternate.amount)
        assertEquals(early, offline.snapshot(early.plusDays(1), false)!!.quote(100, usd, kzt)?.effectiveDate)
        assertEquals(2, requests)
    }

    @Test fun completedWindowDoesNotHideLatePublicationFromTheNextWeeksCache() = runBlocking {
        val dir = storage.newFolder()
        var today = sunday
        val thursday = friday.minusDays(1)
        var requests = 0
        val provider = RateProvider { _, _ ->
            requests++
            if (today == sunday) header + "$thursday,USD,KZT,450" else table
        }
        fun open() = RateRepository(dir, provider, { today.toEpochDay() * 86_400_000L }, { today })
        val saved = open().snapshot(friday, true)!!.quote(100, usd, kzt)!!
        assertEquals(thursday, saved.effectiveDate)
        today = monday
        open().snapshot(monday, true)
        val history = open().snapshot(friday, false)!!
        assertEquals(friday, history.latest)
        assertEquals(monday.toEpochDay() * 86_400_000L, history.fetchedAt)
        assertEquals(50_001L, history.quote(100, usd, kzt)?.amount)
        assertEquals(45_000L, saved.amount)
        assertEquals(2, requests)
    }

    @Test fun newerObservationReplacesWholeDayWithoutMixingCrossRates() = runBlocking {
        val dir = storage.newFolder()
        var today = sunday
        val provider = RateProvider { _, _ ->
            if (today == sunday) header + "$friday,USD,KZT,450\n$friday,USD,GBP,0.75"
            else header + "$friday,USD,KZT,525\n$monday,USD,KZT,550"
        }
        fun open() = RateRepository(dir, provider, { today.toEpochDay() * 86_400_000L }, { today })
        open().snapshot(friday, true)
        today = monday
        open().snapshot(monday, true)
        val history = open().snapshot(friday, false)!!
        assertEquals(52_500L, history.quote(100, usd, kzt)?.amount)
        assertNull(history.quote(100, MoneyUnit.GBP, kzt))
    }

    @Test fun partialDownloadAndMissingWeekDoNotInventADailyQuote() = runBlocking {
        val dir = storage.newFolder()
        val source = RateProvider { _, _ -> throw IOException("offline") }
        val repository = RateRepository(dir, source, { 5L }, { monday })
        assertNull(repository.snapshot(sunday, true))
        assertNull(repository.snapshot(sunday, false))
        dir.resolve("2025-02-24.csv").writeText("incomplete")
        assertNull(repository.snapshot(sunday, false))
    }
}
