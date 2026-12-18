package app.noticesync

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.GroupsApiResult
import app.noticesync.data.AudienceProfile
import app.noticesync.data.GroupAudienceResolver
import app.noticesync.data.GroupDetail
import app.noticesync.data.GroupLabel
import app.noticesync.data.GroupMember
import app.noticesync.data.GroupNoticeRequest
import app.noticesync.data.GroupSummary
import app.noticesync.data.GroupsRepository
import app.noticesync.data.NoticePdfParser
import app.noticesync.data.OcrRepository
import app.noticesync.data.PdfRepository
import app.noticesync.data.Profile
import app.noticesync.data.SessionStore
import app.noticesync.data.TextContentRepository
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
)

data class GroupSendPreview(
    val resolution: GroupAudienceResolver.Resolution,
    val effectiveLabel: String?,
    val recipientCount: Int,
    val canSend: Boolean,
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

    private var importedJob: Job? = null

    fun useProfile(profile: Profile?) {
        audienceProfile = profile?.let { AudienceProfile.from(it) }
    }

    fun clear() {
        importedJob?.cancel()
        importedJob = null
        audienceProfile = null
        _groups.value = null
        _groupsError.value = null
        _manageGroup.value = null
        _manageError.value = null
        _sendState.value = null
    }

    fun clearMessage() {
        _message.value = null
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

    fun loadManageGroup(groupId: String) {
        val token = token() ?: run {
            _manageError.value = "Sign in to manage this group."
            return
        }
        _manageGroup.value = null
        _manageError.value = null
        _manageLoading.value = true
        viewModelScope.launch {
            when (val result = groupsRepository.getGroup(token, groupId)) {
                is GroupsApiResult.Failure -> _manageError.value = result.message
                is GroupsApiResult.Success -> _manageGroup.value = result.value
            }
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
                        result.fullText?.takeIf { it.isNotBlank() }
                            ?: throw ImportException("No readable text was found in this PDF.")
                    }
                    mime?.startsWith("image/") == true ||
                        name?.endsWith(".png", ignoreCase = true) == true ||
                        name?.endsWith(".jpg", ignoreCase = true) == true ||
                        name?.endsWith(".jpeg", ignoreCase = true) == true -> {
                        val result = ocrRepository.recognizeUri(uri)
                        if (result.error != null) throw ImportException(result.error)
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
                        result.fullText?.takeIf { it.isNotBlank() }
                            ?: throw ImportException("No readable text was found in this file.")
                    }
                }
                parseAndApplyForSend(text, name, clientKey, importLabel = "Imported. Review before sending.")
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
    ) {
        val draft = withContext(Dispatchers.Default) {
            NoticePdfParser.parsePersonal(
                text = text,
                fileName = fileName,
                profile = audienceProfile,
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
        _sendState.value = current.copy(
            title = cleanTitle,
            body = cleanBody,
            intendedAudience = audience.trim(),
            extractedAudience = audience.trim(),
            deadlineIso = deadlineIso?.let { NoticeDateHelper.normalizeToIsoUtc(it) },
            selectedLabel = null,
            sendToAll = false,
            sendError = null,
            importError = null,
        )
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
