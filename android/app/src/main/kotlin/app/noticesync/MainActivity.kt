package app.noticesync

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import app.noticesync.ReminderViewModel
import app.noticesync.data.AppUpdateRepository
import app.noticesync.data.AuthRepository
import app.noticesync.data.GroupsRepository
import app.noticesync.data.InviteLink
import app.noticesync.data.NoticeSyncDatabase
import app.noticesync.data.OcrRepository
import app.noticesync.data.PendingInviteStore
import app.noticesync.data.PdfRepository
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.ProfileRepository
import app.noticesync.data.ReminderRepository
import app.noticesync.data.SessionStore
import app.noticesync.data.TextContentRepository
import app.noticesync.ui.NoticeSyncApp

class MainActivity : ComponentActivity() {

    private val pendingImport = mutableStateOf<PendingImport?>(null)
    /** Notice id tapped from a reminder/group-notice notification (cold or warm launch). */
    private val pendingNoticeId = mutableStateOf<String?>(null)
    /** Group id tapped from an "Added to a group" notification (cold or warm launch). */
    private val pendingGroupId = mutableStateOf<String?>(null)
    /** Invite code opened from a link or QR, kept until login/onboarding finishes. */
    private val pendingInviteCode = mutableStateOf<String?>(null)
    private val pendingInviteStore by lazy { PendingInviteStore(this) }
    /** Last authenticated account, kept so sign-out can cancel its alarms. */
    private var activeUserId: String? = null
    private lateinit var appUpdateViewModel: AppUpdateViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val lightBars = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.WHITE)
        enableEdgeToEdge(lightBars, lightBars)

        // Restore a pending invite from storage first (survives sign-in and
        // process death), then apply any link delivered by this launch.
        pendingInviteCode.value = pendingInviteStore.pendingCode
        if (savedInstanceState == null) {
            handleDestination(intent)
            handleInviteIntent(intent)
        } else {
            pendingNoticeId.value = savedInstanceState.getString("pendingNotice")
            pendingGroupId.value = savedInstanceState.getString("pendingGroup")
        }

        // Handle a cold-start share/open-with intent once.
        if (savedInstanceState == null) {
            handleImportIntent(intent)
        }

        val sessionStore = SessionStore(this)
        val authRepository = AuthRepository(this)
        val profileRepository = ProfileRepository(this)
        val pdfRepository = PdfRepository(this)
        val ocrRepository = OcrRepository(this)
        val textRepository = TextContentRepository(this)
        val database = NoticeSyncDatabase.get(this)
        val personalNoticeRepository = PersonalNoticeRepository(database.personalNoticeDao())
        val reminderRepository = ReminderRepository(
            this,
            database.reminderDao(),
            personalNoticeRepository,
        )
        val groupsRepository = GroupsRepository(this)
        val groupNoticeSyncer = GroupNoticeSyncer.create(this)
        val pushTokenManager = PushTokenManager(this)
        val appUpdateRepository = AppUpdateRepository()

        val factory = AppViewModelFactory(
            application = application,
            authRepository = authRepository,
            profileRepository = profileRepository,
            sessionStore = sessionStore,
            pushTokenManager = pushTokenManager,
            appUpdateRepository = appUpdateRepository,
        )
        appUpdateViewModel = ViewModelProvider(this, factory)[AppUpdateViewModel::class.java]
        val inboxFactory = PersonalInboxViewModelFactory(
            application = application,
            pdfRepository = pdfRepository,
            ocrRepository = ocrRepository,
            textRepository = textRepository,
            personalNoticeRepository = personalNoticeRepository,
            reminderRepository = reminderRepository,
            noticeSyncer = groupNoticeSyncer,
            sessionStore = sessionStore,
        )
        val reminderFactory = ReminderViewModelFactory(
            application = application,
            reminderRepository = reminderRepository,
            sessionStore = sessionStore,
        )
        val groupsFactory = GroupsViewModelFactory(
            application = application,
            groupsRepository = groupsRepository,
            pdfRepository = pdfRepository,
            ocrRepository = ocrRepository,
            textRepository = textRepository,
            sessionStore = sessionStore,
            noticeSyncer = groupNoticeSyncer,
        )

        setContent {
            val authViewModel: AuthViewModel = viewModel(factory = factory)
            val profileViewModel: ProfileViewModel = viewModel(factory = factory)
            val inboxViewModel: PersonalInboxViewModel = viewModel(factory = inboxFactory)
            val reminderViewModel: ReminderViewModel = viewModel(factory = reminderFactory)
            val groupsViewModel: GroupsViewModel = viewModel(factory = groupsFactory)
            // Observe the LiveData as Compose state; keying LaunchedEffect on the
            // LiveData instance itself would only run once and miss auth changes.
            val authState by authViewModel.state.observeAsState(AuthState.Checking)

            NoticeSyncApp(
                authViewModel = authViewModel,
                profileViewModel = profileViewModel,
                inboxViewModel = inboxViewModel,
                reminderViewModel = reminderViewModel,
                groupsViewModel = groupsViewModel,
                updateViewModel = appUpdateViewModel,
                pendingImport = pendingImport.value,
                pendingNoticeId = pendingNoticeId.value,
                pendingGroupId = pendingGroupId.value,
                pendingInviteCode = pendingInviteCode.value,
                onPendingImportConsumed = { pendingImport.value = null },
                onPendingNoticeConsumed = { pendingNoticeId.value = null },
                onPendingGroupConsumed = { pendingGroupId.value = null },
                onPendingInviteConsumed = {
                    pendingInviteStore.clear()
                    pendingInviteCode.value = null
                },
            )

            // Restore the session (from shared preferences) once the UI is ready.
            LaunchedEffect(authViewModel) { authViewModel.restoreSession() }

            // After sign-in, restore eligible reminders; after sign-out, cancel them.
            LaunchedEffect(authState) {
                when (val state = authState) {
                    is AuthState.Authenticated -> {
                        val userId = sessionStore.userId?.takeIf { it.isNotBlank() }
                        if (userId != null) {
                            activeUserId = userId
                            GroupNoticeSyncWorker.schedulePeriodic(applicationContext)
                            GroupNoticeSyncWorker.enqueueOneTime(applicationContext)
                            lifecycleScope.launch {
                                reminderRepository.reconcile(userId)
                            }
                            lifecycleScope.launch {
                                pushTokenManager.registerCurrent()
                            }
                        }
                    }
                    is AuthState.Unauthenticated -> {
                        val userId = activeUserId ?: sessionStore.userId
                        activeUserId = null
                        LocalNotifications.cancelAll(applicationContext)
                        GroupNoticeSyncWorker.cancel(applicationContext)
                        if (!userId.isNullOrBlank()) {
                            lifecycleScope.launch {
                                reminderRepository.cancelAllReminders(userId)
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::appUpdateViewModel.isInitialized) {
            appUpdateViewModel.checkOnOpenOrResume()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleImportIntent(intent)
        handleDestination(intent)
        handleInviteIntent(intent)
    }

    private fun handleInviteIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return
        val link = InviteLink.parse(intent.dataString) ?: return
        pendingInviteStore.pendingCode = link.code
        pendingInviteCode.value = link.code
        // A newly opened invite supersedes other waiting destinations.
        pendingNoticeId.value = null
        pendingGroupId.value = null
        pendingImport.value = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingNotice", pendingNoticeId.value)
        outState.putString("pendingGroup", pendingGroupId.value)
    }

    private fun handleDestination(intent: Intent) {
        val notice = intent.getStringExtra("noticeId")?.takeIf { it.isNotBlank() }
        val group = intent.getStringExtra("groupId")?.takeIf { it.isNotBlank() }
        if (notice == null && group == null) return
        // A new tap supersedes any destination still waiting for a fetch.
        pendingNoticeId.value = notice
        pendingGroupId.value = if (notice == null) group else null
    }

    private fun handleImportIntent(intent: Intent?) {
        val pending = importFromIntent(intent) ?: return
        pending.uri?.let { uri ->
            try {
                // Keep read access across the short import review when the
                // sender granted a persistable URI. Non-persistable grants are
                // still valid for the lifetime of this activity.
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {
                // Not a persistable grant; the transient grant is enough.
            }
        }
        pendingImport.value = pending
    }

    private fun importFromIntent(intent: Intent?): PendingImport? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return null
                if (uri.scheme != "content") return null
                when {
                    isPdf(intent, uri) -> PendingImport(uri = uri, name = intentTitle(intent))
                    isImage(intent, uri) -> PendingImport(uri = uri, name = intentTitle(intent))
                    isText(intent, uri) -> PendingImport(uri = uri, name = intentTitle(intent))
                    else -> null
                }
            }
            Intent.ACTION_SEND -> {
                val stream = singleStream(intent)
                if (stream != null && stream.scheme == "content") {
                    when {
                        isPdf(intent, stream) -> PendingImport(uri = stream, name = intentTitle(intent))
                        isImage(intent, stream) -> PendingImport(uri = stream, name = intentTitle(intent))
                        isText(intent, stream) -> PendingImport(uri = stream, name = intentTitle(intent))
                        else -> null
                    }?.let { return it }
                }
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                if (!text.isNullOrBlank() && isTextIntent(intent)) {
                    PendingImport(text = text, name = intentTitle(intent) ?: "Shared text")
                } else {
                    null
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streams = multipleStreams(intent)
                streams.firstOrNull { isPdf(intent, it) }?.let {
                    return PendingImport(uri = it, name = intentTitle(intent))
                }
                streams.firstOrNull { isImage(intent, it) }?.let {
                    return PendingImport(uri = it, name = intentTitle(intent))
                }
                streams.firstOrNull { isText(intent, it) }?.let {
                    return PendingImport(uri = it, name = intentTitle(intent))
                }
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                if (!text.isNullOrBlank() && isTextIntent(intent)) {
                    PendingImport(text = text, name = intentTitle(intent) ?: "Shared text")
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private fun isPdf(intent: Intent, uri: Uri): Boolean {
        val declared = intent.type
        if (!declared.isNullOrBlank() && declared != "*/*" && !declared.startsWith("application/pdf")) {
            return false
        }
        val resolved = try {
            contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        return declared?.startsWith("application/pdf") == true ||
            resolved?.startsWith("application/pdf") == true ||
            uri.path?.endsWith(".pdf", ignoreCase = true) == true
    }

    private fun isText(intent: Intent, uri: Uri): Boolean {
        val declared = intent.type
        val resolved = try {
            contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        return declared?.startsWith("text/") == true ||
            resolved?.startsWith("text/") == true ||
            uri.path?.endsWith(".txt", ignoreCase = true) == true ||
            uri.path?.endsWith(".md", ignoreCase = true) == true
    }

    private fun isImage(intent: Intent, uri: Uri): Boolean {
        val declared = intent.type
        if (!declared.isNullOrBlank() && declared != "*/*" && !declared.startsWith("image/")) {
            return false
        }
        val resolved = try {
            contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        return declared?.startsWith("image/") == true ||
            resolved?.startsWith("image/") == true ||
            uri.path?.endsWith(".png", ignoreCase = true) == true ||
            uri.path?.endsWith(".jpg", ignoreCase = true) == true ||
            uri.path?.endsWith(".jpeg", ignoreCase = true) == true
    }

    private fun isTextIntent(intent: Intent): Boolean {
        return intent.type?.startsWith("text/") == true || intent.type.isNullOrBlank()
    }

    private fun intentTitle(intent: Intent): String? {
        return intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun singleStream(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun multipleStreams(intent: Intent): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList()
        }
    }
}
