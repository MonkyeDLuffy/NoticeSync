package app.noticesync.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/**
 * On-device OCR using Google ML Kit Text Recognition (bundled model).
 *
 * The recognizer bundles its Latin-script model, so scanned pages and
 * screenshots are recognized entirely on this device with no network call.
 * All recognition work runs off the UI thread; callers must invoke [recognize]
 * inside a coroutine (e.g. [withContext(Dispatchers.Default)]).
 *
 * Cancellation is cooperative: pass [isCancelled] and check it between pages.
 * The recognizer itself is a blocking per-image call, so cancellation is
 * honored page-by-page for PDFs rather than mid-page.
 */
class OcrRepository(private val context: Context) {

    private val recognizer: com.google.mlkit.vision.text.TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** Recognizes text in a bitmap. Returns the recognized text, or null on failure. */
    suspend fun recognize(bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        if (bitmap.width == 0 || bitmap.height == 0) {
            bitmap.recycle()
            OcrResult(text = null, error = "The image could not be read.")
        } else {
            val image = InputImage.fromBitmap(bitmap, 0)
            val result: Text = try {
                recognizer.process(image).await()
            } catch (e: Exception) {
                bitmap.recycle()
                return@withContext OcrResult(
                    text = null,
                    error = "OCR could not read this image (${e.javaClass.simpleName}).",
                )
            }
            bitmap.recycle()
            OcrResult(text = result.text.takeIf { it.isNotBlank() }, error = null)
        }
    }

    /** Recognizes text in an image content URI (PNG/JPEG screenshot/photo). */
    suspend fun recognizeUri(imageUri: Uri): OcrResult = withContext(Dispatchers.Default) {
        val resolver = context.contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        val readable = try {
            resolver.openInputStream(imageUri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, bounds)
                true
            } ?: false
        } catch (e: Exception) {
            return@withContext OcrResult(
                text = null,
                error = "Could not open the selected image (${e.javaClass.simpleName}).",
            )
        }
        if (!readable || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@withContext OcrResult(
                text = null,
                error = "Could not open the selected image.",
            )
        }
        // Downsample huge photos/screenshots so decoding stays within memory.
        val options = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sampleSizeForDimensions(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val bitmap = try {
            resolver.openInputStream(imageUri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (e: Exception) {
            null
        } ?: return@withContext OcrResult(
            text = null,
            error = "Could not open the selected image.",
        )
        recognize(bitmap)
    }
}

/** Result of a single OCR recognition. */
data class OcrResult(
    /** Recognized text, or null when nothing readable was found or an error occurred. */
    val text: String?,
    /** Non-null when recognition failed. */
    val error: String?,
)
