package app.noticesync

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.GroupsApiResult
import app.noticesync.data.AudienceProfile
import app.noticesync.data.GroupAudienceResolver
import app.noticesync.data.GroupDetail
import app.noticesync.data.GroupHistoryDetail
import app.noticesync.data.GroupHistoryEntry
import app.noticesync.data.GroupLabel
import app.noticesync.data.GroupMember
import app.noticesync.data.GroupNoticeRequest
import app.noticesync.data.GroupSummary
import app.noticesync.data.GroupsRepository
import app.noticesync.data.InviteLink
import app.noticesync.data.NoticePdfParser
import app.noticesync.data.OcrRepository
import app.noticesync.data.PageSource
import app.noticesync.data.PdfRepository
import app.noticesync.data.Profile
import app.noticesync.data.QrCodec
import app.noticesync.data.QrImage
import app.noticesync.data.QrImageStore
import app.noticesync.data.SessionStore
import app.noticesync.data.TextContentRepository
import app.noticesync.data.normalizeReminderOffsetMinutes
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** UI state for the group Send popup (draft + delivery preview). */
data class GroupSendUiState(
    val groupId: String,
    val groupName: String,
    val labels: List<GroupLabel> = emptyList(),
    val members: List<GroupMember> = emptyList(),
    val loadingGroup: Boolean = true,
    val importing: Boolean = false,
    val importMessage: String? = null,
    val importError: String? = null,
    val reviewFlags: List<String> = emptyList(),
    val title: String = "",
    val body: String = "",
    val originalText: String? = null,
    val intendedAudience: String = "",
    val extractedAudience: String = "",
    val deadlineIso: String? = null,
    /** Explicit admin choice; null means use the resolver's unambiguous match. */
    val selectedLabel: String? = null,
    val sendToAll: Boolean = false,
    val clientKey: String,
    val sending: Boolean = false,
    val sendError: String? = null,
    val hasDraft: Boolean = false,
    /** Admin-selected reminder offsets in minutes before the confirmed deadline. */
    val reminderOffsets: List<Long> = emptyList(),
    /** Shown when clearing the deadline also removed chosen reminder times. */
    val deadlineClearedReason: String? = null,
)

data class GroupSendPreview(
    val resolution: GroupAudienceResolver.Resolution,
    val effectiveLabel: String?,
    val recipientCount: Int,
    val canSend: Boolean,
)

/** Admin Invite QR popup state (current active invite + exported PNG image). */
data class InviteQrUiState(
    val groupId: String,
    val groupName: String,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val exporting: Boolean = false,
    val code: String? = null,
    val inviteUrl: String? = null,
    val qr: QrImage? = null,
    val error: String? = null,
    val status: String? = null,
    val statusIsError: Boolean = false,
)

enum class JoinInviteRetry { PREVIEW, JOIN }

/** Student Join via QR flow state (preview confirmation, Join, errors/retry). */
data class JoinInviteUiState(
    val code: String? = null,
    val groupId: String? = null,
    val groupName: String? = null,
    val loading: Boolean = false,
    val joining: Boolean = false,
    val alreadyMember: Boolean = false,
    val joined: Boolean = false,
    val errorTitle: String? = null,
    val error: String? = null,
    val retry: JoinInviteRetry? = null,
    val expired: Boolean = false,
)

/** Admin sent-history sheet state, scoped to one group for the current admin. */
data class GroupHistoryUiState(
    val groupId: String,
    val groupName: String,
    val loading: Boolean = true,
    val error: String? = null,
    val items: List<GroupHistoryEntry> = emptyList(),
    val detailId: String? = null,
    val detail: GroupHistoryDetail? = null,
    val detailLoading: Boolean = false,
    val detailError: String? = null,
)

/** Computes the proposed audience and recipient count without widening. */
fun GroupSendUiState.preview(): GroupSendPreview {
    val resolution = GroupAudienceResolver.resolve(
        sourceText = buildString {
            if (title.isNotBlank()) appendLine(title)
            if (intendedAudience.isNotBlank()) appendLine(intendedAudience)
            val source = originalText?.takeIf { it.isNotBlank() } ?: body
            if (source.isNotBlank()) appendLine(source)
        },
        extractedLabel = extractedAudience.ifBlank { intendedAudience },
        labels = labels,
    )
    val selectedCanonical = selectedLabel?.let { chosen ->
        labels.firstOrNull { it.label.equals(chosen, ignoreCase = true) }?.label
    }
    val effectiveLabel = when {
        sendToAll -> null
        selectedCanonical != null -> selectedCanonical
        else -> resolution.label?.takeIf { !resolution.ambiguous && !resolution.needsSelection }
    }
    val count = GroupAudienceResolver.recipientCount(members, effectiveLabel, sendToAll)
    val canSend = !loadingGroup && !importing && !sending &&
        title.isNotBlank() && body.isNotBlank() &&
        if (sendToAll) {
            members.isNotEmpty()
        } else {
            effectiveLabel != null && count > 0
        }
    return GroupSendPreview(
        resolution = resolution,
        effectiveLabel = effectiveLabel,
        recipientCount = count,
        canSend = canSend,
    )
}

/**
 * Groups screen + management + Send flow. All authorization and recipient
 * resolution is enforced by the Worker; this ViewModel only drives UI state.
 */
class GroupsViewModel(
    application: Application,
    private val groupsRepository: GroupsRepository,
    private val pdfRepository: PdfRepository,
    private val ocrRepository: OcrRepository,
    private val textRepository: TextContentRepository,
    private val sessionStore: SessionStore,
    private val noticeSyncer: GroupNoticeSyncer,
) : AndroidViewModel(application) {

    private var audienceProfile: AudienceProfile? = null

    private val _groups = MutableStateFlow<List<GroupSummary>?>(null)
    val groups: StateFlow<List<GroupSummary>?> = _groups.asStateFlow()

    private val _groupsLoading = MutableStateFlow(false)
    val groupsLoading: StateFlow<Boolean> = _groupsLoading.asStateFlow()

    private val _groupsError = MutableStateFlow<String?>(null)
    val groupsError: StateFlow<String?> = _groupsError.asStateFlow()

    /** One-shot status/error message shown in the screen snackbar. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _manageGroup = MutableStateFlow<GroupDetail?>(null)
    val manageGroup: StateFlow<GroupDetail?> = _manageGroup.asStateFlow()

    private val _manageLoading = MutableStateFlow(false)
    val manageLoading: StateFlow<Boolean> = _manageLoading.asStateFlow()

    private val _manageBusy = MutableStateFlow(false)
    val manageBusy: StateFlow<Boolean> = _manageBusy.asStateFlow()

    private val _manageError = MutableStateFlow<String?>(null)
    val manageError: StateFlow<String?> = _manageError.asStateFlow()

    private val _sendState = MutableStateFlow<GroupSendUiState?>(null)
    val sendState: StateFlow<GroupSendUiState?> = _sendState.asStateFlow()

    private val _historyState = MutableStateFlow<GroupHistoryUiState?>(null)
    val historyState: StateFlow<GroupHistoryUiState?> = _historyState.asStateFlow()

    private val _inviteQr = MutableStateFlow<InviteQrUiState?>(null)
    val inviteQr: StateFlow<InviteQrUiState?> = _inviteQr.asStateFlow()

    private val _joinInvite = MutableStateFlow<JoinInviteUiState?>(null)
    val joinInvite: StateFlow<JoinInviteUiState?> = _joinInvite.asStateFlow()

    private var importedJob: Job? = null
    private var inviteQrJob: Job? = null
    private var inviteDecodeJob: Job? = null
    private var invitePreviewJob: Job? = null
    private var inviteJoinJob: Job? = null

    fun useProfile(profile: Profile?) {
        if (profile == null) {
            audienceProfile = null
            return
        }
        val currentUser = sessionStore.userId?.takeIf { it.isNotBlank() }
        // Ignore a stale/persisted profile that belongs to a different account.
        if (currentUser == null || profile.id != currentUser) return
        audienceProfile = AudienceProfile.from(profile)
    }

    fun clear() {
        importedJob?.cancel()
        importedJob = null
        inviteQrJob?.cancel()
        inviteQrJob = null
        cancelInviteJoinJobs()
        audienceProfile = null
        _groups.value = null
        _groupsError.value = null
        _manageGroup.value = null
        _manageError.value = null
        _sendState.value = null
        _historyState.value = null
        _inviteQr.value = null
        _joinInvite.value = null
    }

    fun clearMessage() {
        _message.value = null
    }

    fun showMessage(text: String) {
        _message.value = text
    }

    fun clearManageState() {
        _manageGroup.value = null
        _manageError.value = null
        _manageBusy.value = false
    }

    private fun token(): String? = sessionStore.accessToken?.takeIf { it.isNotBlank() }

    fun refreshGroups() {
        val token = token()
        if (token == null) {
            _groups.value = emptyList()
            _groupsError.value = null
            return
        }
        _groupsLoading.value = true
        _groupsError.value = null
        viewModelScope.launch {
            when (val result = groupsRepository.getGroups(token)) {
                is GroupsApiResult.Failure -> {
                    _groupsError.value = result.message
                    if (_groups.value == null) _groups.value = emptyList()
                }
                is GroupsApiResult.Success -> {
                    _groups.value = result.value
                    _groupsError.value = null
                }
            }
            _groupsLoading.value = false
        }
    }

    fun createGroup(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) {
            _message.value = "Enter a group name."
            return
        }
        val token = token() ?: run {
            _message.value = "Sign in to create a group."
            return
        }
        viewModelScope.launch {
            when (val result = groupsRepository.createGroup(token, clean)) {
                is GroupsApiResult.Failure -> _message.value = result.message
                is GroupsApiResult.Success -> {
                    _message.value = "Group created. You are its admin."
                    refreshGroups()
                }
            }
        }
    }

    private var manageJob: Job? = null

    fun loadManageGroup(groupId: String) {
        manageJob?.cancel()
        manageJob = viewModelScope.launch { fetchManageGroup(groupId) }
    }

    // A newly added group may not exist in the cached summaries yet.
    suspend fun openLinkedGroup(groupId: String): GroupDetail? {
        manageJob?.cancel()
        return fetchManageGroup(groupId)
    }

    private suspend fun fetchManageGroup(groupId: String): GroupDetail? {
        _manageGroup.value = null
        _manageError.value = null
        val token = token() ?: run {
            _manageError.value = "Sign in to manage this group."
            return null
        }
        _manageLoading.value = true
        try {
            return when (val result = groupsRepository.getGroup(token, groupId)) {
                is GroupsApiResult.Failure -> {
                    _manageError.value = result.message
                    null
                }
                is GroupsApiResult.Success -> result.value.takeIf { it.id == groupId }
                    .also { _manageGroup.value = it }
            }
        } finally {
            _manageLoading.value = false
        }
    }

    fun addMember(groupId: String, identifier: String, audienceLabel: String?) {
        val clean = identifier.trim()
        if (clean.isBlank()) {
            _manageError.value = "Enter an exact @username or NID."
            return
        }
        val token = token() ?: run {
            _manageError.value = "Sign in to manage this group."
            return
        }
        val beforeIds = _manageGroup.value?.takeIf { it.id == groupId }?.members
            ?.map { it.userId }?.toSet() ?: emptySet()
        _manageBusy.value = true
        _manageError.value = null
        viewModelScope.launch {
            when (val result = groupsRepository.addMember(token, groupId, clean)) {
                is GroupsApiResult.Failure -> _manageError.value = result.message
                is GroupsApiResult.Success -> {
                    val added = result.value.members.firstOrNull { it.userId !in beforeIds }
                    var finalDetail: GroupDetail = result.value
                    var labelError: String? = null
                    if (added != null && !audienceLabel.isNullOrBlank()) {
                        when (val updated = groupsRepository.updateMember(
                            token = token,
                            groupId = groupId,
                            userId = added.userId,
                            setAudienceLabel = true,
                            audienceLabel = audienceLabel,
                        )) {
                            is GroupsApiResult.Failure -> labelError = updated.message
                            is GroupsApiResult.Success -> Unit
                        }
                        when (val refreshed = groupsRepository.getGroup(token, groupId)) {
                            is GroupsApiResult.Success -> finalDetail = refreshed.value
                            is GroupsApiResult.Failure -> Unit
                        }
                    }
                    _manageGroup.value = finalDetail
                    if (labelError != null) {
                        _manageError.value = "Member added, but label was not set: $labelError"
                    } else {
                        _message.value = "Member added to the group."
                    }
                    refreshGroups()
                }
            }
            _manageBusy.value = false
        }
    }

    fun setMemberLabel(groupId: String, userId: String, audienceLabel: String?) {
        val token = token() ?: return
        _manageBusy.value = true
        _manageError.value = null
        viewModelScope.launch {
            when (val result = groupsRepository.updateMember(
                token = token,
                groupId = groupId,
                userId = userId,
                setAudienceLabel = true,
                audienceLabel = audienceLabel,
            )) {
                is GroupsApiResult.Failure -> _manageError.value = result.message
                is GroupsApiResult.Success -> {
                    val member = result.value
                    _manageGroup.update { current ->
                        current?.takeIf { it.id == groupId }?.copy(
                            members = current.members.map {
                                if (it.userId == member.userId) member else it
                            },
                        )
                    }
                    _message.value = if (audienceLabel.isNullOrBlank()) {
                        "Audience label cleared."
                    } else {
                        "Audience label set to $audienceLabel."
                    }
                }
            }
            _manageBusy.value = false
        }
    }

    fun promoteMember(groupId: String, userId: String) {
        val token = token() ?: return
        _manageBusy.value = true
        _manageError.value = null
        viewModelScope.launch {
            when (val result = groupsRepository.updateMember(
                token = token,
                groupId = groupId,
                userId = userId,
                role = "admin",
            )) {
                is GroupsApiResult.Failure -> _manageError.value = result.message
                is GroupsApiResult.Success -> {
                    val member = result.value
                    _manageGroup.update { current ->
                        current?.takeIf { it.id == groupId }?.copy(
                            members = current.members.map {
                                if (it.userId == member.userId) member else it
                            },
                        )
                    }
                    _message.value = "Promoted to admin."
                    refreshGroups()
                }
            }
            _manageBusy.value = false
        }
    }

    fun saveLabel(groupId: String, label: String, aliases: List<String>, previousLabel: String?) {
        val clean = label.trim()
        if (clean.isBlank()) {
            _manageError.value = "Enter an audience label."
            return
        }
        val token = token() ?: return
        _manageBusy.value = true
        _manageError.value = null
        viewModelScope.launch {
            when (val result = groupsRepository.saveLabel(
                token = token,
                groupId = groupId,
                label = clean,
                aliases = aliases,
                previousLabel = previousLabel,
            )) {
                is GroupsApiResult.Failure -> _manageError.value = result.message
                is GroupsApiResult.Success -> {
                    _message.value = "Audience label saved."
                    reloadManageDetail(token, groupId)
                }
            }
            _manageBusy.value = false
        }
    }

    fun deleteLabel(groupId: String, label: String) {
        val token = token() ?: return
        _manageBusy.value = true
        _manageError.value = null
        viewModelScope.launch {
            when (val result = groupsRepository.deleteLabel(token, groupId, label)) {
                is GroupsApiResult.Failure -> _manageError.value = result.message
                is GroupsApiResult.Success -> {
                    _message.value = "Audience label removed."
                    reloadManageDetail(token, groupId)
                }
            }
            _manageBusy.value = false
        }
    }

    private suspend fun reloadManageDetail(token: String, groupId: String, clearBusy: Boolean = false) {
        when (val refreshed = groupsRepository.getGroup(token, groupId)) {
            is GroupsApiResult.Success -> _manageGroup.value = refreshed.value
            is GroupsApiResult.Failure -> Unit
        }
        refreshGroups()
        if (clearBusy) _manageBusy.value = false
    }

    // ---------- Admin sent history ----------

    fun openHistory(groupId: String, groupName: String) {
        _historyState.value = GroupHistoryUiState(
            groupId = groupId,
            groupName = groupName,
            loading = true,
        )
        loadHistory(groupId)
    }

    fun retryHistory() {
        val state = _historyState.value ?: return
        loadHistory(state.groupId)
    }

    private fun loadHistory(groupId: String) {
        val token = token()
        if (token == null) {
            _historyState.update {
                it?.takeIf { s -> s.groupId == groupId }?.copy(
                    loading = false,
                    error = "Sign in to view sent history.",
                )
            }
            return
        }
        _historyState.update {
            it?.takeIf { s -> s.groupId == groupId }?.copy(
                loading = true,
                error = null,
            )
        }
        viewModelScope.launch {
            when (val result = groupsRepository.fetchHistory(token, groupId)) {
                is GroupsApiResult.Failure -> _historyState.update {
                    it?.takeIf { s -> s.groupId == groupId }?.copy(
                        loading = false,
                        error = result.message,
                    )
                }
                is GroupsApiResult.Success -> _historyState.update {
                    it?.takeIf { s -> s.groupId == groupId }?.copy(
                        loading = false,
                        error = null,
                        items = result.value,
                    )
                }
            }
        }
    }

    fun dismissHistory() {
        _historyState.value = null
    }

    fun openHistoryDetail(noticeId: String) {
        val state = _historyState.value ?: return
        val token = token()
        if (token == null) {
            _historyState.update {
                it?.takeIf { s -> s.groupId == state.groupId }?.copy(
                    detailId = noticeId,
                    detail = null,
                    detailLoading = false,
                    detailError = "Sign in to view notice details.",
                )
            }
            return
        }
        _historyState.update {
            it?.takeIf { s -> s.groupId == state.groupId }?.copy(
                detailId = noticeId,
                detail = null,
                detailLoading = true,
                detailError = null,
            )
        }
        viewModelScope.launch {
            when (val result = groupsRepository.fetchHistoryDetail(token, state.groupId, noticeId)) {
                is GroupsApiResult.Failure -> _historyState.update {
                    it?.takeIf { s -> s.groupId == state.groupId && s.detailId == noticeId }?.copy(
                        detailLoading = false,
                        detailError = result.message,
                    )
                }
                is GroupsApiResult.Success -> _historyState.update {
                    it?.takeIf { s -> s.groupId == state.groupId && s.detailId == noticeId }?.copy(
                        detailLoading = false,
                        detailError = null,
                        detail = result.value,
                    )
                }
            }
        }
    }

    fun retryHistoryDetail() {
        val noticeId = _historyState.value?.detailId ?: return
        openHistoryDetail(noticeId)
    }

    fun closeHistoryDetail() {
        _historyState.update {
            it?.copy(
                detailId = null,
                detail = null,
                detailLoading = false,
                detailError = null,
            )
        }
    }

    // ---------- Admin Invite QR ----------

    fun openInviteQr(groupId: String, groupName: String) {
        inviteQrJob?.cancel()
        _inviteQr.value = InviteQrUiState(groupId = groupId, groupName = groupName, loading = true)
        requestInviteQr(groupId, regenerate = false)
    }

    fun retryInviteQr() {
        val state = _inviteQr.value ?: return
        if (state.loading || state.busy || state.exporting) return
        _inviteQr.update { current ->
            current?.takeIf { it.groupId == state.groupId }?.copy(
                loading = current.qr == null,
                error = null,
                status = null,
                statusIsError = false,
            )
        }
        requestInviteQr(state.groupId, regenerate = false)
    }

    fun regenerateInviteQr() {
        val state = _inviteQr.value ?: return
        if (state.loading || state.busy || state.exporting) return
        _inviteQr.update { current ->
            current?.takeIf { it.groupId == state.groupId }?.copy(
                busy = true,
                error = null,
                status = null,
                statusIsError = false,
            )
        }
        requestInviteQr(state.groupId, regenerate = true)
    }

    private fun requestInviteQr(groupId: String, regenerate: Boolean) {
        inviteQrJob?.cancel()
        val token = token()
        if (token == null) {
            _inviteQr.update { current ->
                current?.takeIf { it.groupId == groupId }?.copy(
                    loading = false,
                    busy = false,
                    error = "Sign in to manage the QR code.",
                )
            }
            return
        }
        inviteQrJob = viewModelScope.launch {
            val result = if (regenerate) {
                groupsRepository.regenerateInvite(token, groupId)
            } else {
                groupsRepository.fetchInvite(token, groupId)
            }
            if (inviteQrJob !== coroutineContext[Job]) return@launch
            when (result) {
                is GroupsApiResult.Failure -> {
                    _inviteQr.update { current ->
                        current?.takeIf { it.groupId == groupId }?.copy(
                            loading = false,
                            busy = false,
                            error = result.message,
                        )
                    }
                }
                is GroupsApiResult.Success -> {
                    val code = result.value
                    val inviteUrl = InviteLink.buildUrl(BuildConfig.INVITE_BASE_URL, code)
                    if (inviteUrl == null) {
                        _inviteQr.update { current ->
                            current?.takeIf { it.groupId == groupId }?.copy(
                                loading = false,
                                busy = false,
                                error = "Invite URL is not configured as a valid HTTPS address.",
                            )
                        }
                        return@launch
                    }
                    val encoded = runCatching {
                        withContext(Dispatchers.Default) {
                            QrCodec.encode(inviteUrl, QrCodec.DEFAULT_SIZE)
                        }
                    }
                    if (inviteQrJob !== coroutineContext[Job]) return@launch
                    val qr = encoded.getOrNull()
                    if (qr == null) {
                        _inviteQr.update { current ->
                            current?.takeIf { it.groupId == groupId }?.copy(
                                loading = false,
                                busy = false,
                                error = "Could not generate the QR image: " +
                                    (encoded.exceptionOrNull()?.message ?: "unknown error"),
                            )
                        }
                        return@launch
                    }
                    _inviteQr.update { current ->
                        current?.takeIf { it.groupId == groupId }?.copy(
                            loading = false,
                            busy = false,
                            code = code,
                            inviteUrl = inviteUrl,
                            qr = qr,
                            error = null,
                            status = if (regenerate) {
                                "New QR generated. The old QR no longer works."
                            } else {
                                current.status
                            },
                            statusIsError = false,
                        )
                    }
                }
            }
        }
    }

    fun downloadInviteQr() {
        val state = _inviteQr.value ?: return
        val qr = state.qr ?: return
        if (state.loading || state.busy || state.exporting) return
        val groupId = state.groupId
        val app = getApplication<Application>()
        _inviteQr.update { current ->
            current?.takeIf { it.groupId == groupId }?.copy(
                exporting = true,
                status = null,
                statusIsError = false,
            )
        }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                QrImageStore.saveToDownloads(app, qr, state.groupName)
            }
            _inviteQr.update { current ->
                current?.takeIf { it.groupId == groupId }?.copy(
                    exporting = false,
                    status = outcome.fold(
                        onSuccess = { "Saved PNG to $it." },
                        onFailure = { "Could not save PNG: ${it.message ?: "unknown error"}" },
                    ),
                    statusIsError = outcome.isFailure,
                )
            }
        }
    }

    fun shareInviteQr() {
        val state = _inviteQr.value ?: return
        val qr = state.qr ?: return
        if (state.loading || state.busy || state.exporting) return
        val groupId = state.groupId
        val app = getApplication<Application>()
        _inviteQr.update { current ->
            current?.takeIf { it.groupId == groupId }?.copy(
                exporting = true,
                status = null,
                statusIsError = false,
            )
        }
        viewModelScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                QrImageStore.writeSharePng(app, qr, state.groupName)
            }
            val uri = prepared.getOrNull()
            if (uri == null) {
                val detail = prepared.exceptionOrNull()?.message ?: "unknown error"
                _inviteQr.update { current ->
                    current?.takeIf { it.groupId == groupId }?.copy(
                        exporting = false,
                        status = "Could not prepare PNG for sharing: $detail",
                        statusIsError = true,
                    )
                }
                return@launch
            }
            val shareError = runCatching {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Join ${state.groupName} on NoticeSync")
                    clipData = ClipData.newUri(app.contentResolver, "NoticeSync invite QR", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(send, "Share invite QR").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                app.startActivity(chooser)
            }.exceptionOrNull()
            _inviteQr.update { current ->
                current?.takeIf { it.groupId == groupId }?.copy(
                    exporting = false,
                    status = if (shareError == null) {
                        "Share sheet opened with PNG."
                    } else {
                        "Could not open share sheet: ${shareError.message ?: "unknown error"}"
                    },
                    statusIsError = shareError != null,
                )
            }
        }
    }

    fun dismissInviteQr() {
        if (_inviteQr.value?.busy == true || _inviteQr.value?.exporting == true) return
        inviteQrJob?.cancel()
        inviteQrJob = null
        _inviteQr.value = null
    }

    // ---------- Student Join via QR ----------

    private fun cancelInviteJoinJobs() {
        inviteDecodeJob?.cancel()
        inviteDecodeJob = null
        invitePreviewJob?.cancel()
        invitePreviewJob = null
        inviteJoinJob?.cancel()
        inviteJoinJob = null
    }

    /** Handles the raw text returned by the camera code scanner. */
    fun handleInviteScanPayload(raw: String?) {
        cancelInviteJoinJobs()
        val link = InviteLink.parse(raw)
        if (link == null) {
            _joinInvite.value = JoinInviteUiState(
                errorTitle = "Not a NoticeSync invite",
                error = "That QR code isn't a NoticeSync group invite.",
            )
            return
        }
        startInvitePreview(link.code)
    }

    /** Reads a QR code from a chosen image/screenshot, then previews the invite. */
    fun decodeInviteImage(uri: Uri) {
        cancelInviteJoinJobs()
        _joinInvite.value = JoinInviteUiState(loading = true)
        val app = getApplication<Application>()
        inviteDecodeJob = viewModelScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching { QrImageStore.decodeQrFromUri(app, uri) }
            }
            if (inviteDecodeJob !== coroutineContext[Job]) return@launch
            if (_joinInvite.value?.loading != true) return@launch
            val failure = decoded.exceptionOrNull()
            if (failure != null) {
                _joinInvite.value = JoinInviteUiState(
                    errorTitle = "Could not read image",
                    error = "Could not open that image. Try another screenshot or scan the QR code with the camera.",
                )
                return@launch
            }
            val raw = decoded.getOrNull()
            if (raw.isNullOrBlank()) {
                _joinInvite.value = JoinInviteUiState(
                    errorTitle = "No QR code found",
                    error = "No QR code was found in that image. Try a clearer image or scan the QR code with the camera.",
                )
                return@launch
            }
            val link = InviteLink.parse(raw)
            if (link == null) {
                _joinInvite.value = JoinInviteUiState(
                    errorTitle = "Not a NoticeSync invite",
                    error = "That QR code isn't a NoticeSync group invite.",
                )
                return@launch
            }
            startInvitePreview(link.code)
        }
    }

    /** Fetches the group name for an invite code and shows the Join confirmation. */
    fun previewInvite(rawCode: String) {
        cancelInviteJoinJobs()
        val code = InviteLink.normalizeCode(rawCode)
        if (code == null) {
            _joinInvite.value = JoinInviteUiState(
                errorTitle = "Invalid invite",
                error = "This invite link is not valid.",
            )
            return
        }
        startInvitePreview(code)
    }

    private fun startInvitePreview(code: String) {
        invitePreviewJob?.cancel()
        inviteJoinJob?.cancel()
        inviteJoinJob = null
        _joinInvite.value = JoinInviteUiState(code = code, loading = true)
        launchInvitePreview(code)
    }

    private fun launchInvitePreview(code: String) {
        invitePreviewJob?.cancel()
        val token = token()
        if (token == null) {
            _joinInvite.update { current ->
                current?.takeIf { it.code == code }?.copy(
                    loading = false,
                    errorTitle = "Sign in required",
                    error = "Sign in to join a group.",
                    retry = null,
                )
            }
            return
        }
        invitePreviewJob = viewModelScope.launch {
            val result = groupsRepository.previewInvite(token, code)
            if (invitePreviewJob !== coroutineContext[Job]) return@launch
            val current = _joinInvite.value ?: return@launch
            if (current.code != code || !current.loading) return@launch
            when (result) {
                is GroupsApiResult.Failure -> {
                    applyInviteFailure(code, result, JoinInviteRetry.PREVIEW)
                }
                is GroupsApiResult.Success -> {
                    val preview = result.value
                    _joinInvite.update { state ->
                        state?.takeIf { it.code == code && it.loading }?.copy(
                            loading = false,
                            groupId = preview.id,
                            groupName = preview.name,
                            alreadyMember = preview.alreadyMember || preview.member,
                            error = null,
                            errorTitle = null,
                            retry = null,
                            expired = false,
                        )
                    }
                }
            }
        }
    }

    /** Explicit Join action. Repeat joins are idempotent on the Worker. */
    fun confirmJoinInvite() {
        val state = _joinInvite.value ?: return
        if (state.loading || state.joining || state.joined) return
        val code = state.code ?: return
        if (state.error != null && state.retry != JoinInviteRetry.JOIN) return
        val token = token()
        if (token == null) {
            _joinInvite.update { current ->
                current?.takeIf { it.code == code }?.copy(
                    joining = false,
                    errorTitle = "Sign in required",
                    error = "Sign in to join a group.",
                    retry = null,
                )
            }
            return
        }
        inviteJoinJob?.cancel()
        _joinInvite.update { current ->
            current?.takeIf { it.code == code }?.copy(
                joining = true,
                errorTitle = null,
                error = null,
                retry = null,
                expired = false,
            )
        }
        inviteJoinJob = viewModelScope.launch {
            val result = groupsRepository.joinInvite(token, code)
            if (inviteJoinJob !== coroutineContext[Job]) return@launch
            val current = _joinInvite.value ?: return@launch
            if (current.code != code || !current.joining) return@launch
            when (result) {
                is GroupsApiResult.Failure -> {
                    applyInviteFailure(code, result, JoinInviteRetry.JOIN)
                }
                is GroupsApiResult.Success -> {
                    val joined = result.value
                    val name = joined.name.ifBlank { current.groupName ?: "Group" }
                    _joinInvite.update { s ->
                        s?.takeIf { it.code == code }?.copy(
                            joining = false,
                            joined = true,
                            alreadyMember = joined.alreadyMember,
                            groupId = joined.id.ifBlank { s.groupId },
                            groupName = name,
                            errorTitle = null,
                            error = null,
                            retry = null,
                            expired = false,
                        )
                    }
                    refreshGroups()
                }
            }
        }
    }

    fun retryJoinInvite() {
        val state = _joinInvite.value ?: return
        when (state.retry) {
            JoinInviteRetry.PREVIEW -> {
                val code = state.code ?: return
                invitePreviewJob?.cancel()
                inviteJoinJob?.cancel()
                _joinInvite.value = state.copy(
                    loading = true,
                    joining = false,
                    error = null,
                    errorTitle = null,
                    retry = null,
                    expired = false,
                )
                launchInvitePreview(code)
            }
            JoinInviteRetry.JOIN -> {
                if (state.loading || state.joining || state.joined) return
                confirmJoinInvite()
            }
            null -> Unit
        }
    }

    fun dismissJoinInvite() {
        if (_joinInvite.value?.joining == true) return
        cancelInviteJoinJobs()
        _joinInvite.value = null
    }

    private fun applyInviteFailure(
        code: String,
        failure: GroupsApiResult.Failure,
        retryAction: JoinInviteRetry,
    ) {
        val expired = failure.statusCode == 410
        val retryable = failure.statusCode == null || failure.statusCode >= 500
        val title = when {
            expired -> "QR code expired or replaced"
            failure.statusCode == 400 -> "Invalid invite"
            failure.statusCode == 401 -> "Sign in required"
            retryAction == JoinInviteRetry.JOIN -> "Could not join group"
            else -> "Could not check invite"
        }
        val detail = failure.message.trim().takeIf {
            it.isNotBlank() && !it.equals("Network error", ignoreCase = true)
        }
        val message = when {
            expired -> failure.message
            retryable -> {
                val action = if (retryAction == JoinInviteRetry.PREVIEW) {
                    "Could not reach NoticeSync to check this invite."
                } else {
                    "Could not reach NoticeSync to join this group."
                }
                "$action Check your connection and try again." +
                    if (detail != null) " ($detail)" else ""
            }
            else -> failure.message
        }
        _joinInvite.update { current ->
            current?.takeIf { it.code == code }?.copy(
                loading = false,
                joining = false,
                errorTitle = title,
                error = message,
                retry = if (retryable) retryAction else null,
                expired = expired,
            )
        }
    }

    // ---------- Send flow ----------

    fun openSend(groupId: String, groupName: String) {
        importedJob?.cancel()
        importedJob = null
        val clientKey = UUID.randomUUID().toString()
        _sendState.value = GroupSendUiState(
            groupId = groupId,
            groupName = groupName,
            loadingGroup = true,
            clientKey = clientKey,
        )
        val token = token()
        if (token == null) {
            _sendState.update {
                it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                    loadingGroup = false,
                    sendError = "Sign in to send a notice.",
                )
            }
            return
        }
        viewModelScope.launch {
            when (val result = groupsRepository.getGroup(token, groupId)) {
                is GroupsApiResult.Failure -> _sendState.update {
                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                        loadingGroup = false,
                        sendError = result.message,
                    )
                }
                is GroupsApiResult.Success -> _sendState.update {
                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                        groupName = result.value.name,
                        labels = result.value.labels,
                        members = result.value.members,
                        loadingGroup = false,
                    )
                }
            }
        }
    }

    fun dismissSend() {
        if (_sendState.value?.sending == true) return
        importedJob?.cancel()
        importedJob = null
        _sendState.value = null
    }

    fun importSendUri(uri: Uri) {
        val current = _sendState.value ?: return
        val clientKey = current.clientKey
        importedJob?.cancel()
        _sendState.update {
            it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                importing = true,
                importMessage = "Reading file…",
                importError = null,
            )
        }
        importedJob = viewModelScope.launch {
            val job = coroutineContext[Job]
            try {
                val mime = textRepository.mimeType(uri)
                val name = textRepository.displayName(uri)
                var fromOcr = false
                val text: String = when {
                    mime?.startsWith("application/pdf") == true ||
                        name?.endsWith(".pdf", ignoreCase = true) == true -> {
                        val result = pdfRepository.extractTextWithOcr(
                            uri = uri,
                            ocrRepository = ocrRepository,
                            onProgress = { page, total ->
                                _sendState.update {
                                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                                        importMessage = "Reading page $page of $total…",
                                    )
                                }
                            },
                            isCancelled = { job?.isActive == false },
                        )
                        if (job?.isActive == false) return@launch
                        if (result.cancelled) return@launch
                        if (result.error != null) throw ImportException(result.error)
                        fromOcr = result.pageSources.any { it.source == PageSource.OCR }
                        result.fullText?.takeIf { it.isNotBlank() }
                            ?: throw ImportException("No readable text was found in this PDF.")
                    }
                    mime?.startsWith("image/") == true ||
                        name?.endsWith(".png", ignoreCase = true) == true ||
                        name?.endsWith(".jpg", ignoreCase = true) == true ||
                        name?.endsWith(".jpeg", ignoreCase = true) == true -> {
                        val result = ocrRepository.recognizeUri(uri)
                        if (result.error != null) throw ImportException(result.error)
                        fromOcr = true
                        result.text?.takeIf { it.isNotBlank() }
                            ?: throw ImportException("No readable text was found in this image.")
                    }
                    mime?.startsWith("text/") == true ||
                        name?.endsWith(".txt", ignoreCase = true) == true ||
                        name?.endsWith(".md", ignoreCase = true) == true -> {
                        val result = textRepository.readText(uri)
                        if (result.error != null) throw ImportException(result.error)
                        result.text?.takeIf { it.isNotBlank() }
                            ?: throw ImportException("The selected text file is empty.")
                    }
                    else -> {
                        val result = pdfRepository.extractTextWithOcr(
                            uri = uri,
                            ocrRepository = ocrRepository,
                            onProgress = { page, total ->
                                _sendState.update {
                                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                                        importMessage = "Reading page $page of $total…",
                                    )
                                }
                            },
                            isCancelled = { job?.isActive == false },
                        )
                        if (job?.isActive == false) return@launch
                        if (result.cancelled) return@launch
                        if (result.error != null) throw ImportException(result.error)
                        fromOcr = result.pageSources.any { it.source == PageSource.OCR }
                        result.fullText?.takeIf { it.isNotBlank() }
                            ?: throw ImportException("No readable text was found in this file.")
                    }
                }
                parseAndApplyForSend(
                    text,
                    name,
                    clientKey,
                    importLabel = "Imported. Review before sending.",
                    fromOcr = fromOcr,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                _sendState.update {
                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                        importing = false,
                        importMessage = null,
                        importError = e.message,
                    )
                }
            } catch (e: Exception) {
                _sendState.update {
                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                        importing = false,
                        importMessage = null,
                        importError = e.message ?: "Could not read this file.",
                    )
                }
            }
        }
    }

    fun applySendPastedText(text: String) {
        val current = _sendState.value ?: return
        val clientKey = current.clientKey
        importedJob?.cancel()
        _sendState.update {
            it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                importing = true,
                importMessage = "Reading pasted text…",
                importError = null,
            )
        }
        importedJob = viewModelScope.launch {
            try {
                parseAndApplyForSend(text, null, clientKey, importLabel = "Pasted text parsed. Review before sending.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _sendState.update {
                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                        importing = false,
                        importMessage = null,
                        importError = e.message ?: "Could not parse this text.",
                    )
                }
            }
        }
    }

    private suspend fun parseAndApplyForSend(
        text: String,
        fileName: String?,
        clientKey: String,
        importLabel: String,
        fromOcr: Boolean = false,
    ) {
        val draft = withContext(Dispatchers.Default) {
            NoticePdfParser.parsePersonal(
                text = text,
                fileName = fileName,
                profile = audienceProfile,
                fromOcr = fromOcr,
            )
        }
        _sendState.update { state ->
            state?.takeIf { it.clientKey == clientKey }?.copy(
                importing = false,
                importMessage = importLabel,
                importError = null,
                reviewFlags = draft.reviewFlags,
                title = draft.title.trim(),
                body = draft.body.trim(),
                originalText = draft.originalText.trim().takeIf { it.isNotBlank() },
                intendedAudience = draft.intendedAudience.trim(),
                extractedAudience = draft.intendedAudience.trim(),
                deadlineIso = draft.deadlineIso,
                selectedLabel = null,
                sendToAll = false,
                // New source content gets a fresh idempotency key.
                clientKey = UUID.randomUUID().toString(),
                sending = false,
                sendError = null,
                hasDraft = true,
                reminderOffsets = emptyList(),
                deadlineClearedReason = null,
            )
        }
    }

    /** "Create notice" in the Send popup: keeps the draft in the popup (not local inbox). */
    fun createSendManual(
        title: String,
        body: String,
        audience: String,
        deadlineIso: String?,
    ) {
        val current = _sendState.value ?: return
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isBlank() || cleanBody.isBlank()) return
        _sendState.value = current.copy(
            title = cleanTitle,
            body = cleanBody,
            originalText = null,
            intendedAudience = audience.trim(),
            extractedAudience = audience.trim(),
            deadlineIso = deadlineIso?.let { NoticeDateHelper.normalizeToIsoUtc(it) },
            selectedLabel = null,
            sendToAll = false,
            clientKey = UUID.randomUUID().toString(),
            sendError = null,
            importError = null,
            importMessage = null,
            reviewFlags = emptyList(),
            hasDraft = true,
            reminderOffsets = emptyList(),
            deadlineClearedReason = null,
        )
    }

    /** Edit an existing preview draft; keeps the same retry key and original text. */
    fun updateSendDraft(
        title: String,
        body: String,
        audience: String,
        deadlineIso: String?,
    ) {
        val current = _sendState.value ?: return
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isBlank() || cleanBody.isBlank()) return
        val normalizedDeadline = deadlineIso?.let { NoticeDateHelper.normalizeToIsoUtc(it) }
        val nextOffsets = if (normalizedDeadline == null) emptyList() else current.reminderOffsets
        val clearedReason = when {
            normalizedDeadline != null -> null
            current.reminderOffsets.isNotEmpty() ->
                "Deadline cleared — reminder times were removed. Add a deadline to set reminders again."
            current.deadlineIso != null ->
                "Deadline cleared — add a deadline to set reminder times."
            else -> current.deadlineClearedReason
        }
        _sendState.value = current.copy(
            title = cleanTitle,
            body = cleanBody,
            intendedAudience = audience.trim(),
            extractedAudience = audience.trim(),
            deadlineIso = normalizedDeadline,
            selectedLabel = null,
            sendToAll = false,
            sendError = null,
            importError = null,
            reminderOffsets = nextOffsets,
            deadlineClearedReason = clearedReason,
        )
    }

    /** Toggle one of the quick 30 min / 1 hour admin reminder choices. */
    fun toggleSendReminderOffset(minutes: Long) {
        if (minutes <= 0) return
        _sendState.update { state ->
            val s = state ?: return@update null
            if (s.deadlineIso == null) return@update s
            val next = if (s.reminderOffsets.contains(minutes)) {
                s.reminderOffsets - minutes
            } else {
                (s.reminderOffsets + minutes).distinct().sorted()
            }
            s.copy(reminderOffsets = next, sendError = null)
        }
    }

    /** Adds a positive custom admin offset; rejects duplicates and missing deadline. */
    fun addSendReminderOffset(minutes: Long): Boolean {
        if (minutes <= 0) return false
        val state = _sendState.value ?: return false
        if (state.deadlineIso == null) return false
        if (state.reminderOffsets.contains(minutes)) return false
        _sendState.update {
            it?.takeIf { s -> s.clientKey == state.clientKey }?.let { s ->
                s.copy(
                    reminderOffsets = (s.reminderOffsets + minutes).distinct().sorted(),
                    sendError = null,
                )
            }
        }
        return true
    }

    fun removeSendReminderOffset(minutes: Long) {
        _sendState.update {
            it?.copy(
                reminderOffsets = it.reminderOffsets.filterNot { value -> value == minutes },
                sendError = null,
            )
        }
    }

    fun selectSendLabel(label: String?) {
        _sendState.update { state ->
            val s = state ?: return@update null
            val canonical = label?.let { chosen ->
                s.labels.firstOrNull { it.label.equals(chosen, ignoreCase = true) }?.label
            }
            s.copy(
                selectedLabel = canonical,
                sendToAll = if (canonical != null) false else s.sendToAll,
                sendError = null,
            )
        }
    }

    fun setSendToAll(enabled: Boolean) {
        _sendState.update { it?.copy(sendToAll = enabled, sendError = null) }
    }

    fun sendNotice() {
        val state = _sendState.value ?: return
        if (state.sending) return
        val preview = state.preview()
        val token = token()
        val userId = sessionStore.userId
        if (token == null || userId.isNullOrBlank()) {
            _sendState.update { it?.copy(sendError = "Sign in to send a notice.") }
            return
        }
        if (state.title.isBlank() || state.body.isBlank()) {
            _sendState.update { it?.copy(sendError = "Title and summary are required.") }
            return
        }
        if (!state.sendToAll && preview.effectiveLabel == null) {
            _sendState.update {
                it?.copy(sendError = "Select an audience label before sending.")
            }
            return
        }
        if (!state.sendToAll && preview.recipientCount <= 0) {
            _sendState.update {
                it?.copy(sendError = "No group members have that audience label.")
            }
            return
        }
        if (state.sendToAll && state.members.isEmpty()) {
            _sendState.update { it?.copy(sendError = "This group has no members.") }
            return
        }
        val request = GroupNoticeRequest(
            clientKey = state.clientKey,
            title = state.title.trim(),
            body = state.body.trim(),
            originalText = state.originalText?.trim()?.takeIf { it.isNotBlank() },
            intendedAudience = if (state.sendToAll) {
                state.intendedAudience.trim().ifBlank { "All group members" }
            } else {
                preview.effectiveLabel!!
            },
            audienceLabel = if (state.sendToAll) null else preview.effectiveLabel,
            deadline = state.deadlineIso?.let { NoticeDateHelper.normalizeToIsoUtc(it) },
            sendToAll = state.sendToAll,
            reminderOffsets = state.deadlineIso
                ?.let { NoticeDateHelper.normalizeToIsoUtc(it) }
                ?.let { normalizeReminderOffsetMinutes(state.reminderOffsets) }
                .orEmpty(),
        )
        val clientKey = state.clientKey
        _sendState.update { it?.copy(sending = true, sendError = null) }
        viewModelScope.launch {
            when (val result = groupsRepository.sendNotice(token, state.groupId, request)) {
                is GroupsApiResult.Failure -> _sendState.update {
                    it?.takeIf { s -> s.clientKey == clientKey }?.copy(
                        sending = false,
                        sendError = result.message,
                    )
                }
                is GroupsApiResult.Success -> {
                    val recipients = result.value.recipientCount
                    _message.value = if (result.value.idempotent) {
                        "Sent already confirmed ($recipients recipient${if (recipients == 1) "" else "s"})."
                    } else {
                        "Sent to $recipients recipient${if (recipients == 1) "" else "s"}."
                    }
                    _sendState.update {
                        if (it?.clientKey == clientKey) null else it
                    }
                    refreshGroups()
                    // Pull our own copy if this account is also an eligible recipient.
                    try {
                        noticeSyncer.sync()
                    } catch (_: Exception) {
                        // Inbox sync is retried by foreground/periodic sync.
                    }
                }
            }
        }
    }

    private class ImportException(override val message: String) : Exception(message)
}
