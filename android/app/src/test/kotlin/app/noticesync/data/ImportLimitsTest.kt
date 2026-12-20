package app.noticesync.data

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImportLimitsTest {

    @Test
    fun `size limited stream allows content up to the limit`() {
        val source = ByteArray(10) { it.toByte() }
        val stream = SizeLimitedInputStream(ByteArrayInputStream(source), 10)
        val out = ByteArray(10)
        var read = 0
        while (read < out.size) {
            val n = stream.read(out, read, out.size - read)
            if (n == -1) break
            read += n
        }
        assertEquals(10, read)
        assertArrayEquals(source, out)
        assertEquals(-1, stream.read())
        stream.close()
    }

    @Test
    fun `size limited stream throws when a chunked read exceeds the limit`() {
        val stream = SizeLimitedInputStream(ByteArrayInputStream(ByteArray(11)), 10)
        val buffer = ByteArray(11)
        val error = assertThrows(ImportLimitExceededException::class.java) {
            stream.read(buffer, 0, buffer.size)
        }
        assertEquals("This file is too large to import (maximum 0 MB).", error.message)
    }

    @Test
    fun `size limited stream throws on single byte overflow and skip overflow`() {
        val single = SizeLimitedInputStream(ByteArrayInputStream(ByteArray(3)), 2)
        assertEquals(0, single.read())
        assertEquals(0, single.read())
        assertThrows(ImportLimitExceededException::class.java) { single.read() }

        val skipped = SizeLimitedInputStream(ByteArrayInputStream(ByteArray(10)), 4)
        assertThrows(ImportLimitExceededException::class.java) { skipped.skip(5) }
    }

    @Test
    fun `size limited stream reports megabyte limit in friendly message`() {
        val stream = SizeLimitedInputStream(
            ByteArrayInputStream(ByteArray(0)),
            MAX_IMPORT_PDF_BYTES,
        )
        assertEquals(-1, stream.read())
        assertEquals(25L * 1024 * 1024, MAX_IMPORT_PDF_BYTES)
        assertEquals(200, MAX_IMPORT_PDF_PAGES)
        assertEquals(3000, MAX_IMAGE_DECODE_DIMENSION)
    }

    @Test
    fun `sample size downsamples images above the max dimension`() {
        assertEquals(1, sampleSizeForDimensions(3000, 3000))
        assertEquals(1, sampleSizeForDimensions(100, 2999))
        assertEquals(1, sampleSizeForDimensions(0, 100))
        assertEquals(1, sampleSizeForDimensions(-10, 100))
        assertEquals(1, sampleSizeForDimensions(100, 100, maxDimension = 0))
        assertEquals(2, sampleSizeForDimensions(3001, 100))
        assertEquals(2, sampleSizeForDimensions(6000, 3000))
        assertEquals(2, sampleSizeForDimensions(100, 6000))
        assertEquals(2, sampleSizeForDimensions(6001, 1))
        assertEquals(4, sampleSizeForDimensions(12000, 9000))
        assertEquals(16, sampleSizeForDimensions(1024, 512, maxDimension = 100))
    }
}
