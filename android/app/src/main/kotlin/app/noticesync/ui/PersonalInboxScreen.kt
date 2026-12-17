package app.noticesync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.noticesync.InboxImportState
import app.noticesync.NoticeDateHelper
import app.noticesync.PersonalInboxViewModel
import app.noticesync.data.NoticeRelevance
import app.noticesync.data.PersonalNotice
import app.noticesync.data.Profile
import app.noticesync.data.ReviewDecision
import kotlinx.coroutines.launch

/**
 * The default screen after onboarding: a private, on-device inbox.
 *
 * Imports and manual notices are stored in Room scoped by signed-in user id.
 * Nothing on this screen calls POST /notices or touches shared D1 notices.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PersonalInboxScreen(
    viewModel: PersonalInboxViewModel,
    profile: Profile?,
    profileError: String?,
    unreadCount: Int = 0,
    openNoticeId: String? = null,
    onOpenNoticeHandled: () -> Unit = {},
    onChooseFile: () -> Unit,
    onProfile: () -> Unit,
    onInbox: () -> Unit,
    onSettings: () -> Unit,
    onRetryProfile: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val notices by viewModel.notices.collectAsState()
    val importState by viewModel.importState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var detailId by remember { mutableStateOf<String?>(null) }
    // A notice tapped from the notification/inbox opens its detail here once
    // the user's Room list has loaded. If it was deleted, safely clear it.
    LaunchedEffect(openNoticeId, notices) {
        val target = openNoticeId ?: return@LaunchedEffect
        if (notices.any { it.id == target }) {
            detailId = target
            onOpenNoticeHandled()
        } else {
            // The notice may still be loading from Room; allow a brief grace
            // period, then safely drop the open request (e.g. deleted notice).
            kotlinx.coroutines.delay(800)
            onOpenNoticeHandled()
        }
    }
    var showPasteDialog by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showReviewDialog by remember { mutableStateOf(false) }
    var reviewNoticeId by remember { mutableStateOf<String?>(null) }
    var dragActive by remember { mutableStateOf(false) }

    // A missing/deleted detail simply falls back to the list; never clear
    // detailId from a separate derived-state effect (it can race the open tap
    // with a stale null detail and immediately close the detail again).
    val detail = notices.firstOrNull { it.id == detailId }

    BackHandler(enabled = detail != null) { detailId = null }

    val dragTarget = remember(viewModel) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                dragActive = true
            }

            override fun onExited(event: DragAndDropEvent) {
                dragActive = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                dragActive = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                dragActive = false
                val clip = event.toAndroidDragEvent().clipData ?: return false
                for (index in 0 until clip.itemCount) {
                    val item = clip.getItemAt(index)
                    val uri = item.uri
                    if (uri != null) {
                        viewModel.importContentUri(uri)
                        return true
                    }
                    val text = item.text?.toString()
                    if (!text.isNullOrBlank()) {
                        viewModel.importText(text, sourceName = "Dropped text")
                        return true
                    }
                }
                return false
            }
        }
    }

    val deleteWithUndo: (PersonalNotice) -> Unit = { notice ->
        viewModel.deleteNotice(notice)
        detailId = null
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Notice deleted",
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.restoreNotice(notice)
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event ->
                    event.mimeTypes().any { mime ->
                        mime == "application/pdf" ||
                            mime.startsWith("text/") ||
                            mime == "application/octet-stream"
                    }
                },
                target = dragTarget,
            ),
        topBar = {
            if (detail != null) {
                TopAppBar(
                    title = { Text(text = "Notice") },
                    navigationIcon = {
                        IconButton(onClick = { detailId = null }) {
                            Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { deleteWithUndo(detail) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete notice",
                            )
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(text = "My notices") },
                    actions = {
                        TextButton(
                            onClick = onInbox,
                        ) {
                            Text(text = "Inbox ($unreadCount unread)")
                        }
                        TextButton(onClick = onProfile) {
                            Text(text = "Profile")
                        }
                        TextButton(onClick = onSettings) {
                            Text(text = "Settings")
                        }
                        TextButton(onClick = onSignOut) {
                            Text(text = "Sign out")
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        if (detail != null) {
            PersonalNoticeDetail(
                notice = detail,
                onSave = { title, body, audience, deadline ->
                    val saved = viewModel.updateNotice(
                        notice = detail,
                        title = title,
                        body = body,
                        intendedAudience = audience,
                        deadlineText = deadline.orEmpty(),
                    )
                    if (saved) {
                        detailId = null
                        scope.launch {
                            snackbarHostState.showSnackbar("Notice updated")
                        }
                    }
                    saved
                },
                onDelete = { deleteWithUndo(detail) },
                onRegenerate = { viewModel.regenerateBody(detail) },
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
            )
        } else {
            InboxList(
                notices = notices,
                profile = profile,
                profileError = profileError,
                importState = importState,
                dragActive = dragActive,
                onChooseFile = onChooseFile,
                onPasteText = { showPasteDialog = true },
                onCreateNotice = { showCreateDialog = true },
                onDismissImport = viewModel::dismissImportState,
                onCancelImport = { viewModel.cancelImport() },
                onOpenNotice = { detailId = it.id },
                onReviewNotice = { notice ->
                    reviewNoticeId = notice.id
                    showReviewDialog = true
                },
                onProfile = onProfile,
                onRetryProfile = onRetryProfile,
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
            )
        }
    }

    if (showPasteDialog) {
        PasteTextDialog(
            onDismiss = { showPasteDialog = false },
            onImport = { text ->
                viewModel.importText(text)
                showPasteDialog = false
            },
        )
    }

    if (showCreateDialog) {
        EditNoticeDialog(
            title = "Create notice",
            initialTitle = "",
            initialBody = "",
            initialAudience = "",
            initialDeadline = null,
            confirmLabel = "Save locally",
            onDismiss = { showCreateDialog = false },
            onConfirm = { title, body, audience, deadline ->
                val saved = viewModel.createNotice(title, body, audience, deadline.orEmpty())
                if (saved) showCreateDialog = false
                saved
            },
        )
    }

    // Review dialog for an unreviewed "Needs review" notice.
    if (showReviewDialog) {
        val reviewNotice = notices.firstOrNull { it.id == reviewNoticeId }
        if (reviewNotice != null) {
            ReviewNoticeDialog(
                notice = reviewNotice,
                onDismiss = {
                    showReviewDialog = false
                    reviewNoticeId = null
                },
                onConfirm = { decision ->
                    viewModel.confirmReviewDecision(reviewNotice, decision)
                    showReviewDialog = false
                    reviewNoticeId = null
                },
            )
        }
    }
}

@Composable
private fun InboxList(
    notices: List<PersonalNotice>,
    profile: Profile?,
    profileError: String?,
    importState: InboxImportState,
    dragActive: Boolean,
    onChooseFile: () -> Unit,
    onPasteText: () -> Unit,
    onCreateNotice: () -> Unit,
    onDismissImport: () -> Unit,
    onCancelImport: () -> Unit,
    onOpenNotice: (PersonalNotice) -> Unit,
    onReviewNotice: (PersonalNotice) -> Unit,
    onProfile: () -> Unit,
    onRetryProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Personal inbox",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (profile == null) {
                        Text(
                            text = profileError?.let {
                                "Profile could not load ($it). Local notices are still available; relevance needs review."
                            } ?: "Your class profile is not loaded yet, so relevance needs review.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = onRetryProfile) {
                                Text(text = "Retry profile")
                            }
                            TextButton(onClick = onProfile) {
                                Text(text = "Complete profile")
                            }
                        }
                    } else {
                        Text(
                            text = "${profile.courseBranch} · Batch ${profile.batchYear} · Section ${profile.section}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Stored only on this phone. Not shared notices.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (dragActive) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Drop a PDF or text file to import",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (importState !is InboxImportState.Idle) {
            item {
                ImportStatusCard(
                    state = importState,
                    onDismiss = onDismissImport,
                    onCancel = onCancelImport,
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onChooseFile,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Import PDF")
                }
                Text(
                    text = "The picker also accepts a .txt file. Drag-and-drop works where Android provides it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onPasteText,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = "Paste text")
                    }
                    OutlinedButton(
                        onClick = onCreateNotice,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = "Create notice")
                    }
                }
            }
        }

        if (notices.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "No personal notices yet",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Import a PDF, paste text, or create one manually.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(items = notices, key = { it.id }) { notice ->
                PersonalNoticeCard(
                    notice = notice,
                    onClick = { onOpenNotice(notice) },
                    onReview = { onReviewNotice(notice) },
                )
            }
        }
    }
}

@Composable
private fun ImportStatusCard(
    state: InboxImportState,
    onDismiss: () -> Unit,
    onCancel: () -> Unit = {},
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state) {
            is InboxImportState.Importing -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        progress = state.progress,
                    )
                }
            }
            is InboxImportState.Cancelled -> {
                Text(
                    text = "Import cancelled",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "No notice was saved.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            is InboxImportState.OcrNeeded -> {
                Text(
                    text = "OCR needed",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = "This PDF appears to be image-only (scanned or a screenshot). " +
                        "No selectable text could be read, so no notice was saved. " +
                        "Try importing it again — scanned pages are now recognized on-device.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            is InboxImportState.Failed -> {
                Text(
                    text = "Import failed",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(text = state.message, style = MaterialTheme.typography.bodyMedium)
            }
            is InboxImportState.Imported -> {
                Text(
                    text = "Saved to your inbox",
                    style = MaterialTheme.typography.titleSmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RelevanceBadge(state.notice.relevance)
                    Text(
                        text = state.notice.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.reviewFlags.take(3).forEach { flag ->
                    Text(
                        text = "• $flag",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is InboxImportState.Idle -> Unit
        }
        if (state is InboxImportState.Importing) {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(text = "Cancel")
            }
        } else if (state !is InboxImportState.Importing && state !is InboxImportState.Idle) {
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(text = "Dismiss")
            }
        }
        }
    }
}

@Composable
private fun PersonalNoticeCard(
    notice: PersonalNotice,
    onClick: () -> Unit,
    onReview: (() -> Unit)? = null,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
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
                RelevanceBadge(notice.relevance)
                Text(
                    text = notice.source.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = notice.title,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = notice.body,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            notice.deadlineIso?.let { deadline ->
                Text(
                    text = "Deadline: ${NoticeDateHelper.formatIsoToLocal(deadline) ?: deadline}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = if (notice.intendedAudience.isBlank()) {
                    "Audience: not stated"
                } else {
                    "Audience: ${notice.intendedAudience}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Created: ${NoticeDateHelper.formatLocal(java.util.Date(notice.createdAt)) ?: "Unknown"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Review action for unreviewed "Needs review" notices.
            if (notice.relevance == NoticeRelevance.NEEDS_REVIEW &&
                notice.reviewDecision == ReviewDecision.NONE &&
                onReview != null
            ) {
                TextButton(
                    onClick = onReview,
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text(text = "Review notice")
                }
            }
        }
    }
}

@Composable
fun RelevanceBadge(relevance: NoticeRelevance) {
    val colors = when (relevance) {
        NoticeRelevance.FOR_YOU -> MaterialTheme.colorScheme.primaryContainer to
            MaterialTheme.colorScheme.onPrimaryContainer
        NoticeRelevance.NOT_YOURS -> MaterialTheme.colorScheme.errorContainer to
            MaterialTheme.colorScheme.onErrorContainer
        NoticeRelevance.NEEDS_REVIEW -> MaterialTheme.colorScheme.tertiaryContainer to
            MaterialTheme.colorScheme.onTertiaryContainer
    }
    Surface(
        color = colors.first,
        contentColor = colors.second,
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = relevance.label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PersonalNoticeDetail(
    notice: PersonalNotice,
    onSave: (title: String, body: String, audience: String, deadline: String?) -> Boolean,
    onDelete: () -> Unit,
    onRegenerate: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var title by remember(notice.id) { mutableStateOf(notice.title) }
    var body by remember(notice.id) { mutableStateOf(notice.body) }
    var originalTextVisible by remember(notice.id) { mutableStateOf(false) }
    var audience by remember(notice.id) { mutableStateOf(notice.intendedAudience) }
    var deadlineIso by remember(notice.id) { mutableStateOf(notice.deadlineIso) }
    var error by remember(notice.id) { mutableStateOf<String?>(null) }

    // Keep local edit fields in sync when the underlying notice changes
    // (for example after a regenerated summary is saved to Room).
    LaunchedEffect(notice) {
        title = notice.title
        body = notice.body
        audience = notice.intendedAudience
        deadlineIso = notice.deadlineIso
    }

    val deadlineValid = deadlineIso.isNullOrBlank() || NoticeDateHelper.normalizeToIsoUtc(deadlineIso) != null

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RelevanceBadge(notice.relevance)
            Text(
                text = notice.source.label +
                    (notice.sourceName?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "This notice is stored locally in your inbox and was not published.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TextField(
            value = title,
            onValueChange = { title = it; error = null },
            label = { Text(text = "Title") },
            modifier = Modifier.fillMaxWidth(),
        )
        TextField(
            value = body,
            onValueChange = { body = it; error = null },
            label = { Text(text = "Body") },
            minLines = 6,
            modifier = Modifier.fillMaxWidth(),
        )
        // Original extracted text, kept locally and shown on demand.
        if (notice.originalText?.isNotBlank() == true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Original text",
                    style = MaterialTheme.typography.labelMedium,
                )
                TextButton(
                    onClick = { originalTextVisible = !originalTextVisible },
                ) {
                    Text(
                        text = if (originalTextVisible) "Hide original" else "View original",
                    )
                }
            }
            if (originalTextVisible) {
                Text(
                    text = notice.originalText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }
        }
        TextField(
            value = audience,
            onValueChange = { audience = it; error = null },
            label = { Text(text = "Intended audience") },
            supportingText = {
                Text(text = "e.g. CSE-2024 / Section B, Section A, or All students")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DeadlineDisplay(
            currentIso = deadlineIso,
            onChange = { deadlineIso = it },
        )
        Text(
            text = "Created: ${NoticeDateHelper.formatLocal(java.util.Date(notice.createdAt)) ?: "Unknown"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (error != null) {
            Text(
                text = error ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onRegenerate != null && notice.originalText?.isNotBlank() == true) {
                TextButton(onClick = onRegenerate) {
                    Text(text = "Regenerate summary")
                }
            }
            TextButton(onClick = onDelete) {
                Text(text = "Delete")
            }
            Button(
                onClick = {
                    if (!deadlineValid) {
                        error = "Deadline is not a valid date/time."
                    } else if (!onSave(title, body, audience, deadlineIso)) {
                        error = "Title and body are required."
                    }
                },
                enabled = title.isNotBlank() && body.isNotBlank(),
            ) {
                Text(text = "Save changes")
            }
        }
    }
}

@Composable
private fun PasteTextDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Paste notice text",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Title, audience, and deadline are extracted on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(text = "Notice text") },
                    minLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    Button(
                        onClick = { onImport(text) },
                        enabled = text.isNotBlank(),
                    ) {
                        Text(text = "Save to inbox")
                    }
                }
            }
        }
    }
}

@Composable
private fun EditNoticeDialog(
    title: String,
    initialTitle: String,
    initialBody: String,
    initialAudience: String,
    initialDeadline: String?,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (title: String, body: String, audience: String, deadline: String?) -> Boolean,
) {
    var noticeTitle by remember { mutableStateOf(initialTitle) }
    var body by remember { mutableStateOf(initialBody) }
    var audience by remember { mutableStateOf(initialAudience) }
    var deadlineIso by remember { mutableStateOf(initialDeadline) }
    var error by remember { mutableStateOf<String?>(null) }

    val deadlineValid = deadlineIso.isNullOrBlank() || NoticeDateHelper.normalizeToIsoUtc(deadlineIso) != null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(text = title, style = MaterialTheme.typography.headlineSmall)
                TextField(
                    value = noticeTitle,
                    onValueChange = { noticeTitle = it; error = null },
                    label = { Text(text = "Title") },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = body,
                    onValueChange = { body = it; error = null },
                    label = { Text(text = "Body") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = audience,
                    onValueChange = { audience = it; error = null },
                    label = { Text(text = "Intended audience") },
                    supportingText = {
                        Text(text = "e.g. CSE-2024 / Section B or Section A")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                DeadlineDisplay(
                    currentIso = deadlineIso,
                    onChange = { deadlineIso = it },
                )
                if (error != null) {
                    Text(
                        text = error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    Button(
                        onClick = {
                            if (!deadlineValid) {
                                error = "Deadline is not a valid date/time."
                            } else if (!onConfirm(noticeTitle, body, audience, deadlineIso)) {
                                error = "Title and body are required."
                            }
                        },
                        enabled = noticeTitle.isNotBlank() && body.isNotBlank(),
                    ) {
                        Text(text = confirmLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewNoticeDialog(
    notice: PersonalNotice,
    onDismiss: () -> Unit,
    onConfirm: (ReviewDecision) -> Unit,
) {
    var audience by remember(notice.id) { mutableStateOf(notice.intendedAudience) }
    var deadlineIso by remember(notice.id) { mutableStateOf(notice.deadlineIso) }
    var decision by remember(notice.id) { mutableStateOf(ReviewDecision.NONE) }
    var error by remember(notice.id) { mutableStateOf<String?>(null) }

    // Specific issues that need attention, shown separately from audience relevance.
    val audienceNeedsReview = notice.intendedAudience.isBlank()
    val deadlineNeedsReview = notice.deadlineIso.isNullOrBlank()
    val summaryNeedsReview = notice.body.isBlank()
    val issues = buildList {
        if (audienceNeedsReview) add("Audience — who this notice is for is not stated.")
        if (deadlineNeedsReview) add("Deadline — no due date/time has been set.")
        if (summaryNeedsReview) add("Summary — the notice body could not be summarized.")
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Review notice",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = notice.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )

                if (issues.isNotEmpty()) {
                    Text(
                        text = "These details need your attention:",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    issues.forEach { issue ->
                        Text(
                            text = "• $issue",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                TextField(
                    value = audience,
                    onValueChange = { audience = it; error = null },
                    label = { Text(text = "Intended audience") },
                    supportingText = {
                        Text(text = "e.g. CSE-2024 / Section B, Section A, or All students")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                DeadlineDisplay(
                    currentIso = deadlineIso,
                    onChange = { deadlineIso = it },
                )

                Text(
                    text = "Is this notice for you?",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RadioButton(
                            selected = decision == ReviewDecision.FOR_ME,
                            onClick = { decision = ReviewDecision.FOR_ME },
                        )
                        Text(text = "For me")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RadioButton(
                            selected = decision == ReviewDecision.NOT_FOR_ME,
                            onClick = { decision = ReviewDecision.NOT_FOR_ME },
                        )
                        Text(text = "Not for me")
                    }
                }

                if (error != null) {
                    Text(
                        text = error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    Button(
                        onClick = {
                            if (decision == ReviewDecision.NONE) {
                                error = "Select For me or Not for me before confirming."
                            } else {
                                onConfirm(decision)
                            }
                        },
                        enabled = decision != ReviewDecision.NONE,
                    ) {
                        Text(text = "Confirm review")
                    }
                }
            }
        }
    }
}
