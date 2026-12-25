package io.github.keelmatrix.keelcent.ui

import io.github.keelmatrix.keelcent.data.MoneyUnit.KZT
import io.github.keelmatrix.keelcent.data.MoneyUnit.USD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.DecimalFormatSymbols
import java.util.Locale

class AmountTest {
    private val russian = Locale.forLanguageTag("ru-RU")

    private fun press(keys: String): String = keys.fold("", ::appendAmountKey)

    @Test
    fun keypadPreservesPartialAmountsAndBackspace() {
        assertEquals(0L, entryMinorUnits(""))
        assertEquals("0.", press("."))
        assertEquals(1L, entryMinorUnits(press(".01")))
        assertEquals("12.00", press("00012.00"))
        val editing = press("12.3").dropLast(1)
        assertEquals("12.", editing)
        assertEquals(1_200L, entryMinorUnits(editing))
        assertEquals(1_250L, entryMinorUnits(appendAmountKey(editing, '5')))
    }

    @Test
    fun keypadIgnoresDuplicateSeparatorsInvalidKeysAndExtraDigits() {
        assertEquals("0", press("0000"))
        assertEquals("9.85", press("-9..8x.567"))
        val maximum = press("999999991.991")
        assertEquals("99999999.99", maximum)
        assertEquals(9_999_999_999L, entryMinorUnits(maximum))
    }

    @Test
    fun budgetAndKeypadAgreeForBothDecimalSeparators() {
        val cases = mapOf(
            "0" to 0L,
            "1" to 100L,
            "0.01" to 1L,
            "10.2" to 1_020L,
            "00042.09" to 4_209L,
            "99999999.99" to 9_999_999_999L,
        )
        for ((input, minor) in cases) {
            assertEquals(input, minor, entryMinorUnits(press(input)))
            assertEquals(input, minor, parseMinorUnits(" $input "))
            assertEquals(input, minor, parseMinorUnits(input.replace('.', ',')))
        }
    }

    @Test
    fun budgetRejectsAmbiguousIncompleteAndOutOfRangeAmounts() {
        for (input in listOf("", " ", "-1", "+3", "1.", ",2", "1.2.3", "1,234.56",
                "1 000", "0.009", "1e5", "12₸", "100000000", "999999999999999999999")) {
            assertNull(input, parseMinorUnits(input))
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
