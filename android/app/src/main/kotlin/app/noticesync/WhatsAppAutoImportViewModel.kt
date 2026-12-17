package app.noticesync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.SessionStore
import app.noticesync.data.WhatsAppChat
import app.noticesync.data.WhatsAppRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Account-scoped state for Settings → WhatsApp Auto-import. Master switch and
 * per-chat toggles are persisted in Room; all chats start OFF.
 */
class WhatsAppAutoImportViewModel(
    application: Application,
    private val repository: WhatsAppRepository,
    private val sessionStore: SessionStore,
) : AndroidViewModel(application) {

    private val _userId = MutableStateFlow<String?>(null)
    val userId: StateFlow<String?> = _userId.asStateFlow()

    /** Null while loading for the current account. */
    private val _masterEnabled = MutableStateFlow<Boolean?>(null)
    val masterEnabled: StateFlow<Boolean?> = _masterEnabled.asStateFlow()

    private val _chats = MutableStateFlow<List<WhatsAppChat>>(emptyList())
    val chats: StateFlow<List<WhatsAppChat>> = _chats.asStateFlow()

    private var settingsJob: Job? = null
    private var chatsJob: Job? = null
    private val mutationMutex = Mutex()

    init {
        refreshUser()
    }

    fun refreshUser() {
        val current = sessionStore.userId?.takeIf { it.isNotBlank() }
        if (current == _userId.value) return
        _userId.value = current
        settingsJob?.cancel()
        chatsJob?.cancel()
        if (current == null) {
            _masterEnabled.value = null
            _chats.value = emptyList()
            return
        }
        _masterEnabled.value = null
        _chats.value = emptyList()
        settingsJob = viewModelScope.launch {
            repository.observeSettings(current).collect { settings ->
                if (_userId.value == current) {
                    _masterEnabled.value = settings.autoImportEnabled
                }
            }
        }
        chatsJob = viewModelScope.launch {
            repository.observeChats(current).collect { chats ->
                if (_userId.value == current) {
                    _chats.value = chats
                }
            }
        }
    }

    private val scanMutex = Mutex()

    suspend fun refreshNotifications(): String {
        val userId = _userId.value ?: return "Sign in to refresh WhatsApp."
        return scanMutex.withLock {
            try {
                WhatsAppNotificationListener.refresh(getApplication(), userId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "Could not refresh WhatsApp. Check notification access and retry."
            }
        }
    }

    fun setAutoImportEnabled(enabled: Boolean) {
        val userId = _userId.value ?: return
        viewModelScope.launch {
            mutationMutex.withLock {
                if (_userId.value == userId) {
                    repository.setAutoImportEnabled(userId, enabled)
                }
            }
            if (enabled && _userId.value == userId) refreshNotifications()
        }
    }

    fun setChatEnabled(chatKey: String, enabled: Boolean) {
        val userId = _userId.value ?: return
        viewModelScope.launch {
            mutationMutex.withLock {
                if (_userId.value == userId) {
                    repository.setChatEnabled(userId, chatKey, enabled)
                }
            }
            if (enabled && _userId.value == userId) refreshNotifications()
        }
    }
}
