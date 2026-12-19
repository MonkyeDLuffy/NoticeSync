package app.noticesync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.noticesync.GroupSendUiState
import app.noticesync.GroupsViewModel
import app.noticesync.NoticeDateHelper
import app.noticesync.data.formatReminderOffset
import app.noticesync.data.formatReminderOffsets
import app.noticesync.preview

/**
 * Admin Send popup for one group. It reuses the inbox parser / OCR / notice
 * editor for input, then previews title, short summary, deadline, proposed
 * audience (from the group's actual configured labels + aliases), recipient
 * count, and an explicit Send to all checkbox. Ambiguous or unmatched notices
 * never send until the admin chooses an audience or explicitly ticks Send to all.
 */
@Composable
fun SendNoticeDialog(
    viewModel: GroupsViewModel,
    state: GroupSendUiState,
    onImportPdf: () -> Unit,
    onDismiss: () -> Unit,
) {
    val preview = state.preview()
    var showPaste by remember { mutableStateOf(false) }
    var showCreateEditor by remember { mutableStateOf(false) }
    var showEditEditor by remember { mutableStateOf(false) }
    var showOriginalText by remember(state.clientKey) { mutableStateOf(false) }
    var showCustomReminder by remember(state.clientKey) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 720.dp)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Send notice", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = state.groupName.ifBlank { "Group" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    GlassTextButton(onClick = onDismiss, enabled = !state.sending) {
                        Text("Close")
                    }
                }

                if (state.loadingGroup) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                val controlsEnabled = !state.importing && !state.sending
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    GlassTextButton(
                        onClick = onImportPdf,
                        enabled = controlsEnabled,
                    ) { Text("Import PDF") }
                    GlassTextButton(
                        onClick = { showPaste = true },
                        enabled = controlsEnabled,
                    ) { Text("Paste paragraph") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassTextButton(
                        onClick = { showCreateEditor = true },
                        enabled = controlsEnabled,
                    ) { Text("Create notice") }
                    if (state.hasDraft) {
                        GlassTextButton(
                            onClick = { showEditEditor = true },
                            enabled = controlsEnabled,
                        ) { Text("Edit notice") }
                    }
                }

                if (state.importing) {
                    state.importMessage?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (state.importMessage != null) {
                    Text(
                        text = state.importMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (state.importError != null) {
                    Text(
                        text = state.importError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (!state.hasDraft) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text(
                            text = "Import a PDF, paste a paragraph, or create a notice to preview it here before sending.",
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text("Admin draft preview", style = MaterialTheme.typography.labelLarge)
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = state.title.ifBlank { "Untitled notice" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = state.body.ifBlank { "No summary yet. Edit the notice to add one." },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "Deadline · " + (
                                    state.deadlineIso?.let {
                                        NoticeDateHelper.formatIsoToLocal(it) ?: it
                                    } ?: "No deadline"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (state.reminderOffsets.isNotEmpty()) {
                                Text(
                                    text = "Admin reminders · " +
                                        formatReminderOffsets(state.reminderOffsets) +
                                        " before due",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                text = if (state.sendToAll) {
                                    "Audience · All group members (Send to all)"
                                } else if (preview.effectiveLabel != null) {
                                    "Audience · ${preview.effectiveLabel}"
                                } else {
                                    "Audience · Not selected"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (!state.originalText.isNullOrBlank()) {
                                GlassTextButton(
                                    onClick = { showOriginalText = !showOriginalText },
                                    enabled = controlsEnabled,
                                ) {
                                    Text(if (showOriginalText) "Hide original text" else "View original text")
                                }
                                if (showOriginalText) {
                                    Text(
                                        text = state.originalText.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    if (state.reviewFlags.isNotEmpty()) {
                        Text(
                            text = "Review notes",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        state.reviewFlags.take(5).forEach { flag ->
                            Text(
                                text = "• $flag",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    HorizontalDivider()

                    Text("Audience for this group", style = MaterialTheme.typography.labelLarge)
                    val audienceHint = when {
                        state.sendToAll -> "Send to all is checked: every group member will receive this notice."
                        preview.effectiveLabel != null && state.selectedLabel == null ->
                            "Proposed audience: ${preview.effectiveLabel}"
                        preview.effectiveLabel != null ->
                            "Selected audience: ${preview.effectiveLabel}"
                        preview.resolution.ambiguous ->
                            preview.resolution.reason
                                ?: "Audience is ambiguous. Select one configured label."
                        else ->
                            preview.resolution.reason
                                ?: "Select a configured audience label."
                    }
                    Text(
                        text = audienceHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!state.sendToAll && preview.effectiveLabel == null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )

                    if (state.labels.isEmpty()) {
                        Text(
                            text = "No audience labels are configured for this group yet. Add labels from the group menu, or explicitly use Send to all.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        state.labels.forEach { label ->
                            val selected = !state.sendToAll &&
                                preview.effectiveLabel.equals(label.label, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        enabled = controlsEnabled && !state.sendToAll,
                                    ) {
                                        viewModel.selectSendLabel(label.label)
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = { viewModel.selectSendLabel(label.label) },
                                    enabled = controlsEnabled && !state.sendToAll,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = label.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (label.aliases.isNotEmpty()) {
                                        Text(
                                            text = "Aliases: ${label.aliases.joinToString(", ")}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (preview.resolution.matchedLabels.any {
                                            it.equals(label.label, ignoreCase = true)
                                        }
                                    ) {
                                        Text(
                                            text = "Matched from the notice text",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = state.sendToAll,
                            onCheckedChange = { viewModel.setSendToAll(it) },
                            enabled = controlsEnabled,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Send to all",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Explicitly deliver to every member of this group, ignoring audience labels.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    HorizontalDivider()
                    Text("Reminders", style = MaterialTheme.typography.labelLarge)
                    if (state.deadlineIso == null) {
                        Text(
                            text = state.deadlineClearedReason
                                ?: "Add a confirmed deadline and time to set optional admin reminders.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.deadlineClearedReason != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    } else {
                        Text(
                            text = "Optional countdown alerts attached to this notice. Students' own enabled reminders are merged with these.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val quick = listOf(30L to "30 min before", 60L to "1 hour before")
                            quick.forEach { (minutes, label) ->
                                val selected = state.reminderOffsets.contains(minutes)
                                if (selected) {
                                    GlassButton(
                                        onClick = { viewModel.removeSendReminderOffset(minutes) },
                                        modifier = Modifier.weight(1f),
                                        enabled = controlsEnabled,
                                    ) { Text("$label ✓") }
                                } else {
                                    GlassOutline(
                                        onClick = { viewModel.toggleSendReminderOffset(minutes) },
                                        modifier = Modifier.weight(1f),
                                        enabled = controlsEnabled,
                                    ) { Text(label) }
                                }
                            }
                        }
                        if (state.reminderOffsets.isEmpty()) {
                            Text(
                                text = "No admin reminders selected.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text("Selected timings", style = MaterialTheme.typography.labelMedium)
                            state.reminderOffsets.sortedDescending().forEach { minutes ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${formatReminderOffset(minutes)} before due",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    GlassTextButton(
                                        onClick = { viewModel.removeSendReminderOffset(minutes) },
                                        enabled = controlsEnabled,
                                    ) { Text("Remove") }
                                }
                            }
                        }
                        GlassOutline(
                            onClick = { showCustomReminder = true },
                            enabled = controlsEnabled,
                        ) { Text("Add custom reminder") }
                    }

                    HorizontalDivider()

                    val recipientCount = preview.recipientCount
                    Text(
                        text = "Recipients · $recipientCount of ${state.members.size} member" +
                            (if (state.members.size == 1) "" else "s"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (recipientCount > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    if (!state.sendToAll && recipientCount == 0) {
                        Text(
                            text = if (preview.effectiveLabel == null) {
                                "Choose an audience label or explicitly tick Send to all. Sending is disabled until recipients are resolved."
                            } else {
                                "No group members are assigned to ${preview.effectiveLabel}. Sending is disabled."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (state.sendToAll && state.members.isEmpty()) {
                        Text(
                            text = "This group has no members to send to.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                }

                if (state.sendError != null) {
                    Text(
                        text = state.sendError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (state.sending) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassTextButton(onClick = onDismiss, enabled = !state.sending) {
                        Text("Cancel")
                    }
                    GlassButton(
                        onClick = { viewModel.sendNotice() },
                        enabled = state.hasDraft && preview.canSend,
                    ) {
                        Text(if (state.sending) "Sending…" else "Send notice")
                    }
                }
            }
        }
    }

    if (showPaste) {
        PasteTextDialog(
            title = "Paste paragraph",
            confirmLabel = "Parse",
            onDismiss = { showPaste = false },
            onImport = { text ->
                showPaste = false
                viewModel.applySendPastedText(text)
            },
        )
    }

    if (showCreateEditor) {
        EditNoticeDialog(
            title = "Create group notice",
            initialTitle = "",
            initialBody = "",
            initialAudience = "",
            initialDeadline = null,
            confirmLabel = "Preview",
            onDismiss = { showCreateEditor = false },
            onConfirm = { title, body, audience, deadline ->
                val valid = title.isNotBlank() && body.isNotBlank()
                if (valid) {
                    viewModel.createSendManual(title, body, audience, deadline)
                    showCreateEditor = false
                }
                valid
            },
        )
    }

    if (showEditEditor && state.hasDraft) {
        EditNoticeDialog(
            title = "Edit notice",
            initialTitle = state.title,
            initialBody = state.body,
            initialAudience = state.intendedAudience,
            initialDeadline = state.deadlineIso,
            confirmLabel = "Update preview",
            onDismiss = { showEditEditor = false },
            onConfirm = { title, body, audience, deadline ->
                val valid = title.isNotBlank() && body.isNotBlank()
                if (valid) {
                    viewModel.updateSendDraft(title, body, audience, deadline)
                    showEditEditor = false
                }
                valid
            },
        )
    }

    if (showCustomReminder && state.deadlineIso != null) {
        Dialog(onDismissRequest = { showCustomReminder = false }) {
            var duration by remember { mutableStateOf("") }
            var unit by remember { mutableStateOf("Minutes") }
            var error by remember { mutableStateOf<String?>(null) }
            DialogCard {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Add custom reminder", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Choose how long before the deadline students should be reminded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = duration,
                        onValueChange = {
                            duration = it.filter(Char::isDigit).take(8)
                            error = null
                        },
                        label = { Text("Duration") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Choice("Unit", unit, listOf("Minutes", "Hours", "Days")) {
                        unit = it
                        error = null
                    }
                    error?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    GlassButton(onClick = {
                        val minutes = (duration.toLongOrNull() ?: 0L) * when (unit) {
                            "Days" -> 1440L
                            "Hours" -> 60L
                            else -> 1L
                        }
                        when {
                            minutes <= 0L -> error = "Enter a positive duration"
                            !viewModel.addSendReminderOffset(minutes) ->
                                error = "This reminder already exists"
                            else -> showCustomReminder = false
                        }
                    }) { Text("Add reminder") }
                    GlassTextButton(onClick = { showCustomReminder = false }) { Text("Cancel") }
                }
            }
        }
    }
}
