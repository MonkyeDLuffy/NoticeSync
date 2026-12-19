package app.noticesync.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Unwraps Compose's LocalContext to the hosting Activity. */
fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * Launches Google Play Services' code scanner UI (QR only, with auto-zoom).
 * Camera permission is handled by the scanner activity itself. If Play
 * Services or the scanner module is unavailable, [onFailure] receives a
 * message so the UI can direct the student to Choose image instead.
 */
fun launchInviteScanner(
    activity: Activity,
    onPayload: (String?) -> Unit,
    onFailure: (String) -> Unit,
    onCancel: () -> Unit,
) {
    try {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(activity, options)
        scanner.startScan()
            .addOnSuccessListener { barcode -> onPayload(barcode.rawValue) }
            .addOnCanceledListener { onCancel() }
            .addOnFailureListener { error ->
                onFailure(error.message ?: "QR scanner is unavailable on this device.")
            }
    } catch (e: Exception) {
        onFailure(e.message ?: "QR scanner is unavailable on this device.")
    }
}
