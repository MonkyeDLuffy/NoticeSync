package app.noticesync

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.AudienceMatcher
import app.noticesync.data.AudienceProfile
import app.noticesync.data.NoticePdfParser
import app.noticesync.data.NoticeRelevance
import app.noticesync.data.OcrRepository
import app.noticesync.data.PageSource
import app.noticesync.data.PdfRepository
import app.noticesync.data.PersonalNotice
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.PersonalNoticeSource
import app.noticesync.data.ReviewDecision
import app.noticesync.data.ReminderRepository
import app.noticesync.data.Profile
import app.noticesync.data.SessionStore
import app.noticesync.data.TextContentRepository
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** User-visible status for an import into the personal inbox. */
sealed class InboxImportState {
    object Idle : InboxImportState()
    /** An import is in progress: [progress] is 0..1, [message] is user-facing. */
    data class Importing(val progress: Float, val message: String) : InboxImportState()
    data class Imported(
        val notice: PersonalNotice,
        val reviewFlags: List<String>,
    ) : InboxImportState()
    /** OCR is required but could not be run (kept for compatibility). */
    object OcrNeeded : InboxImportState()
    data class Failed(val message: String) : InboxImportState()
    object Cancelled : InboxImportState()
}

/**
 * Personal-inbox state. Imports are parsed and stored entirely on-device in
 * Room, scoped by the signed-in user id. This ViewModel never publishes to the
 * shared notices endpoint.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonalInboxViewModel(
    application: Application,
    private val pdfRepository: PdfRepository,
    private val ocrRepository: OcrRepository,
    private val textRepository: TextContentRepository,
    private val personalNoticeRepository: PersonalNoticeRepository,
    private val reminderRepository: ReminderRepository,
    private val groupNoticeSyncer: GroupNoticeSyncer,
    private val sessionStore: SessionStore,
) : AndroidViewModel(application) {

    private val _userId = MutableStateFlow(sessionStore.userId)
    val userId: StateFlow<String?> = _userId.asStateFlow()

    private var audienceProfile: AudienceProfile? = null
    private var importJob: Job? = null
    /** Cooperative cancellation flag for the in-flight import. */
    private var importCancelled = false

    private val _importState = MutableStateFlow<InboxImportState>(InboxImportState.Idle)
    val importState: StateFlow<InboxImportState> = _importState.asStateFlow()

    val notices: StateFlow<List<PersonalNotice>?> = _userId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) {
                flowOf(emptyList())
            } else {
                personalNoticeRepository.observe(id)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    init {
        refreshUser()
    }

    // Both reminder and group alerts are posted after the local row is saved.
    // A resumed StateFlow can still replay the list from before that write.
    suspend fun hasNotice(id: String): Boolean {
        refreshUser()
        val userId = _userId.value ?: return false
        return personalNoticeRepository.contains(userId, id)
    }

    /** Picks up the signed-in user after session restore/login/logout. */
    fun refreshUser() {
        val current = sessionStore.userId?.takeIf { it.isNotBlank() }
        if (current != _userId.value) {
            importJob?.cancel()
            importJob = null
            importCancelled = false
            audienceProfile = null
            _userId.value = current
            _importState.value = InboxImportState.Idle
        }
    }

    /**
     * Pulls recipient-only group notices from the Worker into the local Room
     * inbox (idempotent) and returns a short status message for the snackbar.
     */
    suspend fun syncGroupNotices(): String {
        refreshUser()
        val outcome = withContext(Dispatchers.IO) { groupNoticeSyncer.sync() }
        return groupNoticeSyncer.statusMessage(outcome)
    }

    /** Cancels the in-flight import, if any. Safe to call when idle. */
    fun cancelImport() {
        importCancelled = true
        importJob?.cancel()
        importJob = null
        _importState.value = InboxImportState.Cancelled
    }

    /**
     * Updates the local relevance context. Called whenever GET /me returns a
     * profile (including after a profile edit); every local notice is
     * re-evaluated against the new class identity.
     */
    fun useProfile(profile: Profile?) {
        refreshUser()
        val currentUser = _userId.value
        if (profile == null) {
            audienceProfile = null
            return
        }
        // Ignore a stale/persisted profile that belongs to a different account.
        if (currentUser.isNullOrBlank() || profile.id != currentUser) return
        val next = AudienceProfile.from(profile)
        if (next != audienceProfile) {
            audienceProfile = next
            viewModelScope.launch {
                personalNoticeRepository.recalculateForProfile(currentUser, next)
            }
        }
    }

    /** Imports a picked/shared PDF content URI. Extracts selectable text page by
     * page and OCRs only pages without usable text, then saves to the inbox. */
    fun importPdf(uri: Uri, fileName: String? = null) {
        refreshUser()
        val currentUser = _userId.value
        if (currentUser.isNullOrBlank()) {
            _importState.value = InboxImportState.Failed("Sign in to import this PDF.")
            return
        }
        importCancelled = false
        importJob?.cancel()
        _importState.value = InboxImportState.Importing(0f, "Reading PDF…")
        importJob = viewModelScope.launch {
            val result = pdfRepository.extractTextWithOcr(
                uri = uri,
                ocrRepository = ocrRepository,
                onProgress = { pageIndex, totalPages ->
                    _importState.value = InboxImportState.Importing(
                        pageIndex.toFloat() / totalPages,
                        "Page $pageIndex of $totalPages",
                    )
                },
                isCancelled = { importCancelled },
            )
            if (importCancelled) {
                _importState.value = InboxImportState.Cancelled
                return@launch
            }
            when {
                result.error != null -> {
                    _importState.value = InboxImportState.Failed(result.error)
                }
                result.fullText.isNullOrBlank() -> {
                    _importState.value = InboxImportState.Failed(
                        "No readable text was found in this PDF. Make sure it is a scan or image " +
                            "with legible text, or choose a different file.",
                    )
                }
                else -> {
                    saveImportedText(
                        text = result.fullText!!,
                        source = PersonalNoticeSource.PDF,
                        sourceName = fileName,
                        parseFileName = fileName,
                        fromOcr = result.pageSources.any { it.source == PageSource.OCR },
                    )
                }
            }
        }
    }

    /** Imports a picked/shared image (PNG/JPEG screenshot or photo) and OCRs it. */
    fun importImage(uri: Uri, fileName: String? = null) {
        refreshUser()
        val currentUser = _userId.value
        if (currentUser.isNullOrBlank()) {
            _importState.value = InboxImportState.Failed("Sign in to import this image.")
            return
        }
        importCancelled = false
        importJob?.cancel()
        _importState.value = InboxImportState.Importing(0f, "Reading image…")
        importJob = viewModelScope.launch {
            val result = ocrRepository.recognizeUri(uri)
            if (importCancelled) {
                _importState.value = InboxImportState.Cancelled
                return@launch
            }
            when {
                result.error != null -> {
                    _importState.value = InboxImportState.Failed(result.error)
                }
                result.text.isNullOrBlank() -> {
                    _importState.value = InboxImportState.Failed(
                        "No readable text was found in this image. Make sure the text is legible, " +
                            "or choose a different image.",
                    )
                }
                else -> {
                    saveImportedText(
                        text = result.text!!,
                        source = PersonalNoticeSource.PDF,
                        sourceName = fileName,
                        parseFileName = fileName,
                        fromOcr = true,
                    )
                }
            }
        }
    }

    /** Imports pasted/shared plain text. */
    fun importText(text: String, sourceName: String? = null) {
        refreshUser()
        if (_userId.value.isNullOrBlank()) {
            _importState.value = InboxImportState.Failed("Sign in to import this text.")
            return
        }
        if (text.isBlank()) {
            _importState.value = InboxImportState.Failed("There is no text to import.")
            return
        }
        importCancelled = false
        importJob?.cancel()
        _importState.value = InboxImportState.Importing(1f, "Saving…")
        importJob = viewModelScope.launch {
            saveImportedText(
                text = text,
                source = PersonalNoticeSource.TEXT,
                sourceName = sourceName,
                parseFileName = null,
            )
        }
    }

    /**
     * Imports a content URI by MIME type / file-name hint. Used by the file
     * picker, share targets, and drag-and-drop. Accepts PDF, text, and image
     * (PNG/JPEG) files.
     */
    fun importContentUri(uri: Uri, fileName: String? = null) {
        refreshUser()
        if (_userId.value.isNullOrBlank()) {
            _importState.value = InboxImportState.Failed("Sign in to import this file.")
            return
        }
        val mime = textRepository.mimeType(uri)
        val name = fileName ?: textRepository.displayName(uri)
        when {
            mime?.startsWith("application/pdf") == true ||
                name?.endsWith(".pdf", ignoreCase = true) == true -> importPdf(uri, name)
            mime?.startsWith("image/") == true ||
                name?.endsWith(".png", ignoreCase = true) == true ||
                name?.endsWith(".jpg", ignoreCase = true) == true ||
                name?.endsWith(".jpeg", ignoreCase = true) == true -> importImage(uri, name)
            mime?.startsWith("text/") == true ||
                name?.endsWith(".txt", ignoreCase = true) == true ||
                name?.endsWith(".md", ignoreCase = true) == true -> readTextUri(uri, name)
            else -> importPdf(uri, name)
        }
    }

    private fun readTextUri(uri: Uri, name: String?) {
        importJob?.cancel()
        importCancelled = false
        _importState.value = InboxImportState.Importing(0f, "Reading file…")
        importJob = viewModelScope.launch {
            val result = textRepository.readText(uri)
            if (result.error != null || result.text.isNullOrBlank()) {
                _importState.value = InboxImportState.Failed(
                    result.error ?: "The selected text file is empty.",
                )
            } else {
                saveImportedText(
                    text = result.text,
                    source = PersonalNoticeSource.TEXT,
                    sourceName = result.displayName ?: name,
                    parseFileName = null,
                )
            }
        }
    }

    private suspend fun saveImportedText(
        text: String,
        source: PersonalNoticeSource,
        sourceName: String?,
        parseFileName: String?,
        fromOcr: Boolean = false,
    ) {
        val currentUser = _userId.value ?: return
        val now = System.currentTimeMillis()
        val draft = withContext(Dispatchers.Default) {
            NoticePdfParser.parsePersonal(
                text = text,
                fileName = parseFileName,
                profile = audienceProfile,
                fromOcr = fromOcr,
            )
        }
        if (draft.body.isBlank()) {
            _importState.value = InboxImportState.Failed("No notice text was found.")
            return
        }
        val notice = PersonalNotice(
            id = UUID.randomUUID().toString(),
            userId = currentUser,
            title = draft.title.trim().ifBlank { "Notice" },
            body = draft.summary.trim(),
            originalText = draft.originalText.trim().takeIf { it.isNotBlank() },
            intendedAudience = draft.intendedAudience.trim(),
            deadlineIso = draft.deadlineIso,
            relevance = if (draft.summary.isBlank() || draft.requiresReview) {
                NoticeRelevance.NEEDS_REVIEW
            } else {
                draft.relevance
            },
            reviewDecision = ReviewDecision.NONE,
            source = source,
            sourceName = sourceName,
            createdAt = now,
            updatedAt = now,
            reviewFlags = draft.reviewFlags,
        )
        personalNoticeRepository.save(notice)
        viewModelScope.launch {
            reminderRepository.scheduleNoticeReminders(notice)
        }
        _importState.value = InboxImportState.Imported(notice, draft.reviewFlags)
    }

    /** Regenerates the short body for an existing imported notice from its saved original text. */
    fun regenerateBody(notice: PersonalNotice): Boolean {
        val original = notice.originalText ?: return false
        val summary = NoticePdfParser.summarizePersonal(original.trim(), notice.title)
        if (summary.isBlank()) return false
        val updated = notice.copy(
            body = summary.trim(),
            updatedAt = System.currentTimeMillis(),
        )
        viewModelScope.launch { personalNoticeRepository.save(updated) }
        return true
    }

    fun createNotice(
        title: String,
        body: String,
        intendedAudience: String,
        deadlineText: String,
    ): Boolean {
        refreshUser()
        val currentUser = _userId.value ?: return false
        if (title.isBlank() || body.isBlank()) return false
        if (deadlineText.isNotBlank() && normalizedDeadlineOrNull(deadlineText) == null) return false
        val deadline = normalizedDeadlineOrNull(deadlineText)
        val now = System.currentTimeMillis()
        val notice = PersonalNotice(
            id = UUID.randomUUID().toString(),
            userId = currentUser,
            title = title.trim(),
            body = body.trim(),
            originalText = null,
            intendedAudience = intendedAudience.trim(),
            deadlineIso = deadline,
            relevance = AudienceMatcher.evaluate(intendedAudience, audienceProfile).relevance,
            reviewDecision = ReviewDecision.NONE,
            source = PersonalNoticeSource.MANUAL,
            sourceName = null,
            createdAt = now,
            updatedAt = now,
        )
        viewModelScope.launch { personalNoticeRepository.save(notice) }
        viewModelScope.launch {
            reminderRepository.scheduleNoticeReminders(notice)
        }
        return true
    }

    fun updateNotice(
        notice: PersonalNotice,
        title: String,
        body: String,
        intendedAudience: String,
        deadlineText: String,
    ): Boolean {
        if (title.isBlank() || body.isBlank()) return false
        if (deadlineText.isNotBlank() && normalizedDeadlineOrNull(deadlineText) == null) return false
        val deadline = normalizedDeadlineOrNull(deadlineText)
        val relevance = when (notice.reviewDecision) {
            ReviewDecision.NONE -> AudienceMatcher.evaluate(intendedAudience, audienceProfile).relevance
            ReviewDecision.FOR_ME -> NoticeRelevance.FOR_YOU
            ReviewDecision.NOT_FOR_ME -> NoticeRelevance.NOT_YOURS
        }
        val updated = notice.copy(
            title = title.trim(),
            body = body.trim(),
            intendedAudience = intendedAudience.trim(),
            deadlineIso = deadline,
            relevance = relevance,
            reviewFlags = emptyList(),
            updatedAt = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            personalNoticeRepository.save(updated)
            reminderRepository.scheduleNoticeReminders(updated)
        }
        return true
    }

    /** Confirms the user's review decision for a notice and re-schedules reminders. */
    fun confirmReviewDecision(notice: PersonalNotice, decision: ReviewDecision) {
        refreshUser()
        val currentUser = _userId.value ?: return
        val updated = notice.copy(
            reviewDecision = decision,
            relevance = when (decision) {
                ReviewDecision.FOR_ME -> NoticeRelevance.FOR_YOU
                ReviewDecision.NOT_FOR_ME -> NoticeRelevance.NOT_YOURS
                ReviewDecision.NONE -> notice.relevance
            },
            reviewFlags = emptyList(),
            updatedAt = System.currentTimeMillis(),
        )
        if (notice.userId != currentUser) return
        viewModelScope.launch {
            personalNoticeRepository.save(updated)
            if (decision == ReviewDecision.NOT_FOR_ME) {
                reminderRepository.cancelNoticeReminders(currentUser, notice.id)
                reminderRepository.deleteInboxEntryForNotice(currentUser, notice.id)
            } else {
                reminderRepository.scheduleNoticeReminders(updated)
            }
        }
    }

    fun deleteNotice(notice: PersonalNotice) {
        viewModelScope.launch {
            personalNoticeRepository.delete(notice)
            reminderRepository.reconcile(notice.userId)
            reminderRepository.deleteInboxEntryForNotice(notice.userId, notice.id)
        }
    }

    fun restoreNotice(notice: PersonalNotice) {
        viewModelScope.launch {
            personalNoticeRepository.restore(notice)
            reminderRepository.reconcile(notice.userId)
        }
    }

    fun dismissImportState() {
        if (_importState.value !is InboxImportState.Importing) {
            _importState.value = InboxImportState.Idle
        }
    }

    private fun normalizedDeadlineOrNull(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        return NoticeDateHelper.normalizeToIsoUtc(trimmed)
    }
}
