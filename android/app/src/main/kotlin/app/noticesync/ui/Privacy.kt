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
