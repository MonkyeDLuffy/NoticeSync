package app.noticesync.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.noticesync.data.AppReleaseInfo

@Composable
fun UpdateDialog(
    release: AppReleaseInfo,
    onDownload: () -> Unit,
    onLater: () -> Unit,
) {
    Dialog(
        onDismissRequest = onLater,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        DialogCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Update available",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Version ${release.versionName} is available on GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "What's new",
                    style = MaterialTheme.typography.titleMedium,
                )
                release.releaseNotes.forEach { note ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = "•", style = MaterialTheme.typography.bodyMedium)
                        Text(text = note, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                GlassButton(
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Download update")
                }
                GlassTextButton(
                    onClick = onLater,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Later")
                }
            }
        }
    }
}

/** Opens the official NoticeSync GitHub APK asset (or release page) in the browser. */
fun openOfficialRelease(context: Context, release: AppReleaseInfo): Boolean {
    val url = release.officialDownloadUrl() ?: return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: Exception) {
        false
    }
}
