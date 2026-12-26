package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.JPY
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.KWD
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.KZT
import io.github.keelmatrix.keelcent.data.MoneyUnit.Companion.USD
import io.github.keelmatrix.keelcent.data.Kind
import io.github.keelmatrix.keelcent.data.Quote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.DecimalFormatSymbols
import java.util.Locale

class AmountTest {
    @Test
    fun independentTransferLegsAndNoImplicitReportingLeg() {
        val targets = conversionTargets(KWD, Kind.TRANSFER, USD, JPY, KZT, KZT, emptySet())
        assertEquals(listOf(USD, JPY), targets.keys.toList())
        val draft = ConversionDraft(mapOf(
            USD to QuoteInput("20.46"),
            JPY to QuoteInput("305,7", byRate = true)
        ))
        assertEquals(mapOf(USD to Quote(2046L), JPY to Quote(3057L, "305.7")), draft.quotes(10_000L, KWD))
        assertEquals(emptyMap<MoneyUnit, Quote>(), draft.reset().quotes(20_000L, KWD))
        assertEquals(true, draft.reset().cleared)
    }

    @Test
    fun oneConversionCoversAccountAndBudgetWithoutGuessingMissingReports() {
        val targets = conversionTargets(USD, Kind.EXPENSE, KZT, null, JPY, KZT, setOf(KWD))
        assertEquals(listOf(KZT, JPY, KWD), targets.keys.toList())
        assertEquals(2, targets.getValue(KZT).size)
        val known = ConversionDraft(mapOf(KZT to QuoteInput("4321,05"))).quotes(101L, USD)
        assertEquals(432105L, known.getValue(KZT).amount)
        assertNull(known[JPY])
        assertNull(known[KWD])
    }

    @Test
    fun currencyScaleAndRateValidationDoNotUseFloatingPoint() {
        val clf = MoneyUnit.valueOf("CLF")
        assertEquals("0.0001", press(".00019", clf))
        assertEquals(1L, QuoteInput("0,0001").resolve(1, USD, clf)?.amount)
        assertNull(QuoteInput("0.00011").resolve(1, USD, clf))
        assertNull(QuoteInput("1.0").resolve(1, USD, JPY))
        assertNull(QuoteInput("0", true).resolve(10, USD, KZT))
        assertNull(QuoteInput("-7", true).resolve(10, USD, KZT))
        assertNull(QuoteInput("1.0", true).resolve(10, USD, USD))
        assertEquals(2L, QuoteInput("2.5", true).resolve(100, USD, JPY)?.amount)
    }

    private val russian = Locale.forLanguageTag("ru-RU")

    private fun press(keys: String, currency: MoneyUnit = USD): String =
        keys.fold("") { text, key -> appendAmountKey(text, key, currency) }

    @Test
    fun keypadPreservesPartialAmountsAndBackspace() {
        assertEquals(0L, entryMinorUnits("", USD))
        assertEquals("0.", press("."))
        assertEquals(1L, entryMinorUnits(press(".01"), USD))
        assertEquals("12.00", press("00012.00"))
        val editing = press("12.3").dropLast(1)
        assertEquals("12.", editing)
        assertEquals(1_200L, entryMinorUnits(editing, USD))
        assertEquals(1_250L, entryMinorUnits(appendAmountKey(editing, '5', USD), USD))
    }

    @Test
    fun keypadIgnoresDuplicateSeparatorsInvalidKeysAndExtraDigits() {
        assertEquals("0", press("0000"))
        assertEquals("9.85", press("-9..8x.567"))
        val maximum = press("9999999999991.991")
        assertEquals("999999999999.99", maximum)
        assertEquals(99_999_999_999_999L, entryMinorUnits(maximum, USD))
    }

    @Test
    fun decimalKeyAdaptsToCurrenciesWithoutFractionsAndWithThousandths() {
        assertEquals("", press(".", JPY))
        assertEquals(42L, entryMinorUnits(press("42", JPY), JPY))
        assertEquals("42.007", press("42.0079", KWD))
        assertEquals(42_007L, entryMinorUnits("42.007", KWD))
        assertNull(JPY.parse("1.0"))
        assertNull(KWD.parse("1.0007"))
        assertEquals(42_007L, KWD.parse("42,007"))
        assertEquals("42 JPY", formatMoney(42L, JPY, Locale.US).replace('\u00a0', ' '))
        assertEquals("42.007 KWD", formatMoney(42_007L, KWD, Locale.US).replace('\u00a0', ' '))
    }

    @Test
    fun editRoundTripsThroughKeypadAtEverySupportedScale() {
        for (currency in MoneyUnit.entries) {
            val high = currency.parse("999999999999" + if (currency.scale == 0) "" else "." + "9".repeat(currency.scale))!!
            for (value in listOf(1L, 51L, 99_423L, high)) {
                val input = currency.decimal(value)
                assertEquals(currency.name, input, press(input, currency))
                assertEquals(currency.name, value, entryMinorUnits(input, currency))
            }
        }
    }

    @Test
    fun fieldsAndKeypadAgreeForBothDecimalSeparators() {
        val cases = mapOf(
            "0" to 0L,
            "1" to 100L,
            "0.01" to 1L,
            "10.2" to 1_020L,
            "00042.09" to 4_209L,
            "99999999.99" to 9_999_999_999L,
        )
        for ((input, minor) in cases) {
            assertEquals(input, minor, entryMinorUnits(press(input), USD))
            assertEquals(input, minor, USD.parse(" $input "))
            assertEquals(input, minor, USD.parse(input.replace('.', ',')))
        }
    }

    @Test
    fun parserRejectsAmbiguousIncompleteAndOutOfRangeAmounts() {
        for (input in listOf("", " ", "-1", "+3", "1.", ",2", "1.2.3", "1,234.56",
                "1 000", "0.009", "1e5", "12₸", "1000000000000", "999999999999999999999")) {
            assertNull(input, USD.parse(input))
        }
    }

    @Test
    fun dollarsUseTwoDecimalPlacesAndLocaleSpecificSymbolPlacement() {
        assertEquals("\$0.00", formatMoney(0L, USD, Locale.US))
        assertEquals("−\$1,234.05", formatMoney(-123_405L, USD, Locale.US))
        val group = DecimalFormatSymbols.getInstance(russian).groupingSeparator
        assertEquals("−1${group}234,05\u00a0\$", formatMoney(-123_405L, USD, russian))
        assertEquals("1,00\u00a0\$", formatMoney(100L, USD, russian))
    }

    @Test
    fun tengeOmitOnlyZeroFractionAndPreserveTiyn() {
        assertEquals("12,345\u00a0₸", formatMoney(1_234_500L, KZT, Locale.US))
        assertEquals("12,345.50\u00a0₸", formatMoney(1_234_550L, KZT, Locale.US))
        assertEquals("−0,01\u00a0₸", formatMoney(-1L, KZT, russian))
    }

    @Test
    fun formattingDoesNotLosePrecisionOrOverflowOnLargeNegativeTotals() {
        assertEquals("−\$92,233,720,368,547,758.08", formatMoney(Long.MIN_VALUE, USD, Locale.US))
    }
}
