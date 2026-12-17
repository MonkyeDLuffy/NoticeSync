package app.noticesync.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PrivacyPolicy(onClose: () -> Unit) {
    val assets = LocalContext.current.assets
    val policy by produceState("Loading…") {
        value = withContext(Dispatchers.IO) {
            assets.open("PRIVACY.md").bufferedReader().use { it.readText() }
        }
    }
    Dialog(onDismissRequest = onClose) {
        DialogCard {
            Column(Modifier.padding(18.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    policy.trim().split("\n\n").forEach {
                        Text(it.trimStart('#', ' '), style = if (it.startsWith("#"))
                            MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                    }
                }
                GlassTextButton(onClick = onClose) { Text("Close") }
            }
        }
    }
}

@Composable
fun NotificationConsent(grantAccess: Boolean, onAccept: () -> Unit, onDecline: () -> Unit) {
    var policy by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDecline) {
        DialogCard {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Use WhatsApp notifications?", style = MaterialTheme.typography.headlineSmall)
                Text("Android notification access can expose sensitive notifications from all apps. NoticeSync filters for WhatsApp and WhatsApp Business.")
                Text("While auto-import is on, NoticeSync checks active and new notifications in the background, even when the app is closed. It reads chat and message details to detect chats and find student notices.")
                Text("Chat names, IDs, types and detection times stay on this phone. Only selected chats save notice text. Existing chat selections resume when you turn this on. Notification content is never uploaded.")
                Text("You can turn this off here and revoke access in Android settings. Manual imports work without access.")
                GlassTextButton(onClick = { policy = true }) { Text("Privacy policy") }
                GlassButton(onClick = onAccept, modifier = Modifier.fillMaxWidth()) {
                    Text(if (grantAccess) "Continue to Android settings" else "Agree and turn on")
                }
                GlassOutline(onClick = onDecline, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
            }
        }
    }
    if (policy) PrivacyPolicy { policy = false }
}
