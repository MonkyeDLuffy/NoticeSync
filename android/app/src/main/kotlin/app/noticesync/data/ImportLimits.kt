package app.noticesync.data

import java.io.IOException
import java.io.InputStream

/** Maximum PDF size accepted by local imports (25 MB). */
const val MAX_IMPORT_PDF_BYTES: Long = 25L * 1024 * 1024

/** Maximum page count accepted by local PDF imports. */
const val MAX_IMPORT_PDF_PAGES: Int = 200

/** Longest decoded image side passed to OCR / QR decoding. */
const val MAX_IMAGE_DECODE_DIMENSION: Int = 3000

/** Raised when a shared/imported file exceeds the local processing limits. */
class ImportLimitExceededException(message: String) : IOException(message)

/**
 * InputStream wrapper that fails once more than [maxBytes] are read, so a
 * large shared file cannot exhaust memory during PDF parsing.
 */
class SizeLimitedInputStream(
    private val delegate: InputStream,
    private val maxBytes: Long,
) : InputStream() {
    private var totalRead = 0L

    private fun countRead(count: Long) {
        if (count <= 0) return
        totalRead += count
        if (totalRead > maxBytes) {
            throw ImportLimitExceededException(
                "This file is too large to import (maximum ${maxBytes / (1024 * 1024)} MB).",
            )
        }
    }

    override fun read(): Int {
        val value = delegate.read()
        if (value != -1) countRead(1)
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = delegate.read(b, off, len)
        if (count > 0) countRead(count.toLong())
        return count
    }

    override fun skip(n: Long): Long {
        val skipped = delegate.skip(n)
        if (skipped > 0) countRead(skipped)
        return skipped
    }

    override fun available(): Int = delegate.available()

    override fun close() = delegate.close()
}

/**
 * Power-of-two BitmapFactory inSampleSize so the decoded image's longest side
 * stays at or below [maxDimension] (never upscales; minimum 1).
 */
fun sampleSizeForDimensions(
    width: Int,
    height: Int,
    maxDimension: Int = MAX_IMAGE_DECODE_DIMENSION,
): Int {
    if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
    var sample = 1
    while (maxOf(width, height) / sample > maxDimension) sample *= 2
    return sample
}
