package io.github.keelmatrix.keelcent.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InvitationCodeTest {
    @Test
    fun englishAndRussianInviteCodesRoundTripWithoutTranslatedLabels() {
        val examples = listOf(
            Locale.US to "0123ABCD".repeat(8),
            Locale.forLanguageTag("ru-RU") to "FE9D876C".repeat(8)
        )
        for ((locale, fixture) in examples) {
            val token = fixture.lowercase(locale)
            val pixels = invitationPixels(token)
            assertEquals(QR_SIDE * QR_SIDE, pixels.size)
            assertEquals(locale.toLanguageTag(), token, decodeInvitationPixels(QR_SIDE, QR_SIDE, pixels))
        }
    }

    @Test
    fun rejectsUnrelatedQrPayloads() {
        val matrix = QRCodeWriter().encode("https://example.invalid", BarcodeFormat.QR_CODE, 256, 256)
        val pixels = IntArray(256 * 256) { if (matrix[it % 256, it / 256]) 0xFF000000.toInt() else -1 }
        assertThrows(IllegalArgumentException::class.java) { decodeInvitationPixels(256, 256, pixels) }
    }
}
