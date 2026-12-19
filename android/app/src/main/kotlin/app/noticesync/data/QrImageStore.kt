package app.noticesync.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Android-side PNG export and image decoding helpers for invite QR codes.
 *
 * - QR PNGs are black-on-white with a quiet zone from [QrCodec] and saved at
 *   full resolution (1024x1024) so screenshots and downloads stay scannable.
 * - Sharing uses the app's `${applicationId}.files` FileProvider over a cache
 *   file under `invite/` (see `res/xml/file_paths.xml`).
 * - Download saves into public `Downloads/NoticeSync` on Android 10+ via
 *   MediaStore, and into the app-specific Downloads folder on older releases.
 */
object QrImageStore {
    private const val SHARE_DIR = "invite"
    private const val ALBUM = "NoticeSync"
    private const val MAX_DECODE_DIMENSION = 3000

    fun toBitmap(image: QrImage): Bitmap =
        Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)

    fun encodePng(image: QrImage): ByteArray {
        val bitmap = toBitmap(image)
        try {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IOException("PNG encoding failed.")
            }
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    fun fileName(groupName: String?): String {
        val slug = groupName
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9._-]+"), "-")
            ?.trim('-')
            ?.take(40)
            ?.takeIf { it.isNotBlank() }
            ?: "group"
        return "noticesync-$slug-invite-qr.png"
    }

    /** Writes the QR PNG into the share cache and returns a grantable content URI. */
    fun writeSharePng(context: Context, image: QrImage, groupName: String?): Result<Uri> =
        runCatching {
            val dir = File(context.cacheDir, SHARE_DIR)
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("Could not create share folder.")
            }
            val file = File(dir, fileName(groupName))
            FileOutputStream(file).use { it.write(encodePng(image)) }
            FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        }

    /** Saves a PNG to Downloads and returns a human-readable location. */
    fun saveToDownloads(context: Context, image: QrImage, groupName: String?): Result<String> =
        runCatching {
            val name = fileName(groupName)
            val bytes = encodePng(image)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveToMediaStoreDownloads(context, name, bytes)
                "Downloads/$ALBUM/$name"
            } else {
                val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: context.filesDir
                val dir = File(base, ALBUM)
                if (!dir.exists() && !dir.mkdirs()) {
                    throw IOException("Could not create Downloads folder.")
                }
                val file = File(dir, name)
                FileOutputStream(file).use { it.write(bytes) }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(file.absolutePath),
                    arrayOf("image/png"),
                    null,
                )
                file.absolutePath
            }
        }

    private fun saveToMediaStoreDownloads(context: Context, name: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOWNLOADS}/$ALBUM",
            )
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Could not create Downloads entry.")
        try {
            val stream = resolver.openOutputStream(uri)
                ?: throw IOException("Could not open Downloads file.")
            stream.use { it.write(bytes) }
            val done = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    /**
     * Reads an image URI and decodes a QR code from it. Uses an optional
     * power-of-two downsample for very large images and honors EXIF rotation.
     */
    fun decodeQrFromUri(context: Context, uri: Uri): String? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_DECODE_DIMENSION) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null
        val rotated = applyExifRotation(resolver, uri, bitmap)
        try {
            val width = rotated.width
            val height = rotated.height
            val pixels = IntArray(width * height)
            rotated.getPixels(pixels, 0, width, 0, 0, width, height)
            return QrCodec.decodeRgb(pixels, width, height)
        } finally {
            if (rotated !== bitmap) rotated.recycle()
            bitmap.recycle()
        }
    }

    private fun applyExifRotation(
        resolver: android.content.ContentResolver,
        uri: Uri,
        bitmap: Bitmap,
    ): Bitmap {
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        val matrix = Matrix().apply { postRotate(degrees) }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }
}
