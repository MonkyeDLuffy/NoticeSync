package app.noticesync

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.Notice
import app.noticesync.data.NoticePdfParser
import app.noticesync.data.NoticeRepository
import app.noticesync.data.NoticeRequest
import app.noticesync.data.NoticeResult
import app.noticesync.data.PdfExtractionResult
import app.noticesync.data.PdfRepository
import app.noticesync.data.PublishTarget
import app.noticesync.data.SessionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Extraction / review state for the PDF import screen. */
sealed class PdfImportStatus {
    object Idle : PdfImportStatus()
    object Extracting : PdfImportStatus()
    object Ready : PdfImportStatus()
    object ImageOnly : PdfImportStatus()
    data class Failed(val message: String) : PdfImportStatus()
}

/**
 * Holds the PDF-import flow state:
 *   1. the user picks a PDF or shares one to NoticeSync (content URI)
 *   2. selectable text is extracted on-device and used to prefill an editable draft
 *   3. the user reviews / fixes flagged fields and chooses a permitted target
 *   4. the user explicitly publishes through the existing Phase 2 endpoint
 *
 * Nothing is auto-published. The PDF content URI is streamed directly (no
 * temporary file is written), so there is no PDF copy left behind.
 */
class PdfImportViewModel(
    application: Application,
    private val pdfRepository: PdfRepository,
    private val noticeRepository: NoticeRepository,
    private val sessionStore: SessionStore,
    initialPublishTargets: List<PublishTarget>,
) : AndroidViewModel(application) {

    private val _publishTargets = MutableStateFlow(initialPublishTargets)
    val publishTargets: StateFlow<List<PublishTarget>> = _publishTargets.asStateFlow()

    private val _status = MutableStateFlow<PdfImportStatus>(PdfImportStatus.Idle)
    val status: StateFlow<PdfImportStatus> = _status.asStateFlow()

    private val _selectedUri = MutableStateFlow<Uri?>(null)
    val selectedUri: StateFlow<Uri?> = _selectedUri.asStateFlow()

    private val _fileName = MutableStateFlow<String?>(null)
    val fileName: StateFlow<String?> = _fileName.asStateFlow()

    private val _extraction = MutableStateFlow<PdfExtractionResult?>(null)
    val extraction: StateFlow<PdfExtractionResult?> = _extraction.asStateFlow()

    /** Editable draft fields, prefilled from the extracted text where clear. */
    private val _draftTitle = MutableStateFlow("")
    val draftTitle: StateFlow<String> = _draftTitle.asStateFlow()

    private val _draftBody = MutableStateFlow("")
    val draftBody: StateFlow<String> = _draftBody.asStateFlow()

    private val _draftDeadline = MutableStateFlow("")
    val draftDeadline: StateFlow<String> = _draftDeadline.asStateFlow()

    private val _draftClassId = MutableStateFlow("")
    val draftClassId: StateFlow<String> = _draftClassId.asStateFlow()

    private val _draftSectionId = MutableStateFlow<String?>(null)
    val draftSectionId: StateFlow<String?> = _draftSectionId.asStateFlow()

    private val _draftAudience = MutableStateFlow("section")
    val draftAudience: StateFlow<String> = _draftAudience.asStateFlow()

    /** Specific fields / parsed values the rep must check before publishing. */
    private val _reviewFlags = MutableStateFlow<List<String>>(emptyList())
    val reviewFlags: StateFlow<List<String>> = _reviewFlags.asStateFlow()

    private val _canPublish = MutableStateFlow(false)
    val canPublish: StateFlow<Boolean> = _canPublish.asStateFlow()

    sealed class ImportPublishState {
        object Idle : ImportPublishState()
        object Saving : ImportPublishState()
        data class Success(val notice: Notice) : ImportPublishState()
        data class Failure(val message: String) : ImportPublishState()
    }

    private val _publish = MutableStateFlow<ImportPublishState>(ImportPublishState.Idle)
    val publish: StateFlow<ImportPublishState> = _publish.asStateFlow()

    private var extractionJob: Job? = null
    private var parserFlags: List<String> = emptyList()

    init {
        if (initialPublishTargets.isNotEmpty()) {
            applyTarget(initialPublishTargets.first())
        }
    }

    /** Update the permitted publish targets once the caller's profile is known. */
    fun setPublishTargets(targets: List<PublishTarget>) {
        _publishTargets.value = targets
        val currentIsPermitted = targets.any { target ->
            target.classId == _draftClassId.value &&
                (target.sectionId ?: "") == (_draftSectionId.value ?: "")
        }
        if (!currentIsPermitted) {
            val hadNoTarget = _draftClassId.value.isBlank()
            if (targets.isNotEmpty()) {
                applyTarget(targets.first())
                if (hadNoTarget && _status.value is PdfImportStatus.Ready) {
                    parserFlags = (parserFlags + "Audience was preselected from your permitted targets. Confirm it.")
                        .distinct()
                }
            } else {
                _draftClassId.value = ""
                _draftSectionId.value = null
            }
        }
        refreshReview()
    }

    /** Call when the user picks or is shared a PDF. Extracts text and prefills the draft. */
    fun loadPdf(uri: Uri, fileName: String?) {
        extractionJob?.cancel()
        _selectedUri.value = uri
        _fileName.value = fileName
        _status.value = PdfImportStatus.Extracting
        _extraction.value = null
        _publish.value = ImportPublishState.Idle
        _draftTitle.value = ""
        _draftBody.value = ""
        _draftDeadline.value = ""
        parserFlags = emptyList()
        _reviewFlags.value = emptyList()
        _canPublish.value = false

        extractionJob = viewModelScope.launch {
            val result = pdfRepository.extractText(uri)
            _extraction.value = result
            _fileName.value = result.displayName ?: fileName
            when {
                result.error != null -> {
                    _status.value = PdfImportStatus.Failed(result.error)
                    _reviewFlags.value = listOf(result.error)
                }
                result.isImageOnly || result.text.isNullOrBlank() -> {
                    _status.value = PdfImportStatus.ImageOnly
                    _reviewFlags.value = listOf(
                        "OCR is needed for this PDF. No selectable text could be read on-device.",
                    )
                }
                else -> {
                    val draft = NoticePdfParser.parse(
                        text = result.text,
                        fileName = _fileName.value,
                        targets = _publishTargets.value,
                    )
                    _draftTitle.value = draft.title
                    _draftBody.value = draft.body
                    _draftDeadline.value = draft.deadlineIso ?: ""
                    _draftClassId.value = draft.classId
                    _draftSectionId.value = draft.sectionId
                    _draftAudience.value = draft.audience
                    parserFlags = draft.reviewFlags
                    _status.value = PdfImportStatus.Ready
                    refreshReview()
                }
            }
        }
    }

    fun updateTitle(value: String) {
        _draftTitle.value = value
        refreshReview()
    }

    fun updateBody(value: String) {
        _draftBody.value = value
        refreshReview()
    }

    fun updateDeadline(value: String) {
        _draftDeadline.value = value
        refreshReview()
    }

    fun selectAudience(audience: String) {
        val candidates = _publishTargets.value.filter { target ->
            if (audience == "class") {
                target.sectionId.isNullOrBlank()
            } else {
                !target.sectionId.isNullOrBlank()
            }
        }
        _draftAudience.value = audience
        if (candidates.isNotEmpty()) {
            applyTarget(candidates.first())
        } else {
            _draftClassId.value = ""
            _draftSectionId.value = null
        }
        refreshReview()
    }

    fun selectTarget(target: PublishTarget) {
        applyTarget(target)
        refreshReview()
    }

    private fun applyTarget(target: PublishTarget) {
        _draftClassId.value = target.classId
        _draftSectionId.value = target.sectionId?.takeIf { it.isNotBlank() }
        _draftAudience.value = if (_draftSectionId.value == null) "class" else "section"
    }

    /** Publish the reviewed draft through the existing Phase 2 endpoint. Never auto-publishes. */
    fun publishDraft() {
        if (_publish.value is ImportPublishState.Saving) return
        if (_status.value !is PdfImportStatus.Ready) return
        val token = sessionStore.accessToken ?: return
        val deadlineText = _draftDeadline.value.trim()
        val deadline = NoticeDateHelper.normalizeToIsoUtc(deadlineText)
        if (deadlineText.isNotEmpty() && deadline == null) {
            refreshReview()
            return
        }
        if (!_canPublish.value) return

        _publish.value = ImportPublishState.Saving
        _canPublish.value = false
        viewModelScope.launch {
            val outcome = noticeRepository.publishNotice(
                token,
                NoticeRequest(
                    title = _draftTitle.value.trim(),
                    body = _draftBody.value.trim(),
                    classId = _draftClassId.value,
                    audience = _draftAudience.value,
                    sectionId = if (_draftAudience.value == "section") {
                        _draftSectionId.value
                    } else {
                        null
                    },
                    deadline = deadline,
                ),
            )
            _publish.value = when (outcome) {
                is NoticeResult.Published -> {
                    ImportPublishState.Success(
                        outcome.notice ?: throw IllegalStateException("missing notice"),
                    )
                }
                is NoticeResult.Forbidden -> ImportPublishState.Failure(
                    "You are not authorized to publish notices for this class.",
                )
                is NoticeResult.Unauthorized -> ImportPublishState.Failure("Your session expired. Sign in again.")
                is NoticeResult.Error -> ImportPublishState.Failure(outcome.message)
                else -> ImportPublishState.Failure("Unexpected response from the server.")
            }
            refreshReview()
        }
    }

    private fun refreshReview() {
        val flags = parserFlags.toMutableList()
        if (_draftTitle.value.isBlank()) flags += "Title is required."
        if (_draftBody.value.isBlank()) flags += "Body is required."
        if (_draftClassId.value.isBlank()) {
            flags += "Choose a permitted audience before publishing."
        }
        if (_draftAudience.value == "section" && _draftSectionId.value.isNullOrBlank()) {
            flags += "Choose a section before publishing."
        }
        val deadlineText = _draftDeadline.value.trim()
        val deadlineValid = deadlineText.isEmpty() ||
            NoticeDateHelper.normalizeToIsoUtc(deadlineText) != null
        if (!deadlineValid) {
            flags += "Deadline is not a valid date/time. Use YYYY-MM-DD HH:MM or ISO-8601 UTC."
        }

        _reviewFlags.value = flags.distinct()
        _canPublish.value =
            _status.value is PdfImportStatus.Ready &&
            _draftTitle.value.isNotBlank() &&
            _draftBody.value.isNotBlank() &&
            _draftClassId.value.isNotBlank() &&
            (_draftAudience.value != "section" || !_draftSectionId.value.isNullOrBlank()) &&
            deadlineValid &&
            _publish.value !is ImportPublishState.Saving &&
            _publish.value !is ImportPublishState.Success
    }
}
