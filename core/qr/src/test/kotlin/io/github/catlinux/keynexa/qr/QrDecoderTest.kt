package io.github.catlinux.keynexa.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** The decoder, fed with codes drawn in the test from made-up text. */
class QrDecoderTest {
    private val text = "otpauth://totp/Example:alice?secret=JBSWY3DPEHPK3PXP&issuer=Example"

    @Test
    fun readsACodeFromARgbPicture() {
        val image = draw(text, scale = 4)

        assertEquals(text, QrDecoder.decodeArgb(image.argb(), image.side, image.side))
    }

    @Test
    fun readsACodeFromAGreyFrame() {
        val image = draw(text, scale = 4)

        assertEquals(text, QrDecoder.decodeLuminance(image.grey(), image.side, image.side))
    }

    @Test
    fun readsALongCodeLikeAnExportBatch() {
        val long = "otpauth-migration://offline?data=" + "A".repeat(LONG_PAYLOAD)
        val image = draw(long, scale = 3)

        assertEquals(long, QrDecoder.decodeArgb(image.argb(), image.side, image.side))
    }

    @Test
    fun aBlankOrNoisyImageHasNoCode() {
        val side = 200
        val white = IntArray(side * side) { WHITE }
        val noise = IntArray(side * side) { Random(1).nextInt() or OPAQUE }

        assertNull(QrDecoder.decodeArgb(white, side, side))
        assertNull(QrDecoder.decodeArgb(noise, side, side))
        assertNull(QrDecoder.decodeLuminance(ByteArray(side * side) { -1 }, side, side))
    }

    @Test
    fun imagesOfTheWrongSizeAreRefusedWithoutDecoding() {
        val pixels = IntArray(16)

        assertNull(QrDecoder.decodeArgb(pixels, 0, 4))
        assertNull(QrDecoder.decodeArgb(pixels, 4, -1))
        assertNull(QrDecoder.decodeArgb(pixels, 5, 4))
        assertNull(QrDecoder.decodeArgb(pixels, QrDecoder.MAX_SIDE + 1, 1))
        assertNull(QrDecoder.decodeLuminance(ByteArray(16), 5, 4))
        assertNull(QrDecoder.decodeLuminance(ByteArray(16), Int.MAX_VALUE, Int.MAX_VALUE))
    }

    private class Drawing(
        val side: Int,
        val dark: BooleanArray,
    ) {
        fun argb(): IntArray = IntArray(dark.size) { if (dark[it]) BLACK else WHITE }

        fun grey(): ByteArray = ByteArray(dark.size) { if (dark[it]) 0 else -1 }
    }

    // A square QR code with a four-module quiet zone, each module drawn as a block of scale x scale pixels.
    private fun draw(
        content: String,
        scale: Int,
    ): Drawing {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 0)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        val side = (matrix.width + 2 * QUIET_ZONE) * scale
        val dark = BooleanArray(side * side)
        for (y in 0 until side) {
            for (x in 0 until side) {
                val mx = x / scale - QUIET_ZONE
                val my = y / scale - QUIET_ZONE
                val inside = mx in 0 until matrix.width && my in 0 until matrix.height
                dark[y * side + x] = inside && matrix[mx, my]
            }
        }
        return Drawing(side, dark)
    }

    private companion object {
        const val QUIET_ZONE = 4
        const val LONG_PAYLOAD = 1200
        const val OPAQUE = -0x1000000
        const val BLACK = -0x1000000
        const val WHITE = -1
    }
}
