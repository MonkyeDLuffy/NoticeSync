package app.noticesync.ui

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.material3.ExperimentalMaterial3Api
import app.noticesync.AppUpdateViewModel
import app.noticesync.AuthState
import app.noticesync.AuthViewModel
import app.noticesync.PendingImport
import app.noticesync.PersonalInboxViewModel
import app.noticesync.ReminderViewModel
import app.noticesync.GroupsViewModel
import app.noticesync.ProfileUiState
import app.noticesync.ProfileViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticeSyncApp(
    authViewModel: AuthViewModel,
    profileViewModel: ProfileViewModel,
    inboxViewModel: PersonalInboxViewModel,
    reminderViewModel: ReminderViewModel,
    groupsViewModel: GroupsViewModel,
    updateViewModel: AppUpdateViewModel,
    pendingImport: PendingImport?,
    pendingNoticeId: String?,
    pendingGroupId: String? = null,
    pendingInviteCode: String? = null,
    onPendingImportConsumed: () -> Unit,
    onPendingNoticeConsumed: () -> Unit,
    onPendingGroupConsumed: () -> Unit = {},
    onPendingInviteConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val authState = authViewModel.state.observeAsState(AuthState.Checking).value
    val showProfileState = remember { mutableStateOf(false) }
    val showInboxWithoutProfile = remember { mutableStateOf(false) }
    val showInbox = remember { mutableStateOf(false) }
    val showSettings = remember { mutableStateOf(false) }
    val showSettingsMenu = remember { mutableStateOf(false) }
    val showGroups = remember { mutableStateOf(false) }
    val openNoticeId = remember { mutableStateOf<String?>(null) }

    val unreadCount by reminderViewModel.unreadCount.collectAsState()
    val updateState by updateViewModel.state.collectAsState()
    val context = LocalContext.current

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            inboxViewModel.importContentUri(uri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* Granted/denied; Settings reflects status and inbox still works. */ }

    // Open a specific notice when tapped from a reminder notification (cold or warm launch).
    LaunchedEffect(pendingNoticeId, authState) {
        val noticeId = pendingNoticeId ?: return@LaunchedEffect
        if (authState !is AuthState.Authenticated) return@LaunchedEffect
        // Leave other screens so the target notice's detail opens on My notices.
        showProfileState.value = false
        showInbox.value = false
        showSettings.value = false
        showSettingsMenu.value = false
        showGroups.value = false
        showInboxWithoutProfile.value = true
        openNoticeId.value = null
        // Tapping a phone alert marks exactly that notice's inbox entry read.
        reminderViewModel.markNoticeReadFromNotification(noticeId)

    }

    // Open the relevant group when tapped from an "Added to a group" alert
    // (cold or warm launch). GroupsScreen consumes the id after opening.
    LaunchedEffect(pendingGroupId, authState) {
        pendingGroupId ?: return@LaunchedEffect
        if (authState !is AuthState.Authenticated) return@LaunchedEffect
        if (!pendingNoticeId.isNullOrBlank()) return@LaunchedEffect
        showProfileState.value = false
        showInbox.value = false
        showSettings.value = false
        showSettingsMenu.value = false
        openNoticeId.value = null
        showGroups.value = true
    }

    LaunchedEffect(authState) {
        if (authState is AuthState.Authenticated) {
            inboxViewModel.refreshUser()
            reminderViewModel.refreshUser()
            groupsViewModel.refreshGroups()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (authState is AuthState.Unauthenticated) {
            profileViewModel.reset()
            inboxViewModel.refreshUser()
            showInboxWithoutProfile.value = false
            showProfileState.value = false
            showInbox.value = false
            showSettings.value = false
            showSettingsMenu.value = false
            showGroups.value = false
            openNoticeId.value = null
            reminderViewModel.refreshUser()
            groupsViewModel.clear()
        }
    }

    // A PDF/text shared into NoticeSync waits until the session is restored,
    // then becomes a local inbox import. It does not need rep permissions.
    LaunchedEffect(pendingImport, authState) {
        val pending = pendingImport ?: return@LaunchedEffect
        if (authState !is AuthState.Authenticated) return@LaunchedEffect
        inboxViewModel.refreshUser()
        if (!pending.text.isNullOrBlank()) {
            inboxViewModel.importText(pending.text, pending.name)
        } else if (pending.uri != null) {
            inboxViewModel.importContentUri(pending.uri, pending.name)
        }
        onPendingImportConsumed()
    }

    NoticeTheme {
        Scaffold(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface, containerColor = androidx.compose.ui.graphics.Color.Transparent, modifier = modifier.fillMaxSize()) { innerPadding ->
            val contentModifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding().fillMaxSize()
            when (authState) {
                AuthState.Checking -> LoadingIndicator(contentModifier)
                AuthState.Unauthenticated -> AuthScreen(authViewModel, contentModifier.enterPage())
                AuthState.Authenticated -> {
                    val profileUi = profileViewModel.ui.observeAsState(ProfileUiState.Loading).value
                    val profile = if (profileUi is ProfileUiState.Loaded) profileUi.profile else null
                    val profileError = (profileUi as? ProfileUiState.Error)?.message
                    val onboarding = profileUi is ProfileUiState.Onboarding

                    LaunchedEffect(
                        profile?.id,
                        profile?.courseBranch,
                        profile?.batchYear,
                        profile?.section,
                        profile?.groupType,
                        profile?.groupValue,
                    ) {
                        inboxViewModel.refreshUser()
                        inboxViewModel.useProfile(profile)
                        groupsViewModel.useProfile(profile)
                        reminderViewModel.refreshUser()
                    }

                    // Pull recipient-only group notices when the signed-in
                    // account/profile becomes available (foreground refresh).
                    LaunchedEffect(authState, profile?.id) {
                        if (authState is AuthState.Authenticated && profile != null) {
                            inboxViewModel.syncGroupNotices()
                        }
                    }

                    LaunchedEffect(profileViewModel) {
                        profileViewModel.loadProfile()
                    }

                    // An invite link opened while signed out (or before
                    // onboarding finished) waits here and opens the Groups
                    // confirmation once auth + a complete profile are ready.
                    LaunchedEffect(pendingInviteCode, authState, profileUi) {
                        val code = pendingInviteCode ?: return@LaunchedEffect
                        if (authState !is AuthState.Authenticated) return@LaunchedEffect
                        if (profileUi !is ProfileUiState.Loaded) return@LaunchedEffect
                        showInboxWithoutProfile.value = false
                        showProfileState.value = false
                        showInbox.value = false
                        showSettings.value = false
                        showSettingsMenu.value = false
                        openNoticeId.value = null
                        showGroups.value = true
                        groupsViewModel.previewInvite(code)
                        onPendingInviteConsumed()
                    }

                    when {
                        profileUi is ProfileUiState.Loading -> LoadingIndicator(contentModifier)
                        showProfileState.value && profile != null -> {
                            ProfileScreen(
                                profile = profile,
                                viewModel = profileViewModel,
                                authViewModel = authViewModel,
                                onBack = { showProfileState.value = false },
                                modifier = contentModifier.enterPage(),
                            )
                        }
                        showSettings.value -> {
                            ReminderSettingsScreen(
                                viewModel = reminderViewModel,
                                onBack = { showSettings.value = false },
                                modifier = contentModifier.enterPage(),
                            )
                        }
                        showSettingsMenu.value -> {
                            SettingsScreen(
                                onReminderSettings = { showSettings.value = true },
                                updateState = updateState,
                                onCheckForUpdates = { updateViewModel.checkForUpdates() },
                                onBack = { showSettingsMenu.value = false },
                                modifier = contentModifier.enterPage(),
                            )
                        }
                        showGroups.value -> {
                            GroupsScreen(
                                viewModel = groupsViewModel,
                                onBack = { showGroups.value = false },
                                openGroupId = pendingGroupId,
                                onOpenGroupHandled = onPendingGroupConsumed,
                                modifier = contentModifier.enterPage(),
                            )
                        }
                        showInbox.value -> {
                            NotificationInboxScreen(
                                viewModel = reminderViewModel,
                                profile = profile,
                                pendingNoticeId = openNoticeId.value,
                                onNoticeOpened = { noticeId ->
                                    openNoticeId.value = noticeId
                                    showInbox.value = false
                                },
                                onBack = { showInbox.value = false },
                                onSettings = { showSettings.value = true },
                                modifier = contentModifier.enterPage(),
                            )
                        }
                        onboarding && !showInboxWithoutProfile.value -> {
                            OnboardingScreen(
                                viewModel = profileViewModel,
                                onComplete = { showInboxWithoutProfile.value = true },
                                modifier = contentModifier.enterPage(),
                            )
                        }
                        else -> {
                            PersonalInboxScreen(
                                viewModel = inboxViewModel,
                                onRefresh = inboxViewModel::syncGroupNotices,
                                profile = profile,
                                profileError = profileError,
                                unreadCount = unreadCount,
                                openNoticeId = pendingNoticeId ?: openNoticeId.value,
                                onOpenNoticeHandled = {
                                    openNoticeId.value = null
                                    if (pendingNoticeId != null) onPendingNoticeConsumed()
                                },
                                onChooseFile = {
                                    fileLauncher.launch(
                                        arrayOf(
                                            "application/pdf",
                                            "image/*",
                                            "text/plain",
                                            "text/*",
                                        ),
                                    )
                                },
                                onProfile = {
                                    showInboxWithoutProfile.value = false
                                    if (profileError != null) profileViewModel.loadProfile()
                                    else showProfileState.value = profile != null
                                },
                                onGroups = {
                                    showInboxWithoutProfile.value = false
                                    showProfileState.value = false
                                    showSettings.value = false
                                    showSettingsMenu.value = false
                                    showGroups.value = true
                                },
                                onInbox = { showInbox.value = true },
                                onSettings = { showSettingsMenu.value = true },
                                onRetryProfile = { profileViewModel.loadProfile() },
                                onSignOut = { authViewModel.logout() },
                                modifier = contentModifier.enterPage(),
                            )
                        }
                    }
                }
            }
        }
        val availableRelease = updateState.availableRelease
        if (updateState.showUpdateDialog && availableRelease != null) {
            UpdateDialog(
                release = availableRelease,
                onDownload = { openOfficialRelease(context, availableRelease) },
                onLater = { updateViewModel.dismissUpdateDialog() },
            )
        }
    }
}

@Composable
private fun LoadingIndicator(modifier: Modifier) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

/** True when notification posting is available (API 26+ channels). */
fun areNotificationsAvailable(context: Context): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
}

/** True when exact alarms can be scheduled (or not required pre-S). */
fun canScheduleExactAlarms(context: Context): Boolean {
    val alarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        alarmManager.canScheduleExactAlarms()
    } else {
        true
    }
}
