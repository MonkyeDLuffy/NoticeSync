package app.noticesync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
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
import app.noticesync.data.AcademicGroup
import app.noticesync.data.NoticeRelevance
import app.noticesync.data.PersonalNotice
import app.noticesync.data.PersonalNoticeSource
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
    onRefresh: suspend () -> String,
    profile: Profile?,
    profileError: String?,
    unreadCount: Int = 0,
    openNoticeId: String? = null,
    onOpenNoticeHandled: () -> Unit = {},
    onChooseFile: () -> Unit,
    onProfile: () -> Unit,
    onGroups: () -> Unit,
    onInbox: () -> Unit,
    onSettings: () -> Unit,
    onRetryProfile: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val loaded by viewModel.notices.collectAsState()
    val notices = loaded.orEmpty()
    val importState by viewModel.importState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                val result = try { onRefresh() } finally { refreshing = false }
                snackbarHostState.showSnackbar(result)
            }
        }
    }

    var detailId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(openNoticeId) {
        val target = openNoticeId ?: return@LaunchedEffect
        if (viewModel.hasNotice(target)) {
            detailId = target
        } else {
            detailId = null
            snackbarHostState.showSnackbar("This notice is no longer available")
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
        contentColor = MaterialTheme.colorScheme.onSurface,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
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
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    title = { Text(text = "Notice") },
                    navigationIcon = {
                        GlassIcon(onClick = { detailId = null }) {
                            Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    },
                    actions = {
                        HoldDelete { deleteWithUndo(detail) }
                    },
                )
            } else {
                TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    title = { Text("My notices", style = MaterialTheme.typography.headlineSmall) },
                    actions = {
                        GlassIcon(onClick = onGroups) { Icon(Icons.Default.Groups, "Groups") }
                        GlassIcon(onClick = onInbox) {
                            BadgedBox(badge = {
                                if (unreadCount > 0) Badge { Text(if (unreadCount > 99) "99+" else "$unreadCount") }
                            }) { Icon(Icons.Default.Notifications, "Notification inbox, $unreadCount unread") }
                        }
                        GlassIcon(onClick = onProfile) { Icon(Icons.Default.Person, "Profile") }
                        GlassIcon(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                        if (profile == null) GlassIcon(onClick = onSignOut) { Icon(Icons.Default.Logout, "Sign out") }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState, modifier = Modifier.padding(bottom = 94.dp)) },
    ) { innerPadding ->
        if (detail != null) {
            // Acknowledge only after the observed Room list renders the target.
            if (detail.id == openNoticeId) {
                LaunchedEffect(openNoticeId) { onOpenNoticeHandled() }
            }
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
                onReview = { reviewNoticeId = detail.id; showReviewDialog = true },
                onRegenerate = { viewModel.regenerateBody(detail) },
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
            )
        } else {
            if (loaded == null) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(innerPadding))
            else androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = refresh,
                modifier = Modifier.padding(innerPadding).fillMaxSize(),
            ) {
                InboxList(
                    refresh = refresh,
                    refreshing = refreshing,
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
                    modifier = Modifier.fillMaxSize(),
                )
            }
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
                onConfirm = { corrected, decision ->
                    viewModel.confirmReviewDecision(corrected, decision)
                    showReviewDialog = false
                    reviewNoticeId = null
                },
            )
        }
    }
}

@Composable
private fun InboxList(
    refresh: () -> Unit,
    refreshing: Boolean,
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
    val layer = rememberGraphicsLayer()
    val behind = remember(layer) { Backdrop(layer) }
    Box(modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().captureBehind(behind),
            contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (profile != null) {
                            val groupHeader = AcademicGroup.headerLabel(
                                profile.groupType,
                                profile.groupValue,
                                profile.labGroup,
                            )
                            Text(
                                "${profile.courseBranch}  ·  Batch ${profile.batchYear}  ·  Section ${profile.section}" +
                                    (groupHeader?.let { "  ·  $it" } ?: ""),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            Column {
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
                                    GlassTextButton(onClick = onRetryProfile) {
                                        Text(text = "Retry profile")
                                    }
                                    GlassTextButton(onClick = onProfile) {
                                        Text(text = "Complete profile")
                                    }
                                }
                            }
                        }
                    }
                    GlassIcon(onClick = refresh, enabled = !refreshing) {
                        Icon(Icons.Default.Refresh, "Sync notices")
                    }
                }
            }

            if (dragActive) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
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
                        onChooseFile = onChooseFile,
                    )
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
        CompositionLocalProvider(LocalBackdrop provides behind) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp, 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple("Import", Icons.Default.FileUpload, onChooseFile),
                    Triple("Paste text", Icons.Default.ContentPaste, onPasteText),
                    Triple("Create", Icons.Default.Add, onCreateNotice)
                ).forEachIndexed { index, (label, icon, click) ->
                    DockAction(click, Modifier.weight(1f), index == 0) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(icon, if (index == 2) "Create notice" else null)
                            Text(label, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportStatusCard(
    onChooseFile: () -> Unit,
    state: InboxImportState,
    onDismiss: () -> Unit,
    onCancel: () -> Unit = {},
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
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
                        progress = { state.progress },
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
        if (state is InboxImportState.Failed || state is InboxImportState.OcrNeeded) {
            GlassOutline(onClick = onChooseFile) { Text("Choose another file") }
        }
        if (state is InboxImportState.Importing) {
            GlassTextButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(text = "Cancel")
            }
        } else if (state !is InboxImportState.Importing && state !is InboxImportState.Idle) {
            GlassTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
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
    GlassCard(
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RelevanceBadge(notice.relevance)
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (notice.source == PersonalNoticeSource.GROUP) {
                        GroupSourceBadge(notice.sourceName)
                    } else {
                        Text(
                            text = notice.source.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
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
                    text = "Due · ${NoticeDateHelper.formatIsoToLocal(deadline) ?: deadline}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = "Created: ${NoticeDateHelper.formatLocal(java.util.Date(notice.createdAt)) ?: "Unknown"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Keep review available for unresolved notices, including older saved rows.
            if (notice.relevance == NoticeRelevance.NEEDS_REVIEW &&
                onReview != null
            ) {
                GlassTextButton(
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
private fun GroupSourceBadge(groupName: String?) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = groupName?.takeIf { it.isNotBlank() } ?: "Group",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun RelevanceBadge(relevance: NoticeRelevance) {
    val colors = when (relevance) {
        NoticeRelevance.FOR_YOU -> MaterialTheme.colorScheme.primaryContainer to
            MaterialTheme.colorScheme.onPrimaryContainer
        NoticeRelevance.NOT_YOURS -> Color(0xffffdfc4) to Color(0xff973600)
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
    onReview: () -> Unit,
    onRegenerate: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var editing by remember(notice.id) { mutableStateOf(false) }
    BackHandler(enabled = editing) { editing = false }
    if (!editing) {
        var expanded by remember(notice.id) { mutableStateOf(false) }
        Column(modifier.enterPage().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    RelevanceBadge(notice.relevance)
                    Text(notice.title, style = MaterialTheme.typography.headlineSmall)
                    val summary = remember(notice.body, notice.originalText != null) {
                        if (notice.originalText == null) notice.body else notice.body
                            .replace(" What to do: ", "\n\nWhat to do: ")
                            .replace(" How to do it: ", "\n\nHow to do it: ")
                    }
                    Text(summary, style = MaterialTheme.typography.bodyLarge)
                    Text("Audience · " + notice.intendedAudience.ifBlank { "Not stated" })
                    Text("Due · " + (NoticeDateHelper.formatIsoToLocal(notice.deadlineIso) ?: "No deadline"),
                        color = MaterialTheme.colorScheme.primary)
                    if (notice.adminReminderOffsets.isNotEmpty()) {
                        Text(
                            text = "Admin reminders · " +
                                app.noticesync.data.formatReminderOffsets(notice.adminReminderOffsets) +
                                " before due",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text("Source · " + (notice.sourceName ?: notice.source.label), style = MaterialTheme.typography.bodySmall)
                    Text("Created · " + NoticeDateHelper.formatLocal(java.util.Date(notice.createdAt)),
                        style = MaterialTheme.typography.bodySmall)
                    if (notice.reviewFlags.isNotEmpty()) {
                        Text("Review notes", style = MaterialTheme.typography.labelMedium)
                        notice.reviewFlags.forEach { flag ->
                            Text(
                                text = "• $flag",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!notice.originalText.isNullOrBlank()) {
                        GlassTextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "Hide original text" else "View original text")
                        }
                        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
                            Text(notice.originalText.orEmpty())
                        }
                    }
                }
            }
            GlassButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth()) { Text("Edit notice") }
            GlassOutline(onClick = onReview, modifier = Modifier.fillMaxWidth()) {
                Text(if (notice.reviewDecision == ReviewDecision.NONE) "Review notice" else "Change review decision")
            }
        }
        return
    }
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
            .imePadding()
            .verticalScroll(rememberScrollState())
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
            text = "Saved on this phone",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = title,
            onValueChange = { title = it; error = null },
            label = { Text(text = "Title") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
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
                GlassTextButton(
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
        OutlinedTextField(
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

        Column(Modifier.fillMaxWidth()) {
            GlassTextButton(onClick = { editing = false }) { Text("Cancel") }
            if (onRegenerate != null && !notice.originalText.isNullOrBlank()) {
                GlassTextButton(onClick = onRegenerate) { Text("Regenerate summary") }
            }
            GlassButton(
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
fun PasteTextDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
    title: String = "Paste notice text",
    confirmLabel: String = "Import",
) {
    var text by remember { mutableStateOf("") }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        DialogCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Title, audience, and deadline are extracted on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(text = "Notice text") },
                    minLines = 4,
                    supportingText = { if (text.isBlank()) Text("Paste a message to import it") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GlassTextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    GlassButton(
                        onClick = { onImport(text) },
                        enabled = text.isNotBlank(),
                    ) {
                        Text(text = confirmLabel)
                    }
                }
            }
        }
    }
}

@Composable
fun EditNoticeDialog(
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
        DialogCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(text = title, style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = noticeTitle,
                    onValueChange = { noticeTitle = it; error = null },
                    label = { Text(text = "Title") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it; error = null },
                    label = { Text(text = "Body") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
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
                    GlassTextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    GlassButton(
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
    onConfirm: (PersonalNotice, ReviewDecision) -> Unit,
) {
    var noticeTitle by remember(notice.id) { mutableStateOf(notice.title) }
    var audience by remember(notice.id) { mutableStateOf(notice.intendedAudience) }
    var deadlineIso by remember(notice.id) { mutableStateOf(notice.deadlineIso) }
    var decision by remember(notice.id) { mutableStateOf(notice.reviewDecision) }
    var summary by remember(notice.id) { mutableStateOf(notice.body) }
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
        DialogCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Review notice",
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (notice.reviewFlags.isNotEmpty()) {
                    Text(
                        text = "Import review notes:",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    notice.reviewFlags.forEach { flag ->
                        Text(
                            text = "• $flag",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text("You can change this decision from the notice later.", style = MaterialTheme.typography.bodySmall)
                if (issues.isEmpty() && notice.reviewFlags.isEmpty()) {
                    Text("Check whether the audience matches your class.")
                }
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

                OutlinedTextField(
                    value = noticeTitle,
                    onValueChange = { noticeTitle = it; error = null },
                    label = { Text("Title") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(value = summary, onValueChange = { summary = it },
                    label = { Text("Summary") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                OutlinedTextField(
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
                    GlassTextButton(onClick = onDismiss) {
                        Text(text = "Cancel")
                    }
                    GlassButton(
                        onClick = {
                            if (decision == ReviewDecision.NONE) {
                                error = "Select For me or Not for me before confirming."
                            } else {
                                onConfirm(
                                    notice.copy(
                                        title = noticeTitle.trim(),
                                        intendedAudience = audience.trim(),
                                        deadlineIso = deadlineIso,
                                        body = summary.trim(),
                                        reviewFlags = emptyList(),
                                    ),
                                    decision,
                                )
                            }
                        },
                        enabled = decision != ReviewDecision.NONE && summary.isNotBlank() && noticeTitle.isNotBlank(),
                    ) {
                        Text(text = "Confirm review")
                    }
                }
            }
        }
    }
}
