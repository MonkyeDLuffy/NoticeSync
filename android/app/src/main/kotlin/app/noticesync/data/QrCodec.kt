package app.noticesync.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Plain ARGB bitmap data for a generated QR code. */
data class QrImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrImage) return false
        return width == other.width && height == other.height && pixels.contentEquals(other.pixels)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + pixels.contentHashCode()
        return result
    }
}

/**
 * Pure JVM QR generation/decoding (ZXing core). Encoding is deterministic for
 * the same invite URL, and uses a full quiet zone + medium error correction so
 * the code stays scannable in screenshots and shared PNG downloads.
 */
object QrCodec {
    const val DEFAULT_SIZE = 1024
    const val DEFAULT_MARGIN = 4

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()

    fun encode(
        text: String,
        size: Int = DEFAULT_SIZE,
        margin: Int = DEFAULT_MARGIN,
    ): QrImage {
        require(text.isNotBlank()) { "QR text must not be blank" }
        require(size >= 128) { "QR size is too small" }
        require(margin >= 0) { "QR margin must be non-negative" }

        val hints = mapOf<EncodeHintType, Any>(
            EncodeHintType.MARGIN to margin,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            size,
            size,
            hints,
        )
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val row = y * size
            for (x in 0 until size) {
                pixels[row + x] = if (matrix.get(x, y)) BLACK else WHITE
            }
        }
        return QrImage(width = size, height = size, pixels = pixels)
    }

    /** Decodes a QR code from generated [QrImage] data; null when none is found. */
    fun decode(image: QrImage): String? = decodeRgb(image.pixels, image.width, image.height)

    /**
     * Decodes a QR code from ARGB pixels. [pixels] must contain width * height
     * entries. Returns the decoded text or null when no QR code is readable.
     */
    fun decodeRgb(pixels: IntArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        return try {
            val source = RGBLuminanceSource(width, height, pixels)
            val hints = mapOf<DecodeHintType, Any>(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.CHARACTER_SET to "UTF-8",
            )
            val reader = MultiFormatReader().apply { setHints(hints) }
            try {
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
            } finally {
                reader.reset()
            }
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
