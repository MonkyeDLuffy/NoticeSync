package app.noticesync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.noticesync.AuthViewModel
import app.noticesync.NoticeActionState
import app.noticesync.NoticeDateHelper
import app.noticesync.NoticeUiState
import app.noticesync.NoticeViewModel
import app.noticesync.data.Notice
import app.noticesync.data.PublishTarget

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticeScreen(
    viewModel: NoticeViewModel,
    authViewModel: AuthViewModel,
    onProfile: () -> Unit,
    onImportPdf: () -> Unit,
    canPublish: Boolean,
    publishTargets: List<PublishTarget>,
    modifier: Modifier = Modifier,
) {
    val uiState = viewModel.ui.observeAsState(NoticeUiState.Loading).value
    val actionState = viewModel.action.observeAsState(NoticeActionState.Idle).value

    var showPublishDialog by remember { mutableStateOf(false) }
    var selectedNotice by remember { mutableStateOf<Notice?>(null) }

    // Close the dialog after a successful publish; the feed is refreshed by
    // the ViewModel.
    LaunchedEffect(showPublishDialog, actionState) {
        if (showPublishDialog && actionState is NoticeActionState.Success) {
            showPublishDialog = false
            viewModel.clearAction()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Notices") },
                actions = {
                    TextButton(onClick = onProfile) {
                        Text(text = "Profile")
                    }
                    TextButton(onClick = { authViewModel.logout() }) {
                        Text(text = "Sign out")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).padding(16.dp).fillMaxSize()) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (uiState) {
                    is NoticeUiState.Loading -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 48.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text(text = "Loading notices…", modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    is NoticeUiState.Empty -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 48.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(text = "No notices yet.", style = MaterialTheme.typography.titleMedium)
                            Button(onClick = { viewModel.retry() }) {
                                Text(text = "Refresh")
                            }
                        }
                    }
                    is NoticeUiState.Error -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 48.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = uiState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Button(onClick = { viewModel.retry() }) {
                                Text(text = "Retry")
                            }
                        }
                    }
                    is NoticeUiState.Loaded -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            state = rememberLazyListState(),
                        ) {
                            items(items = uiState.notices, key = { it.id }) { notice ->
                                NoticeItem(
                                    notice = notice,
                                    onClick = { selectedNotice = notice },
                                )
                            }
                        }
                    }
                }

                if (actionState is NoticeActionState.Failure && !showPublishDialog) {
                    Text(
                        text = actionState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            // Rep actions. "Import PDF" is the primary action; manual entry is
            // still available as a secondary path.
            if (canPublish) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomEnd),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            viewModel.clearAction()
                            showPublishDialog = true
                        },
                    ) {
                        Text(text = "New notice")
                    }
                    Button(onClick = onImportPdf) {
                        Text(text = "Import PDF")
                    }
                }
            }

            if (showPublishDialog) {
                PublishDialog(
                    onDismiss = { showPublishDialog = false },
                    publishTargets = publishTargets,
                    onPublish = { title, body, classId, audience, sectionId, deadline ->
                        viewModel.publishNotice(
                            title = title,
                            body = body,
                            classId = classId,
                            audience = audience,
                            sectionId = sectionId,
                            deadline = deadline,
                        )
                    },
                    isSaving = actionState is NoticeActionState.Saving,
                    errorMessage = (actionState as? NoticeActionState.Failure)?.message,
                )
            }

            selectedNotice?.let { notice ->
                NoticeDetailDialog(
                    onDismiss = { selectedNotice = null },
                    notice = notice,
                )
            }
        }
    }
}

@Composable
private fun PublishDialog(
    onDismiss: () -> Unit,
    publishTargets: List<PublishTarget>,
    onPublish: (title: String, body: String, classId: String, audience: String, sectionId: String?, deadline: String?) -> Unit,
    isSaving: Boolean,
    errorMessage: String?,
) {
    val classTargets = publishTargets.filter { it.sectionId.isNullOrBlank() }
    val sectionTargets = publishTargets.filter { !it.sectionId.isNullOrBlank() }
    val availableAudiences = buildList {
        if (classTargets.isNotEmpty()) add("class")
        if (sectionTargets.isNotEmpty()) add("section")
    }

    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var deadline by remember { mutableStateOf("") }
    var audience by remember(publishTargets) {
        mutableStateOf(availableAudiences.firstOrNull() ?: "section")
    }
    var selectedTarget by remember(publishTargets, audience) {
        mutableStateOf(
            if (audience == "class") classTargets.firstOrNull() else sectionTargets.firstOrNull(),
        )
    }
    var audienceExpanded by remember { mutableStateOf(false) }
    var targetExpanded by remember { mutableStateOf(false) }

    val targetLabel = { target: PublishTarget ->
        if (target.sectionId.isNullOrBlank()) {
            "${target.classId} (all sections)"
        } else {
            "${target.classId} / ${target.sectionId}"
        }
    }
    val deadlineValid = deadline.isBlank() || NoticeDateHelper.normalizeToIsoUtc(deadline) != null
    val canPublish = title.isNotBlank() &&
        body.isNotBlank() &&
        selectedTarget != null &&
        (audience != "section" || !selectedTarget?.sectionId.isNullOrBlank()) &&
        deadlineValid

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Publish notice",
                    style = MaterialTheme.typography.headlineSmall,
                )
                TextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(text = "Title") },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(text = "Body") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Publish target (from your Worker permissions)",
                    style = MaterialTheme.typography.labelLarge,
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { targetExpanded = true },
                        enabled = publishTargets.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Publish to: ${selectedTarget?.let(targetLabel) ?: "choose a target"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    DropdownMenu(
                        expanded = targetExpanded,
                        onDismissRequest = { targetExpanded = false },
                    ) {
                        val targetsForAudience =
                            if (audience == "class") classTargets else sectionTargets
                        targetsForAudience.forEach { target ->
                            DropdownMenuItem(
                                onClick = {
                                    selectedTarget = target
                                    targetExpanded = false
                                },
                                text = { Text(text = targetLabel(target)) },
                            )
                        }
                    }
                }

                Text(
                    text = "Audience",
                    style = MaterialTheme.typography.labelLarge,
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { audienceExpanded = true },
                        enabled = availableAudiences.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Audience: $audience",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    DropdownMenu(
                        expanded = audienceExpanded,
                        onDismissRequest = { audienceExpanded = false },
                    ) {
                        availableAudiences.forEach { option ->
                            DropdownMenuItem(
                                onClick = {
                                    audience = option
                                    selectedTarget = if (option == "class") {
                                        classTargets.firstOrNull()
                                    } else {
                                        sectionTargets.firstOrNull()
                                    }
                                    audienceExpanded = false
                                },
                                text = { Text(text = option) },
                            )
                        }
                    }
                }

                TextField(
                    value = deadline,
                    onValueChange = { deadline = it },
                    label = { Text(text = "Deadline (optional)") },
                    supportingText = {
                        Text(
                            text = when {
                                deadline.isBlank() -> "YYYY-MM-DD HH:MM or ISO-8601 UTC"
                                deadlineValid -> NoticeDateHelper.formatIsoToLocal(
                                    NoticeDateHelper.normalizeToIsoUtc(deadline),
                                ) ?: "Stored as UTC"
                                else -> "Not a valid date/time yet."
                            },
                        )
                    },
                    isError = !deadlineValid,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (publishTargets.isEmpty()) {
                    Text(
                        text = "No permitted publish targets were returned for this account.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    Button(
                        onClick = {
                            val target = selectedTarget ?: return@Button
                            onPublish(
                                title.trim(),
                                body.trim(),
                                target.classId,
                                audience,
                                if (audience == "section") target.sectionId else null,
                                NoticeDateHelper.normalizeToIsoUtc(deadline),
                            )
                        },
                        enabled = canPublish && !isSaving,
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(text = "Publish")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeDetailDialog(
    onDismiss: () -> Unit,
    notice: Notice,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = notice.title,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = notice.body,
                    style = MaterialTheme.typography.bodyMedium,
                )
                notice.deadline?.let { deadline ->
                    val local = NoticeDateHelper.formatIsoToLocal(deadline)
                    Text(
                        text = "Deadline: ${local ?: deadline}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (notice.updated) {
                    Text(
                        text = "Updated (deadline corrected)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "Audience: ${notice.audience}" +
                        (if (notice.sectionId != null) " / ${notice.sectionId}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onDismiss) {
                    Text(text = "Close")
                }
            }
        }
    }
}

@Composable
private fun NoticeItem(
    notice: Notice,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = notice.title,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = notice.body,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
            )
            notice.deadline?.let { deadline ->
                val local = NoticeDateHelper.formatIsoToLocal(deadline)
                Text(
                    text = "Deadline: ${local ?: deadline}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (notice.updated) {
                Text(
                    text = "Updated (deadline corrected)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = "Audience: ${notice.audience}" +
                    (if (notice.sectionId != null) " / ${notice.sectionId}" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
