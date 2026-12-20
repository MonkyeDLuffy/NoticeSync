package app.noticesync.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts selectable text from a PDF on-device, with optional OCR fallback
 * for pages that have no usable text (scanned or image-only pages).
 *
 * The content URI is read directly as a stream: no permanent PDF copy is
 * created on disk. Rendered page images are written to temporary files and
 * cleaned up by the caller ([ocrTempFile] lifecycle) on success, failure, or
 * cancellation.
 */
class PdfRepository(private val context: Context) {

    private val resourceLoaderReady: Boolean by lazy {
        PDFBoxResourceLoader.init(context.applicationContext)
        true
    }

    /** Extracts selectable text from the PDF at [uri] (whole document). */
    suspend fun extractText(uri: Uri): PdfExtractionResult = withContext(Dispatchers.IO) {
        resourceLoaderReady
        val displayName = queryDisplayName(uri)
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext PdfExtractionResult(
                    text = null,
                    isImageOnly = false,
                    displayName = displayName,
                    pageCount = 0,
                    error = "Could not open the selected PDF.",
                )
            inputStream.use { stream ->
                val limited = SizeLimitedInputStream(stream, MAX_IMPORT_PDF_BYTES)
                val document = PDDocument.load(limited)
                try {
                    if (document.numberOfPages > MAX_IMPORT_PDF_PAGES) {
                        return@withContext PdfExtractionResult(
                            text = null,
                            isImageOnly = false,
                            displayName = displayName,
                            pageCount = document.numberOfPages,
                            error = "This PDF has too many pages to import " +
                                "(maximum $MAX_IMPORT_PDF_PAGES).",
                        )
                    }
                    val stripper = PDFTextStripper().apply {
                        sortByPosition = true
                    }
                    val extracted = stripper.getText(document)
                    val text = extracted.trim().takeIf { it.isNotBlank() }
                    PdfExtractionResult(
                        text = text,
                        isImageOnly = text == null,
                        displayName = displayName,
                        pageCount = document.numberOfPages,
                    )
                } finally {
                    document.close()
                }
            }
        } catch (e: ImportLimitExceededException) {
            PdfExtractionResult(
                text = null,
                isImageOnly = false,
                displayName = displayName,
                pageCount = 0,
                error = e.message ?: "This file is too large to import.",
            )
        } catch (e: Exception) {
            PdfExtractionResult(
                text = null,
                isImageOnly = false,
                displayName = displayName,
                pageCount = 0,
                error = "Could not read this PDF (${e.javaClass.simpleName}).",
            )
        }
    }

    /**
     * Extracts text page by page, falling back to OCR for pages without
     * usable selectable text. Returns the combined text in page order.
     *
     * @param onProgress called with (pageIndex, totalPages) after each page
     * @param isCancelled cooperative cancellation flag; when true, stops and
     *        returns [PdfOcrResult.cancelled = true]
     * @param ocrRepository the OCR recognizer used for textless pages
     */
    suspend fun extractTextWithOcr(
        uri: Uri,
        ocrRepository: OcrRepository,
        onProgress: (pageIndex: Int, totalPages: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): PdfOcrResult = withContext(Dispatchers.IO) {
        resourceLoaderReady
        val displayName = queryDisplayName(uri)
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext PdfOcrResult(
                    fullText = null,
                    pageSources = emptyList(),
                    error = "Could not open the selected PDF.",
                    cancelled = false,
                )
            inputStream.use { stream ->
                val limited = SizeLimitedInputStream(stream, MAX_IMPORT_PDF_BYTES)
                val document = PDDocument.load(limited)
                try {
                    val totalPages = document.numberOfPages
                    if (totalPages > MAX_IMPORT_PDF_PAGES) {
                        return@withContext PdfOcrResult(
                            fullText = null,
                            pageSources = emptyList(),
                            error = "This PDF has too many pages to import " +
                                "(maximum $MAX_IMPORT_PDF_PAGES).",
                            cancelled = false,
                        )
                    }
                    val stripper = PDFTextStripper().apply { sortByPosition = true }
                    val renderer = PDFRenderer(document)
                    val pageSources = mutableListOf<PageTextSource>()
                    val parts = mutableListOf<String>()

                    for (pageIndex in 0 until totalPages) {
                        if (isCancelled()) {
                            return@withContext PdfOcrResult(
                                fullText = null,
                                pageSources = pageSources.toList(),
                                error = null,
                                cancelled = true,
                            )
                        }

                        // Extract selectable text for this single page only.
                        stripper.setStartPage(pageIndex + 1)
                        stripper.setEndPage(pageIndex + 1)
                        val extracted = stripper.getText(document).trim()

                        val pageText = if (extracted.isNotBlank() && extracted.length >= 3) {
                            // Page has usable selectable text — use it as-is.
                            PageTextSource(pageIndex + 1, extracted, PageSource.EXTRACTED)
                        } else {
                            // No usable text: render the page and OCR it. Cap the
                            // rendered size so oversized page boxes cannot OOM.
                            val ocr = try {
                                val scale = renderScaleForPage(document, pageIndex)
                                val bitmap = renderer.renderImage(pageIndex, scale)
                                // recognize() recycles the bitmap when done.
                                ocrRepository.recognize(bitmap)
                            } catch (e: Exception) {
                                OcrResult(
                                    text = null,
                                    error = "Could not render page ${pageIndex + 1} (${e.javaClass.simpleName}).",
                                )
                            }
                            val recognized = ocr.text ?: ""
                            PageTextSource(
                                pageIndex + 1,
                                recognized,
                                PageSource.OCR,
                                error = ocr.error,
                            )
                        }

                        pageSources += pageText
                        if (pageText.text.isNotBlank()) {
                            parts += "[Page ${pageText.page}]\n${pageText.text}"
                        }
                        onProgress(pageIndex + 1, totalPages)
                    }

                    val fullText = parts.joinToString("\n\n").takeIf { it.isNotBlank() }
                    PdfOcrResult(
                        fullText = fullText,
                        pageSources = pageSources.toList(),
                        error = if (fullText == null) "No readable text was found in this PDF." else null,
                        cancelled = false,
                    )
                } finally {
                    document.close()
                }
            }
        } catch (e: ImportLimitExceededException) {
            PdfOcrResult(
                fullText = null,
                pageSources = emptyList(),
                error = e.message ?: "This file is too large to import.",
                cancelled = false,
            )
        } catch (e: Exception) {
            PdfOcrResult(
                fullText = null,
                pageSources = emptyList(),
                error = "Could not read this PDF (${e.javaClass.simpleName}).",
                cancelled = false,
            )
        }
    }

    /** Renders at 72 DPI (scale 1) unless the page box exceeds the decode cap. */
    private fun renderScaleForPage(document: PDDocument, pageIndex: Int): Float {
        val box = runCatching { document.getPage(pageIndex).mediaBox }.getOrNull()
            ?: return 1f
        val longest = maxOf(box.width, box.height)
        if (!longest.isFinite() || longest <= MAX_IMAGE_DECODE_DIMENSION) return 1f
        return MAX_IMAGE_DECODE_DIMENSION / longest
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}

/** Source of the text for a single PDF page. */
enum class PageSource {
    EXTRACTED,
    OCR,
}

/** Text recognized/extracted for a single PDF page. */
data class PageTextSource(
    val page: Int,
    val text: String,
    val source: PageSource,
    val error: String? = null,
)

/** Result of extracting text from a PDF, with OCR fallback for textless pages. */
data class PdfOcrResult(
    /** Combined recognized/extracted text in page order, or null when unreadable. */
    val fullText: String?,
    /** Per-page source and text. */
    val pageSources: List<PageTextSource>,
    /** Non-null when the PDF could not be read or produced no readable text. */
    val error: String?,
    /** True when the import was cancelled before completion. */
    val cancelled: Boolean = false,
)

/** Result of extracting text from a PDF (whole document, used by the shared flow). */
data class PdfExtractionResult(
    /** Extracted selectable text, or null when the PDF has none (image-only). */
    val text: String?,
    /** True when the PDF appears to be image-only / scanned (no extractable text). */
    val isImageOnly: Boolean,
    /** Human-readable file name from the content provider, when available. */
    val displayName: String? = null,
    /** Number of pages, for display in the review screen. */
    val pageCount: Int = 0,
    /** Non-null when the PDF could not be opened/parsed at all. */
    val error: String? = null,
)
