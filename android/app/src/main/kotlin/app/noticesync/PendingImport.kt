package app.noticesync

import android.net.Uri

/**
 * A PDF/text payload shared or opened into NoticeSync. It is held until the
 * session is ready, then handed to the personal inbox importer.
 */
data class PendingImport(
    val uri: Uri? = null,
    val text: String? = null,
    val name: String? = null,
)
