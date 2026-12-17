package app.noticesync.ui

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.noticesync.WhatsAppAutoImportViewModel
import app.noticesync.WhatsAppNotificationListener
import app.noticesync.data.WhatsAppChat
import app.noticesync.data.WhatsAppRules
import app.noticesync.isWhatsAppNotificationAccessGranted

/** Settings → WhatsApp Auto-import: master toggle, access grant, detected chats. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppAutoImportScreen(
    viewModel: WhatsAppAutoImportViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val masterEnabled by viewModel.masterEnabled.collectAsState()
    val chats by viewModel.chats.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var accessGranted by remember { mutableStateOf(isWhatsAppNotificationAccessGranted(context)) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    // Group-name filter: partial, case-insensitive match on the group/chat name.
    val filteredChats = remember(chats, searchQuery) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            chats
        } else {
            chats.filter { app.noticesync.data.WhatsAppRules.matchesChatLabel(it.label, query) }
        }
    }

    // Hidden while master is OFF; start fresh when it is turned back on.
    LaunchedEffect(masterEnabled) {
        if (masterEnabled == false) searchQuery = ""
    }

    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var result by remember(masterEnabled, accessGranted) { mutableStateOf<String?>(null) }

    fun refreshAccess() {
        accessGranted = isWhatsAppNotificationAccessGranted(context)
        if (accessGranted) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(context, WhatsAppNotificationListener::class.java),
                )
            } catch (_: Exception) {
                // System binds the listener when access is granted.
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshAccess()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) { viewModel.refreshUser() }

    fun openNotificationAccessSettings() {
        val component = ComponentName(context, WhatsAppNotificationListener::class.java)
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                    putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        component.flattenToString(),
                    )
                }
            } else {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
                // Device has no notification-access settings screen.
            }
        }
    }

    val account by viewModel.userId.collectAsState()
    var consent by remember(account, accessGranted) { mutableStateOf(false) }
    if (consent) NotificationConsent(
        grantAccess = !accessGranted,
        onAccept = {
            consent = false
            if (!accessGranted) openNotificationAccessSettings()
            else if (masterEnabled == false) viewModel.setAutoImportEnabled(true)
        },
        onDecline = { consent = false },
    )
    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        contentColor = MaterialTheme.colorScheme.onSurface,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                title = { Text(text = "WhatsApp Auto-import") },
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
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Notification access",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (accessGranted) {
                                "Status: Granted — NoticeSync can receive WhatsApp notifications."
                            } else {
                                "Status: Not granted — enable NoticeSync notification access in Android settings."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (accessGranted) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        Text(
                            "Android grants access to all notifications. Only selected WhatsApp chats import locally. " +
                                "New chats start off. Chat names, types, IDs and detection times stay on this phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!accessGranted) {
                            GlassButton(onClick = { consent = true }) {
                                Text(text = "Grant notification access")
                            }
                        } else {
                            GlassOutline(onClick = { openNotificationAccessSettings() }) {
                                Text(text = "Open notification access settings")
                            }
                        }
                    }
                }
            }

            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-import from WhatsApp",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when (masterEnabled) {
                                        null -> "Loading…"
                                        true -> "On — only chats switched ON below are imported."
                                        false -> "Off — no WhatsApp notifications are processed."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (masterEnabled == null) {
                                CircularProgressIndicator()
                            } else {
                                SquishSwitch(
                                    label = "Auto-import from WhatsApp",
                                    checked = masterEnabled == true,
                                    onCheckedChange = { enable ->
                                        if (enable) consent = true else viewModel.setAutoImportEnabled(false)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Detected groups + search sit directly below the master toggle.
            // With the master OFF they are hidden entirely and nothing imports;
            // per-group switches are kept in Room and return when master is ON again.
            if (masterEnabled == true) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Detected groups",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Turn on a group to import notices from active and new notifications. " +
                            "For older messages, share or paste the text into NoticeSync.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    GlassOutline(onClick = {
                        refreshing = true
                        refreshScope.launch {
                            try { result = viewModel.refreshNotifications() }
                            finally { refreshing = false }
                        }
                    }, enabled = !refreshing && accessGranted, modifier = Modifier.fillMaxWidth()) {
                        Text(if (refreshing) "Refreshing…" else "Refresh WhatsApp")
                    }
                    result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(text = "Search groups") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                GlassIcon(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear search",
                                    )
                                }
                            }
                        },
                    )
                }
            }

            if (masterEnabled == true) {
                if (chats.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "No groups detected yet — waiting for a WhatsApp " +
                                    "group notification.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else if (filteredChats.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "No groups match \"${searchQuery.trim()}\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(items = filteredChats, key = { it.chatKey }) { chat ->
                        WhatsAppChatRow(
                            chat = chat,
                            toggleEnabled = masterEnabled != null,
                            onToggle = { enabled ->
                                viewModel.setChatEnabled(chat.chatKey, enabled)
                            },
                        )
                    }
                }
            }


        }
    }
}

@Composable
private fun WhatsAppChatRow(
    chat: WhatsAppChat,
    toggleEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = chat.displayLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = when {
                        chat.ambiguous ->
                            "Skipped: another chat has the same name, so this chat cannot be " +
                                "identified reliably yet."
                        chat.enabled -> "Auto-import ON"
                        else -> "OFF (default)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (chat.ambiguous) {
                        MaterialTheme.colorScheme.error
                    } else if (chat.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text = if (chat.stableId != null) {
                        "Conversation ID available"
                    } else {
                        "Identified by chat name"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SquishSwitch(
                label = chat.displayLabel,
                checked = chat.enabled && !chat.ambiguous,
                enabled = !chat.ambiguous && toggleEnabled,
                onCheckedChange = onToggle,
            )
        }
    }
}
