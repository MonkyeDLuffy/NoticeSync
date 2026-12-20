package app.noticesync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.noticesync.data.AppUpdateState
import app.noticesync.data.updateSettingsStatus

/** App settings hub: reminder settings, update checks, and privacy policy. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onReminderSettings: () -> Unit,
    updateState: AppUpdateState,
    onCheckForUpdates: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val privacy = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (privacy.value) PrivacyPolicy { privacy.value = false }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        contentColor = MaterialTheme.colorScheme.onSurface,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                title = { Text(text = "Settings") },
                navigationIcon = {
                    GlassIcon(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onReminderSettings),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.Notifications, null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Deadline reminders",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Choose when to get an alert before a deadline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val updateStatus = updateSettingsStatus(updateState)
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        enabled = !updateState.isChecking,
                        onClick = onCheckForUpdates,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Check for updates",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = updateStatus.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateStatus.isError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            GlassOutline(onClick = { privacy.value = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Privacy policy")
            }
        }
    }
}
