package app.noticesync.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.noticesync.GroupsViewModel
import app.noticesync.GroupHistoryUiState
import app.noticesync.InviteQrUiState
import app.noticesync.JoinInviteUiState
import app.noticesync.NoticeDateHelper
import app.noticesync.data.GroupDetail
import app.noticesync.data.GroupHistoryDetail
import app.noticesync.data.GroupHistoryEntry
import app.noticesync.data.GroupLabel
import app.noticesync.data.GroupMember
import app.noticesync.data.GroupSummary
import app.noticesync.data.QrImageStore
import app.noticesync.data.formatReminderOffsets

private enum class ManageMode { ADD_MEMBER, MEMBERS, LABELS }

private data class ManageDialogState(
    val groupId: String,
    val groupName: String,
    val mode: ManageMode,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(
    viewModel: GroupsViewModel,
    onBack: () -> Unit,
    openGroupId: String? = null,
    onOpenGroupHandled: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val groups by viewModel.groups.collectAsState()
    val loading by viewModel.groupsLoading.collectAsState()
    val loadError by viewModel.groupsError.collectAsState()
    val message by viewModel.message.collectAsState()
    val manageGroup by viewModel.manageGroup.collectAsState()
    val manageLoading by viewModel.manageLoading.collectAsState()
    val manageBusy by viewModel.manageBusy.collectAsState()
    val manageError by viewModel.manageError.collectAsState()
    val sendState by viewModel.sendState.collectAsState()
    val historyState by viewModel.historyState.collectAsState()
    val inviteQrState by viewModel.inviteQr.collectAsState()
    val joinInviteState by viewModel.joinInvite.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinOptions by remember { mutableStateOf(false) }
    var manageDialog by remember { mutableStateOf<ManageDialogState?>(null) }
    val context = LocalContext.current

    val sendPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importSendUri(uri)
    }
    val inviteImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.decodeInviteImage(uri)
    }
    val launchScanner: () -> Unit = {
        val activity = context.findActivity()
        if (activity == null) {
            viewModel.showMessage("Could not open the camera scanner. Use Choose image instead.")
        } else {
            launchInviteScanner(
                activity = activity,
                onPayload = { raw -> viewModel.handleInviteScanPayload(raw) },
                onFailure = { message ->
                    viewModel.showMessage(
                        "Could not start the QR scanner: $message Use Choose image instead.",
                    )
                },
                onCancel = {},
            )
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshGroups()
    }
    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(text)
        viewModel.clearMessage()
    }
    BackHandler(onBack = onBack)

    val closeManage = {
        manageDialog = null
        viewModel.clearManageState()
    }
    val openManage: (GroupSummary, ManageMode) -> Unit = { group, mode ->
        viewModel.loadManageGroup(group.id)
        manageDialog = ManageDialogState(group.id, group.name, mode)
    }

    LaunchedEffect(openGroupId) {
        val target = openGroupId ?: return@LaunchedEffect
        manageDialog = null
        val group = viewModel.openLinkedGroup(target)
        if (group == null) {
            snackbarHostState.showSnackbar("Could not open this group. Check your connection or access.")
            onOpenGroupHandled()
        } else {
            manageDialog = ManageDialogState(group.id, group.name, ManageMode.MEMBERS)
        }
    }

    Scaffold(
        contentColor = MaterialTheme.colorScheme.onSurface,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                title = { Text(text = "Groups") },
                navigationIcon = {
                    GlassIcon(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "Back")
                    }
                },
                actions = {
                    GlassIcon(onClick = { viewModel.refreshGroups() }, enabled = !loading) {
                        Icon(Icons.Default.Refresh, "Refresh groups")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Your groups", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Admins can send targeted notices to members of a group.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlassButton(onClick = { showCreateDialog = true }) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New group")
                    }
                }
            }

            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Join a group",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Scan or choose a QR code shared by a group admin.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        GlassOutline(onClick = { showJoinOptions = true }) {
                            Text("Join via QR")
                        }
                    }
                }
            }

            if (loading && groups != null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }

            if (loadError != null) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Could not load groups: $loadError",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            GlassOutline(onClick = { viewModel.refreshGroups() }) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }

            val list = groups
            when {
                list == null && loading -> {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
                list != null && list.isEmpty() && loadError == null -> {
                    item {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "No groups yet",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Create a group to become its first admin. Add students by exact @username or Notice ID (NID) from Profile.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                list != null -> {
                    items(list, key = { it.id }) { group ->
                        GroupCard(
                            group = group,
                            onSend = { viewModel.openSend(group.id, group.name) },
                            onHistory = { viewModel.openHistory(group.id, group.name) },
                            onInviteQr = { viewModel.openInviteQr(group.id, group.name) },
                            onManage = { mode -> openManage(group, mode) },
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateGroupDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                viewModel.createGroup(name)
                showCreateDialog = false
            },
        )
    }

    manageDialog?.let { md ->
        when (md.mode) {
            ManageMode.ADD_MEMBER -> AddMemberDialog(
                groupName = md.groupName,
                labels = manageGroup?.labels.orEmpty(),
                members = manageGroup?.members.orEmpty(),
                loading = manageLoading,
                busy = manageBusy,
                error = manageError,
                onAdd = { identifier, label ->
                    viewModel.addMember(md.groupId, identifier, label)
                },
                onDismiss = closeManage,
            )
            ManageMode.MEMBERS -> {
                if (openGroupId == md.groupId && manageGroup?.id == md.groupId) {
                    LaunchedEffect(openGroupId) { onOpenGroupHandled() }
                }
                MembersDialog(
                    groupName = md.groupName,
                    detail = manageGroup,
                    loading = manageLoading,
                    busy = manageBusy,
                    error = manageError,
                    onSetLabel = { userId, label ->
                        viewModel.setMemberLabel(md.groupId, userId, label)
                    },
                    onPromote = { userId ->
                        viewModel.promoteMember(md.groupId, userId)
                    },
                    onDismiss = closeManage,
                )
            }
            ManageMode.LABELS -> LabelsDialog(
                groupName = md.groupName,
                detail = manageGroup,
                loading = manageLoading,
                busy = manageBusy,
                error = manageError,
                onSave = { label, aliases, previous ->
                    viewModel.saveLabel(md.groupId, label, aliases, previous)
                },
                onDelete = { label ->
                    viewModel.deleteLabel(md.groupId, label)
                },
                onDismiss = closeManage,
            )
        }
    }

    sendState?.let { state ->
        SendNoticeDialog(
            viewModel = viewModel,
            state = state,
            onImportPdf = {
                sendPicker.launch(
                    arrayOf("application/pdf", "image/*", "text/plain", "text/*"),
                )
            },
            onDismiss = { viewModel.dismissSend() },
        )
    }

    historyState?.let { state ->
        HistoryDialog(
            state = state,
            onRetry = { viewModel.retryHistory() },
            onOpenDetail = { noticeId -> viewModel.openHistoryDetail(noticeId) },
            onDismiss = { viewModel.dismissHistory() },
        )
        if (state.detailId != null) {
            HistoryDetailDialog(
                title = state.items.firstOrNull { it.id == state.detailId }?.title,
                loading = state.detailLoading,
                error = state.detailError,
                detail = state.detail,
                onRetry = { viewModel.retryHistoryDetail() },
                onDismiss = { viewModel.closeHistoryDetail() },
            )
        }
    }

    if (showJoinOptions) {
        JoinOptionsDialog(
            onScan = {
                showJoinOptions = false
                launchScanner()
            },
            onChooseImage = {
                showJoinOptions = false
                inviteImagePicker.launch(arrayOf("image/*"))
            },
            onDismiss = { showJoinOptions = false },
        )
    }

    inviteQrState?.let { state ->
        InviteQrDialog(
            state = state,
            onRetry = { viewModel.retryInviteQr() },
            onRegenerate = { viewModel.regenerateInviteQr() },
            onDownload = { viewModel.downloadInviteQr() },
            onShare = { viewModel.shareInviteQr() },
            onDismiss = { viewModel.dismissInviteQr() },
        )
    }

    joinInviteState?.let { state ->
        JoinInviteDialog(
            state = state,
            onJoin = { viewModel.confirmJoinInvite() },
            onRetry = { viewModel.retryJoinInvite() },
            onDismiss = { viewModel.dismissJoinInvite() },
        )
    }
}

@Composable
private fun GroupCard(
    group: GroupSummary,
    onSend: () -> Unit,
    onHistory: () -> Unit,
    onInviteQr: () -> Unit,
    onManage: (ManageMode) -> Unit,
) {
    val isAdmin = group.role.equals("admin", ignoreCase = true)
    var menuOpen by remember { mutableStateOf(false) }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RoleChip(group.role)
                        Text(
                            text = "${group.memberCount} member" +
                                (if (group.memberCount == 1) "" else "s"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (isAdmin) {
                    Box {
                        GlassIcon(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, "Manage ${group.name}")
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Add member") },
                                onClick = {
                                    menuOpen = false
                                    onManage(ManageMode.ADD_MEMBER)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Members") },
                                onClick = {
                                    menuOpen = false
                                    onManage(ManageMode.MEMBERS)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Audience labels") },
                                onClick = {
                                    menuOpen = false
                                    onManage(ManageMode.LABELS)
                                },
                            )
                        }
                    }
                }
            }
            Text(
                text = "Your audience · " + (group.audienceLabel ?: "Not assigned"),
                style = MaterialTheme.typography.bodySmall,
                color = if (group.audienceLabel != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (group.labels.isNotEmpty()) {
                Text(
                    text = "Labels · " + group.labels.joinToString(", ") { it.label },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isAdmin) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassOutline(onClick = onInviteQr) {
                        Text("Invite QR")
                    }
                    GlassOutline(onClick = onHistory) {
                        Text("History")
                    }
                    GlassButton(onClick = onSend) {
                        Icon(Icons.Default.Send, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Send")
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleChip(role: String) {
    val isAdmin = role.equals("admin", ignoreCase = true)
    Surface(
        color = if (isAdmin) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (isAdmin) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = if (isAdmin) "Admin" else "Member",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun JoinOptionsDialog(
    onScan: () -> Unit,
    onChooseImage: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Join via QR",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    GlassTextButton(onClick = onDismiss) { Text("Close") }
                }
                Text(
                    text = "Scan a group admin's invite QR code, or choose a saved screenshot or PNG of it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
                    Text("Scan QR code")
                }
                GlassOutline(onClick = onChooseImage, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose image")
                }
            }
        }
    }
}

@Composable
private fun InviteQrDialog(
    state: InviteQrUiState,
    onRetry: () -> Unit,
    onRegenerate: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmRegenerate by remember(state.groupId) { mutableStateOf(false) }
    val qrBitmap = remember(state.qr) { state.qr?.let { QrImageStore.toBitmap(it).asImageBitmap() } }
    val locked = state.busy || state.exporting
    Dialog(
        onDismissRequest = { if (!locked) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !locked,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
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
                        Text(
                            text = if (confirmRegenerate) "Regenerate QR?" else "Invite QR",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = state.groupName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    GlassTextButton(onClick = onDismiss, enabled = !locked) {
                        Text("Close")
                    }
                }

                if (confirmRegenerate) {
                    Text(
                        text = "The current QR will stop working immediately. Existing members stay in the group. Anyone with the new QR can join as a regular member.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassTextButton(
                            onClick = { confirmRegenerate = false },
                            enabled = !locked,
                        ) { Text("Cancel") }
                        GlassButton(
                            onClick = {
                                confirmRegenerate = false
                                onRegenerate()
                            },
                            enabled = !locked,
                        ) { Text("Regenerate") }
                    }
                } else if (state.loading && state.qr == null) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                    Text(
                        text = "Generating invite QR…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                } else if (state.qr == null) {
                    Text(
                        text = "Could not load the invite QR.",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    state.error?.let { error ->
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassTextButton(onClick = onDismiss, enabled = !locked) { Text("Close") }
                        GlassButton(onClick = onRetry, enabled = !locked) { Text("Retry") }
                    }
                } else {
                    if (qrBitmap != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.White, RoundedCornerShape(18.dp))
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "Invite QR for ${state.groupName}",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f),
                            )
                        }
                    }
                    Text(
                        text = "Anyone with this QR can join ${state.groupName} as a regular member. They'll be asked to confirm first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.error?.let { error ->
                        Text(
                            text = "Could not regenerate: $error The current QR is still active.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (state.busy || state.exporting) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassOutline(
                            onClick = onDownload,
                            enabled = !locked,
                            modifier = Modifier.weight(1f),
                        ) { Text("Download") }
                        GlassButton(
                            onClick = onShare,
                            enabled = !locked,
                            modifier = Modifier.weight(1f),
                        ) { Text("Share") }
                    }
                    GlassOutline(
                        onClick = { confirmRegenerate = true },
                        enabled = !locked,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Regenerate QR") }
                    state.status?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.statusIsError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                    Text(
                        text = "Keep the full QR in view when taking a screenshot. Download saves a scannable PNG; Share opens the Android share sheet with that PNG.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun JoinInviteDialog(
    state: JoinInviteUiState,
    onJoin: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dismissAllowed = !state.joining
    Dialog(
        onDismissRequest = { if (dismissAllowed) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = dismissAllowed,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    state.loading -> {
                        Text("Join via QR", style = MaterialTheme.typography.headlineSmall)
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                        Text(
                            text = "Checking invite…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            GlassTextButton(onClick = onDismiss) { Text("Cancel") }
                        }
                    }
                    state.joined -> {
                        Text(
                            text = if (state.alreadyMember) "Already joined" else "Joined group",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        val name = state.groupName ?: "this group"
                        Text(
                            text = if (state.alreadyMember) {
                                "You're already a member of $name."
                            } else {
                                "You're now a member of $name as a regular member."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "The Groups list has been refreshed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            GlassButton(onClick = onDismiss) { Text("Done") }
                        }
                    }
                    state.error != null -> {
                        Text(
                            text = state.errorTitle ?: "Could not join group",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        if (state.groupName != null && !state.expired) {
                            Text(
                                text = state.groupName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = state.error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassTextButton(onClick = onDismiss) { Text("Close") }
                            if (state.retry != null) {
                                GlassButton(onClick = onRetry) { Text("Retry") }
                            }
                        }
                    }
                    state.groupName != null -> {
                        Text(
                            text = "Join ${state.groupName}?",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = if (state.alreadyMember) {
                                "You're already a member of ${state.groupName}. Joining again won't change your membership, role, or audience label."
                            } else {
                                "You'll join as a regular member. Only a group admin can send notices or assign roles and audience labels."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (state.joining) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassTextButton(
                                onClick = onDismiss,
                                enabled = !state.joining,
                            ) { Text("Cancel") }
                            GlassButton(
                                onClick = onJoin,
                                enabled = !state.joining,
                            ) { Text("Join") }
                        }
                    }
                    else -> {
                        Text("Join via QR", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "Could not open this invite.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            GlassTextButton(onClick = onDismiss) { Text("Close") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateGroupDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("New group", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "You become the group's first admin. Add members by exact @username or permanent Notice ID (NID).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Group name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GlassTextButton(onClick = onDismiss) { Text("Cancel") }
                    GlassButton(
                        onClick = { onCreate(name) },
                        enabled = name.isNotBlank(),
                    ) { Text("Create group") }
                }
            }
        }
    }
}

@Composable
private fun ManageDialogShell(
    title: String,
    loading: Boolean,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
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
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    GlassTextButton(onClick = onDismiss, enabled = !busy) {
                        Text("Close")
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (loading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    content()
                }
            }
        }
    }
}

@Composable
private fun AddMemberDialog(
    groupName: String,
    labels: List<GroupLabel>,
    members: List<GroupMember>,
    loading: Boolean,
    busy: Boolean,
    error: String?,
    onAdd: (String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var identifier by remember { mutableStateOf("") }
    var selectedLabel by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var beforeCount by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(members.size) {
        val before = beforeCount
        if (before != null && members.size > before) {
            beforeCount = null
            onDismiss()
        }
    }

    ManageDialogShell(
        title = "Add member · $groupName",
        loading = loading,
        busy = busy,
        error = localError ?: error,
        onDismiss = onDismiss,
    ) {
        Text(
            text = "Add a student by their exact @username or their permanent Notice ID (NID).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = identifier,
            onValueChange = { identifier = it; localError = null },
            label = { Text("Username or NID") },
            supportingText = { Text("Examples: @earth or NS-XXXXXXXX") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Audience label (optional)", style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { selectedLabel = null },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selectedLabel == null,
                onClick = { selectedLabel = null },
            )
            Text("No label")
        }
        labels.forEach { label ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedLabel = label.label },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selectedLabel.equals(label.label, ignoreCase = true),
                    onClick = { selectedLabel = label.label },
                )
                Text(label.label)
            }
        }
        if (labels.isEmpty()) {
            Text(
                text = "No audience labels configured yet. You can set the label later from Members after adding labels.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GlassTextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
            GlassButton(
                onClick = {
                    if (identifier.isBlank()) {
                        localError = "Enter an exact @username or NID."
                    } else {
                        beforeCount = members.size
                        onAdd(identifier.trim(), selectedLabel)
                    }
                },
                enabled = !busy && identifier.isNotBlank(),
            ) { Text("Add member") }
        }
    }
}

@Composable
private fun MembersDialog(
    groupName: String,
    detail: GroupDetail?,
    loading: Boolean,
    busy: Boolean,
    error: String?,
    onSetLabel: (String, String?) -> Unit,
    onPromote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ManageDialogShell(
        title = "Members · $groupName",
        loading = loading,
        busy = busy,
        error = error,
        onDismiss = onDismiss,
    ) {
        if (detail == null) {
            Text(
                text = "Group details are unavailable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            Text(
                text = "${detail.members.size} member${if (detail.members.size == 1) "" else "s"}. Admins can assign audience labels and promote members to admin.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!detail.isAdmin) {
                Text(
                    text = "Only group admins can change roles or audience labels.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            detail.members.forEach { member ->
                MemberRow(
                    member = member,
                    labels = detail.labels,
                    isAdminViewer = detail.isAdmin,
                    busy = busy,
                    onSetLabel = { label -> onSetLabel(member.userId, label) },
                    onPromote = { onPromote(member.userId) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun MemberRow(
    member: GroupMember,
    labels: List<GroupLabel>,
    isAdminViewer: Boolean,
    busy: Boolean,
    onSetLabel: (String?) -> Unit,
    onPromote: () -> Unit,
) {
    var labelMenu by remember(member.userId) { mutableStateOf(false) }
    val isAdminMember = member.role.equals("admin", ignoreCase = true)
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = member.fullName?.takeIf { it.isNotBlank() }
                        ?: member.username?.let { "@$it" }
                        ?: member.userId,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row {
                    Text(
                        text = member.username?.let { "@$it" } ?: "No username",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    member.nid?.let { nid ->
                        Text(
                            text = " · $nid",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            RoleChip(member.role)
        }
        Text(
            text = "Audience · " + (member.audienceLabel ?: "Not assigned"),
            style = MaterialTheme.typography.bodySmall,
            color = if (member.audienceLabel != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (isAdminViewer) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    GlassTextButton(
                        onClick = { labelMenu = true },
                        enabled = !busy && labels.isNotEmpty(),
                    ) {
                        Text(if (member.audienceLabel == null) "Set label" else "Change label")
                    }
                    DropdownMenu(
                        expanded = labelMenu,
                        onDismissRequest = { labelMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("No label") },
                            onClick = {
                                labelMenu = false
                                onSetLabel(null)
                            },
                        )
                        labels.forEach { label ->
                            DropdownMenuItem(
                                text = { Text(label.label) },
                                onClick = {
                                    labelMenu = false
                                    onSetLabel(label.label)
                                },
                            )
                        }
                    }
                }
                if (!isAdminMember) {
                    GlassTextButton(
                        onClick = onPromote,
                        enabled = !busy,
                    ) { Text("Promote to admin") }
                }
            }
            if (labels.isEmpty()) {
                Text(
                    text = "Configure audience labels before assigning one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun parseAliases(raw: String): List<String> =
    raw.split(",")
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }

@Composable
private fun LabelsDialog(
    groupName: String,
    detail: GroupDetail?,
    loading: Boolean,
    busy: Boolean,
    error: String?,
    onSave: (String, List<String>, String?) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newLabel by remember { mutableStateOf("") }
    var newAliases by remember { mutableStateOf("") }
    var editingLabel by remember { mutableStateOf<String?>(null) }
    var editLabel by remember { mutableStateOf("") }
    var editAliases by remember { mutableStateOf("") }

    ManageDialogShell(
        title = "Audience labels · $groupName",
        loading = loading,
        busy = busy,
        error = error,
        onDismiss = onDismiss,
    ) {
        if (detail != null && !detail.isAdmin) {
            Text(
                text = "Only group admins can configure audience labels.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
        Text(
            text = "Labels are the exact audiences admins can target. Aliases are extra phrases (for example B/2 or B2) matched against notice text.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Add audience label", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            value = newLabel,
            onValueChange = { newLabel = it },
            label = { Text("Label") },
            supportingText = { Text("Example: Group B/2") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = newAliases,
            onValueChange = { newAliases = it },
            label = { Text("Aliases (optional)") },
            supportingText = { Text("Comma-separated, e.g. B/2, B2") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        GlassButton(
            onClick = {
                onSave(newLabel, parseAliases(newAliases), null)
                newLabel = ""
                newAliases = ""
            },
            enabled = !busy && newLabel.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Add label") }

        HorizontalDivider()
        Text("Configured labels", style = MaterialTheme.typography.labelLarge)
        val labels = detail?.labels.orEmpty()
        if (labels.isEmpty()) {
            Text(
                text = "No audience labels configured yet. Targeted Send stays disabled until you add one; admins can still explicitly tick Send to all.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        labels.forEach { label ->
            val isEditing = editingLabel.equals(label.label, ignoreCase = true)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isEditing) {
                    OutlinedTextField(
                        value = editLabel,
                        onValueChange = { editLabel = it },
                        label = { Text("Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editAliases,
                        onValueChange = { editAliases = it },
                        label = { Text("Aliases (optional)") },
                        supportingText = { Text("Comma-separated") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GlassTextButton(onClick = { editingLabel = null }, enabled = !busy) {
                            Text("Cancel")
                        }
                        GlassTextButton(
                            onClick = {
                                val previous = label.label
                                onSave(editLabel, parseAliases(editAliases), previous)
                                editingLabel = null
                            },
                            enabled = !busy && editLabel.isNotBlank(),
                        ) { Text("Save label") }
                    }
                } else {
                    Text(
                        text = label.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (label.aliases.isEmpty()) {
                            "No aliases"
                        } else {
                            "Aliases: ${label.aliases.joinToString(", ")}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GlassTextButton(
                            onClick = {
                                editingLabel = label.label
                                editLabel = label.label
                                editAliases = label.aliases.joinToString(", ")
                            },
                            enabled = !busy,
                        ) { Text("Edit") }
                        GlassTextButton(
                            onClick = { onDelete(label.label) },
                            enabled = !busy,
                        ) { Text("Remove") }
                    }
                }
            }
            HorizontalDivider()
        }
        }
    }
}

@Composable
private fun HistoryDialog(
    state: GroupHistoryUiState,
    onRetry: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "History · ${state.groupName}",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Sent by you · newest first",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlassTextButton(onClick = onDismiss) { Text("Close") }
                }
                when {
                    state.loading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    state.error != null -> {
                        Text(
                            text = "Could not load history: ${state.error}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        GlassOutline(onClick = onRetry) { Text("Retry") }
                    }
                    state.items.isEmpty() -> {
                        Text(
                            text = "You haven't sent any notices in this group yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            text = "Recipient counts are what the server recorded at send time. Delivery and read status are not tracked.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.items.forEach { entry ->
                                HistoryRow(
                                    entry = entry,
                                    onClick = { onOpenDetail(entry.id) },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: GroupHistoryEntry,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Sent ${NoticeDateHelper.formatIsoToLocal(entry.createdAt) ?: entry.createdAt}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "Audience: ${entry.audienceDisplay} · ${entry.recipientCount} " +
                "recipient${if (entry.recipientCount == 1) "" else "s"} (recorded at send)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (entry.reminderOffsets.isNotEmpty()) {
            Text(
                text = "Reminders: ${formatReminderOffsets(entry.reminderOffsets)} before due",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryDetailDialog(
    title: String?,
    loading: Boolean,
    error: String?,
    detail: GroupHistoryDetail?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        DialogCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sent notice",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    GlassTextButton(onClick = onDismiss) { Text("Close") }
                }
                when {
                    loading -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    error != null -> {
                        Text(
                            text = "Could not load notice: $error",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        GlassOutline(onClick = onRetry) { Text("Retry") }
                    }
                    detail != null -> {
                        val notice = detail.notice
                        val audience = when {
                            notice.sendToAll -> "Send to all"
                            !notice.audienceLabel.isNullOrBlank() -> notice.audienceLabel
                            notice.intendedAudience.isNotBlank() -> notice.intendedAudience
                            else -> "Targeted"
                        }
                        Text(
                            text = notice.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Sent ${NoticeDateHelper.formatIsoToLocal(notice.createdAt) ?: notice.createdAt}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Audience: $audience",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "${detail.recipientCount} recipient" +
                                "${if (detail.recipientCount == 1) "" else "s"} recorded at send",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        notice.deadline?.let { deadline ->
                            Text(
                                text = "Deadline: ${NoticeDateHelper.formatIsoToLocal(deadline) ?: deadline}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (notice.reminderOffsets.isNotEmpty()) {
                            Text(
                                text = "Admin reminders: ${formatReminderOffsets(notice.reminderOffsets)} before due",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        HorizontalDivider()
                        Text(
                            text = notice.body,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        notice.originalText?.takeIf { it.isNotBlank() }?.let { original ->
                            Text(
                                text = "Original text",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                text = original,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "Delivery and read status are not tracked.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            text = title ?: "Notice details unavailable.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
