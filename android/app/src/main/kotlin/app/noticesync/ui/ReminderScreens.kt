package app.noticesync.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.noticesync.ReminderViewModel
import app.noticesync.data.NotificationInboxEntry
import app.noticesync.data.PersonalNotice
import app.noticesync.data.ReminderOffset
import app.noticesync.NoticeDateHelper
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.ExperimentalFoundationApi
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NotificationInboxScreen(
    viewModel: ReminderViewModel,
    profile: app.noticesync.data.Profile?,
    pendingNoticeId: String?,
    onNoticeOpened: (String) -> Unit,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inbox by viewModel.inbox.collectAsState()
    val entries = inbox.sortedByDescending { it.createdAt }

    // If a reminder notification was tapped, open that notice once the inbox is visible.
    LaunchedEffect(pendingNoticeId) {
        if (pendingNoticeId != null) {
            val entry = entries.firstOrNull { it.noticeId == pendingNoticeId }
            if (entry != null) {
                viewModel.openInboxEntry(entry)
                onNoticeOpened(pendingNoticeId)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = "Notification inbox") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { viewModel.markAllInboxRead() }) {
                        Text(text = "Mark all as read")
                    }
                    TextButton(onClick = onSettings) {
                        Text(text = "Reminder settings")
                    }
                },
            )
        },
    ) { innerPadding ->
        if (entries.isEmpty()) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "No reminders yet",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Reminders appear here when a notice deadline approaches.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.padding(innerPadding).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val noticeId = viewModel.openInboxEntry(entry)
                                if (noticeId != null) onNoticeOpened(noticeId)
                            },
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                )
                                if (!entry.read) {
                                    Icon(
                                        imageVector = Icons.Default.Today,
                                        contentDescription = "Unread",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            entry.dueIso?.let { due ->
                                Text(
                                    text = "Due: ${NoticeDateHelper.formatIsoToLocal(due) ?: due}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "Reminder: ${NoticeDateHelper.formatLocal(Date(entry.reminderAt)) ?: "Unknown"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (entry.read) "Read" else "Unread",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (entry.read) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Reminder settings: toggles, custom offsets, include Needs review, exact-alarm note. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReminderSettingsScreen(
    viewModel: ReminderViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsState()
    val currentSettings = settings
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var exactAllowed by remember { mutableStateOf(canScheduleExactAlarms(context)) }
    var notificationsEnabled by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exactAllowed = canScheduleExactAlarms(context)
                notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = "Reminder settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (currentSettings == null) {
            Box(
                modifier = Modifier.padding(innerPadding).fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        var customMinutes by remember { mutableStateOf("") }
        var customError by remember { mutableStateOf<String?>(null) }

        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Deadline reminders",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Get alerted before a notice is due. Offline, entirely on this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(
                    checked = currentSettings.remindersEnabled,
                    onCheckedChange = { viewModel.setRemindersEnabled(it) },
                )
                Text(
                    text = "Reminders on",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
            }
            Divider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = currentSettings.includeNeedsReview,
                    onCheckedChange = { viewModel.setIncludeNeedsReview(it) },
                )
                Column(
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "Include 'Needs review' notices",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "By default only 'For you' notices are reminded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Divider()

            Text(
                text = "Remind before due",
                style = MaterialTheme.typography.bodyLarge,
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                currentSettings.offsets.forEach { offset ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = offset.enabled,
                            onCheckedChange = { viewModel.setOffsetEnabled(offset.id, it) },
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = offsetLabel(offset.minutes),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = if (offset.enabled) "Enabled" else "Disabled",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { viewModel.removeOffset(offset.id) },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Remove,
                                contentDescription = "Remove",
                            )
                        }
                    }
                    Divider()
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.TextField(
                    value = customMinutes,
                    onValueChange = {
                        customMinutes = it
                        customError = null
                    },
                    label = { Text(text = "Add custom (minutes)") },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val minutes = customMinutes.trim().toLongOrNull()
                        when {
                            minutes == null || minutes <= 0 -> {
                                customError = "Enter a positive number of minutes"
                            }
                            !viewModel.addOffset(minutes) -> {
                                customError = "That offset already exists"
                            }
                            else -> {
                                customMinutes = ""
                                customError = null
                            }
                        }
                    },
                ) {
                    Text(text = "Add")
                }
            }
            customError?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Divider()
            Text(
                text = if (exactAllowed) {
                    "Exact alarm access: allowed — reminders fire on time."
                } else {
                    "Exact alarm access: off — reminders use an inexact fallback and may arrive up to 15 minutes late."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!exactAllowed) {
                TextButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        } catch (_: Exception) {
                            // Device/OEM has no exact-alarm settings screen.
                        }
                    },
                ) {
                    Text(text = "Allow exact alarms")
                }
            }
            if (!notificationsEnabled) {
                Text(
                    text = "Phone notifications are off — reminders still appear in the inbox.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(
                    onClick = {
                        try {
                            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                            } else {
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            // Ignore if settings screen is unavailable.
                        }
                    },
                ) {
                    Text(text = "Open notification settings")
                }
            }
            Divider()
            Text(
                text = "Reminders never infer a deadline from Created; only notices with a set due time are reminded. " +
                    "'Not yours' notices are always silent.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun offsetLabel(minutes: Long): String = when {
    minutes >= 60 * 24 -> "${minutes / 60 / 24} day(s)"
    minutes >= 60 -> "${minutes / 60} hour(s)"
    else -> "$minutes minute(s)"
}
