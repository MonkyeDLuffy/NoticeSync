package app.noticesync.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodecTest {

    private val code = "0123456789abcdef0123456789abcdef"
    private val url = "https://noticesync.animetoonsekai.workers.dev/join#$code"

    @Test
    fun `encodes and decodes canonical invite url`() {
        val image = QrCodec.encode(url)
        assertEquals(QrCodec.DEFAULT_SIZE, image.width)
        assertEquals(QrCodec.DEFAULT_SIZE, image.height)
        assertEquals(image.width * image.height, image.pixels.size)
        assertEquals(url, QrCodec.decode(image))
    }

    @Test
    fun `encoding is deterministic for the same invite url`() {
        val first = QrCodec.encode(url)
        val second = QrCodec.encode(url)
        assertArrayEquals(first.pixels, second.pixels)
    }

    @Test
    fun `custom scheme and prefix urls also round trip`() {
        val custom = "noticesync://join/$code"
        val prefix = "https://noticesync.animetoonsekai.workers.dev/join#$code"
        assertEquals(custom, QrCodec.decode(QrCodec.encode(custom, size = 512)))
        assertEquals(prefix, QrCodec.decode(QrCodec.encode(prefix, size = 768)))
    }

    @Test
    fun `quiet zone stays white and code contains dark modules`() {
        val image = QrCodec.encode(url)
        val white = 0xFFFFFFFF.toInt()
        for (i in 0 until image.width) {
            assertEquals(white, image.pixels[i])
            assertEquals(white, image.pixels[(image.height - 1) * image.width + i])
            assertEquals(white, image.pixels[i * image.width])
            assertEquals(white, image.pixels[i * image.width + image.width - 1])
        }
        assertTrue(image.pixels.any { it != white })
    }

    @Test
    fun `downscaled screenshot-like image still decodes`() {
        val image = QrCodec.encode(url)
        val scaledSize = 640
        val scaled = IntArray(scaledSize * scaledSize)
        for (y in 0 until scaledSize) {
            val srcY = y * image.height / scaledSize
            for (x in 0 until scaledSize) {
                val srcX = x * image.width / scaledSize
                scaled[y * scaledSize + x] = image.pixels[srcY * image.width + srcX]
            }
        }
        assertEquals(url, QrCodec.decodeRgb(scaled, scaledSize, scaledSize))
    }

    @Test
    fun `blank pixels decode to null`() {
        val white = IntArray(256 * 256) { 0xFFFFFFFF.toInt() }
        assertNull(QrCodec.decodeRgb(white, 256, 256))
        assertNull(QrCodec.decodeRgb(IntArray(0), 0, 0))
        assertNotNull(QrCodec.decode(QrCodec.encode(url)))
    }
}
