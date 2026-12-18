package app.noticesync.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.noticesync.GroupsViewModel
import app.noticesync.data.GroupDetail
import app.noticesync.data.GroupLabel
import app.noticesync.data.GroupMember
import app.noticesync.data.GroupSummary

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

    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by remember { mutableStateOf(false) }
    var manageDialog by remember { mutableStateOf<ManageDialogState?>(null) }

    val sendPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importSendUri(uri)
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
            ManageMode.MEMBERS -> MembersDialog(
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
}

@Composable
private fun GroupCard(
    group: GroupSummary,
    onSend: () -> Unit,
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
                    horizontalArrangement = Arrangement.End,
                ) {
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
