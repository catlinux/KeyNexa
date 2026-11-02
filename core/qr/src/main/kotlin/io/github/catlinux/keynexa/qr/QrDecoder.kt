package io.github.catlinux.keynexa.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Reads QR codes from images held in memory. The text of a code can be a secret (a two-factor key, a whole export of
 * them), so nothing here logs, stores or keeps an image or its result: a failure is just null.
 */
object QrDecoder {
    /** The largest width or height accepted, so a hostile image cannot make the decoder allocate without bound. */
    const val MAX_SIDE = 4096

    private val camera = mapOf<DecodeHintType, Any>(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
    private val still = camera + (DecodeHintType.TRY_HARDER to true)

    /**
     * The text of the QR code in a grey image, one byte of brightness per pixel, rows packed one after another with no
     * padding (the Y plane of a camera frame, once its row stride has been removed). Null when there is no readable
     * code or the arguments do not describe an image of acceptable size. Quick, for use on every camera frame.
     */
    fun decodeLuminance(
        luminance: ByteArray,
        width: Int,
        height: Int,
    ): String? {
        if (!fits(width, height, luminance.size)) return null
        return decode(PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false), camera)
    }

    /**
     * The text of the QR code in a picture, one `0xAARRGGBB` value per pixel (what `ImageIO` and `BitmapFactory` give).
     * Null when there is no readable code or the arguments do not describe an image of acceptable size. Slower and
     * more tolerant than [decodeLuminance]: for a file the user chose.
     */
    fun decodeArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): String? {
        if (!fits(width, height, pixels.size)) return null
        return decode(RGBLuminanceSource(width, height, pixels), still)
    }

    private fun fits(
        width: Int,
        height: Int,
        available: Int,
    ): Boolean = width in 1..MAX_SIDE && height in 1..MAX_SIDE && available >= width.toLong() * height

    @Suppress("SwallowedException", "TooGenericExceptionCaught")
    private fun decode(
        source: LuminanceSource,
        hints: Map<DecodeHintType, Any>,
    ): String? =
        try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (failure: ReaderException) {
            null
        } catch (failure: RuntimeException) {
            // The decoder can trip over a hostile image with an unchecked exception; that is still "no code".
            null
        }
}
