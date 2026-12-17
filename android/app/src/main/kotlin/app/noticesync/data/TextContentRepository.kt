package app.noticesync.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads shared/picked plain-text content URIs on device. */
class TextContentRepository(private val context: Context) {

    suspend fun readText(uri: Uri): TextContentResult = withContext(Dispatchers.IO) {
        val displayName = displayName(uri)
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext TextContentResult(
                    text = null,
                    displayName = displayName,
                    error = "Could not open the selected text file.",
                )
            stream.use { input ->
                val builder = StringBuilder()
                val buffer = ByteArray(8192)
                var total = 0
                while (total < MAX_CHARS) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    val chunk = String(buffer, 0, read, StandardCharsets.UTF_8)
                    val remaining = MAX_CHARS - builder.length
                    if (chunk.length <= remaining) {
                        builder.append(chunk)
                    } else {
                        builder.append(chunk, 0, remaining)
                    }
                    total = builder.length
                }
                val text = builder.toString()
                    .removePrefix("\uFEFF")
                    .trim()
                TextContentResult(
                    text = text.takeIf { it.isNotBlank() },
                    displayName = displayName,
                    error = if (text.isBlank()) "The selected text file is empty." else null,
                )
            }
        } catch (e: Exception) {
            TextContentResult(
                text = null,
                displayName = displayName,
                error = "Could not read this text (${e.javaClass.simpleName}).",
            )
        }
    }

    fun displayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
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

    fun mimeType(uri: Uri): String? {
        return try {
            context.contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_CHARS = 200_000
    }
}

data class TextContentResult(
    val text: String?,
    val displayName: String? = null,
    val error: String? = null,
)
