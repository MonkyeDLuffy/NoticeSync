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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
    val entries = remember(inbox) { inbox.sortedByDescending { it.createdAt } }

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

    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        contentColor = MaterialTheme.colorScheme.onSurface,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                title = { Text(text = "Notification inbox") },
                navigationIcon = {
                    GlassIcon(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    GlassIcon(onClick = { viewModel.markAllInboxRead() }, enabled = entries.any { !it.read }) {
                        Icon(Icons.Default.DoneAll, "Mark all as read")
                    }
                    GlassIcon(onClick = onSettings) {
                        Icon(Icons.Default.Settings, "Reminder settings")
                    }
                },
            )
        },
    ) { innerPadding ->
        val context = LocalContext.current
        Column(Modifier.padding(innerPadding).fillMaxSize()) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                GlassTextButton(onClick = onSettings) { Text("Phone notifications are off · Manage reminders") }
            }
            if (entries.isEmpty()) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .padding(20.dp)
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
                    modifier = Modifier.padding(horizontal = 16.dp).fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        GlassCard(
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
                                        modifier = Modifier.weight(1f),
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

    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        contentColor = MaterialTheme.colorScheme.onSurface,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                title = { Text(text = "Reminder settings") },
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
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        SquishSwitch(
                            label = "Deadline reminders",
                            checked = currentSettings.remindersEnabled,
                            onCheckedChange = { viewModel.setRemindersEnabled(it) },
                        )
                        Text(
                            text = if (currentSettings.remindersEnabled) "Reminders on" else "Reminders off",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                        )
                    }
                    Divider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SquishSwitch(
                            modifier = Modifier.padding(end = 10.dp),
                            label = "Include needs review",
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
                }
            }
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
                        SquishSwitch(
                            modifier = Modifier.padding(end = 10.dp),
                            label = offsetLabel(offset.minutes) + " before due",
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
                        GlassIcon(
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

            var adding by remember { mutableStateOf(false) }
            GlassOutline(onClick = { adding = true }) { Text("Add custom reminder") }
            if (adding) androidx.compose.ui.window.Dialog(onDismissRequest = { adding = false }) {
                var unit by remember { mutableStateOf("Minutes") }
                DialogCard {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Remind me before the deadline", style = MaterialTheme.typography.titleMedium)
                        androidx.compose.material3.OutlinedTextField(customMinutes, {
                            customMinutes = it.filter(Char::isDigit).take(8)
                            customError = null
                        }, label = { Text("Duration") }, singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                        Choice("Unit", unit, listOf("Minutes", "Hours", "Days")) { unit = it; customError = null }
                        customError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        GlassButton(onClick = {
                            val minutes = (customMinutes.toLongOrNull() ?: 0) * when (unit) {
                                "Days" -> 1440
                                "Hours" -> 60
                                else -> 1
                            }
                            when {
                                minutes <= 0 -> customError = "Enter a positive duration"
                                !viewModel.addOffset(minutes) -> customError = "This reminder already exists"
                                else -> { customMinutes = ""; adding = false }
                            }
                        }) { Text("Add reminder") }
                        GlassTextButton(onClick = { adding = false; customError = null }) { Text("Cancel") }
                    }
                }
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
                GlassTextButton(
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
                GlassTextButton(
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

private fun offsetLabel(minutes: Long): String {
    val (value, unit) = when {
        minutes % 1440L == 0L -> minutes / 1440 to "day"
        minutes % 60L == 0L -> minutes / 60 to "hour"
        else -> minutes to "minute"
    }
    return "$value $unit" + if (value == 1L) "" else "s"
}
