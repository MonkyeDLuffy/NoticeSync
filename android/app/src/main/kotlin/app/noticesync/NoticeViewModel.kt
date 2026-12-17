package app.noticesync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import app.noticesync.data.Notice
import app.noticesync.data.NoticeRepository
import app.noticesync.data.NoticeRequest
import app.noticesync.data.NoticeResult
import app.noticesync.data.SessionStore
import kotlinx.coroutines.launch

sealed class NoticeUiState {
    object Loading : NoticeUiState()
    data class Loaded(val notices: List<Notice>) : NoticeUiState()
    object Empty : NoticeUiState()
    data class Error(val message: String) : NoticeUiState()
}

sealed class NoticeActionState {
    object Idle : NoticeActionState()
    object Saving : NoticeActionState()
    data class Success(val notice: Notice) : NoticeActionState()
    data class Failure(val message: String) : NoticeActionState()
}

class NoticeViewModel(
    application: Application,
    private val noticeRepository: NoticeRepository,
    private val sessionStore: SessionStore,
) : AndroidViewModel(application) {

    private val _ui = MutableLiveData<NoticeUiState>(NoticeUiState.Loading)
    val ui: LiveData<NoticeUiState> = _ui

    private val _action = MutableLiveData<NoticeActionState>(NoticeActionState.Idle)
    val action: LiveData<NoticeActionState> = _action

    fun loadNotices() {
        val token = sessionStore.accessToken ?: return
        viewModelScope.launch {
            _ui.value = NoticeUiState.Loading
            val outcome = noticeRepository.getNotices(token)
            when (outcome) {
                is NoticeResult.Found -> {
                    _ui.value = if (outcome.notices.isEmpty()) {
                        NoticeUiState.Empty
                    } else {
                        NoticeUiState.Loaded(outcome.notices)
                    }
                }
                is NoticeResult.Unauthorized -> _ui.value = NoticeUiState.Error("unauthenticated")
                is NoticeResult.Error -> _ui.value = NoticeUiState.Error(outcome.message)
                else -> _ui.value = NoticeUiState.Error("unexpected response")
            }
        }
    }

    fun publishNotice(
        title: String,
        body: String,
        classId: String,
        audience: String?,
        sectionId: String?,
        deadline: String?,
    ) {
        val token = sessionStore.accessToken ?: return
        _action.value = NoticeActionState.Saving
        viewModelScope.launch {
            val outcome = noticeRepository.publishNotice(
                token,
                NoticeRequest(
                    title = title,
                    body = body,
                    classId = classId,
                    audience = audience,
                    sectionId = sectionId,
                    deadline = deadline,
                ),
            )
            _action.value = when (outcome) {
                is NoticeResult.Published -> {
                    loadNotices()
                    NoticeActionState.Success(outcome.notice ?: throw IllegalStateException("missing notice"))
                }
                is NoticeResult.Forbidden -> NoticeActionState.Failure("You are not authorized to publish notices.")
                is NoticeResult.Unauthorized -> NoticeActionState.Failure("unauthenticated")
                is NoticeResult.Error -> NoticeActionState.Failure(outcome.message)
                else -> NoticeActionState.Failure("unexpected response")
            }
        }
    }

    fun editNotice(
        noticeId: String,
        title: String,
        body: String,
        classId: String,
        audience: String?,
        sectionId: String?,
        deadline: String?,
    ) {
        val token = sessionStore.accessToken ?: return
        _action.value = NoticeActionState.Saving
        viewModelScope.launch {
            val outcome = noticeRepository.editNotice(
                token,
                noticeId,
                NoticeRequest(
                    title = title,
                    body = body,
                    classId = classId,
                    audience = audience,
                    sectionId = sectionId,
                    deadline = deadline,
                ),
            )
            _action.value = when (outcome) {
                is NoticeResult.Updated -> {
                    NoticeActionState.Success(outcome.notice ?: throw IllegalStateException("missing notice"))
                }
                is NoticeResult.Forbidden -> NoticeActionState.Failure("You are not authorized to edit this notice.")
                is NoticeResult.NotFound -> NoticeActionState.Failure("notice not found")
                is NoticeResult.Unauthorized -> NoticeActionState.Failure("unauthenticated")
                is NoticeResult.Error -> NoticeActionState.Failure(outcome.message)
                else -> NoticeActionState.Failure("unexpected response")
            }
        }
    }

    fun clearAction() {
        _action.value = NoticeActionState.Idle
    }

    fun retry() {
        loadNotices()
    }
}
