package app.noticesync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.NotificationInboxEntry
import app.noticesync.data.ReminderOffset
import app.noticesync.data.ReminderRepository
import app.noticesync.data.ReminderSettings
import app.noticesync.data.SessionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * UI state for reminder settings and the notification inbox, scoped to the
 * signed-in account. All storage is local Room; nothing is sent to the Worker.
 */
class ReminderViewModel(
    application: Application,
    private val reminderRepository: ReminderRepository,
    private val sessionStore: SessionStore,
) : AndroidViewModel(application) {

    private val _userId = MutableStateFlow<String?>(null)
    val userId: StateFlow<String?> = _userId.asStateFlow()

    /** Null while the account's stored settings are still loading. */
    private val _settings = MutableStateFlow<ReminderSettings?>(null)
    val settings: StateFlow<ReminderSettings?> = _settings.asStateFlow()

    private val _inbox = MutableStateFlow<List<NotificationInboxEntry>>(emptyList())
    val inbox: StateFlow<List<NotificationInboxEntry>> = _inbox.asStateFlow()

    private val _unreadCount = MutableStateFlow(0)
    val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    /** Serializes settings mutations so an early edit can never race/overwrite. */
    private val mutationMutex = Mutex()
    private var inboxJob: Job? = null

    init {
        refreshUser()
    }

    /** Picks up the signed-in user after session restore/login/logout. */
    fun refreshUser() {
        val current = sessionStore.userId?.takeIf { it.isNotBlank() }
        if (current != _userId.value) {
            _userId.value = current
            inboxJob?.cancel()
            inboxJob = null
            if (current.isNullOrBlank()) {
                _settings.value = null
                _inbox.value = emptyList()
                _unreadCount.value = 0
            } else {
                load(current)
            }
        }
    }

    private fun load(userId: String) {
        // Load stored settings under the same mutex used by edits, and always
        // read the repository (never fall back to defaults for an existing row).
        viewModelScope.launch {
            mutationMutex.withLock {
                if (_userId.value != userId) return@withLock
                val loaded = reminderRepository.getOrDefaultSettings(userId)
                if (_userId.value == userId) _settings.value = loaded
            }
        }
        inboxJob = viewModelScope.launch {
            reminderRepository.observeInbox(userId).collect { entries ->
                if (_userId.value == userId) {
                    _inbox.value = entries
                    _unreadCount.value = entries.count { !it.read }
                }
            }
        }
    }

    fun refreshInbox(userId: String) {
        viewModelScope.launch {
            val entries = reminderRepository.getInbox(userId)
            if (_userId.value == userId) {
                _inbox.value = entries
                _unreadCount.value = entries.count { !it.read }
            }
        }
    }

    /** Current effective settings (defaults only if none loaded yet). */
    fun currentSettings(): ReminderSettings {
        return _settings.value ?: app.noticesync.data.defaultSettings(_userId.value ?: "")
    }

    /**
     * Applies a settings edit to the latest stored record for the account.
     * Reads from Room inside the mutex so an edit made before initial load
     * completes still preserves saved offsets/options.
     */
    private fun mutate(userId: String, transform: (ReminderSettings) -> ReminderSettings) {
        viewModelScope.launch {
            mutationMutex.withLock {
                if (_userId.value != userId) return@withLock
                val stored = reminderRepository.getOrDefaultSettings(userId)
                val next = transform(stored)
                reminderRepository.saveSettings(next)
                if (_userId.value == userId) _settings.value = next
                reminderRepository.reconcile(userId)
            }
        }
    }

    /** Save reminder settings and reconcile schedules for the account. */
    fun saveSettings(settings: ReminderSettings) {
        val userId = _userId.value ?: return
        mutate(userId) { settings.copy(userId = userId) }
    }

    /** Toggle reminders on/off and reconcile. */
    fun setRemindersEnabled(enabled: Boolean) {
        val userId = _userId.value ?: return
        mutate(userId) { it.copy(remindersEnabled = enabled) }
    }

    /** Toggle whether "Needs review" notices are reminded. */
    fun setIncludeNeedsReview(include: Boolean) {
        val userId = _userId.value ?: return
        mutate(userId) { it.copy(includeNeedsReview = include) }
    }

    /** Update a single offset's enabled state. */
    fun setOffsetEnabled(offsetId: Long, enabled: Boolean) {
        val userId = _userId.value ?: return
        mutate(userId) { current ->
            current.copy(
                offsets = current.offsets.map {
                    if (it.id == offsetId) it.copy(enabled = enabled) else it
                },
            )
        }
    }

    /** Add a custom offset (minutes). Rejects non-positive or duplicate values. */
    fun addOffset(minutes: Long): Boolean {
        if (minutes <= 0) return false
        val userId = _userId.value ?: return false
        val snapshot = _settings.value ?: return false
        if (snapshot.offsets.any { it.minutes == minutes }) return false
        mutate(userId) { current ->
            if (current.offsets.any { it.minutes == minutes }) current else {
                val nextId = (current.offsets.maxOfOrNull { it.id } ?: 0) + 1
                current.copy(
                    offsets = current.offsets + ReminderOffset(
                        id = nextId,
                        minutes = minutes,
                        enabled = true,
                    ),
                )
            }
        }
        return true
    }

    /** Remove an offset by id. Keeps at least one offset. */
    fun removeOffset(offsetId: Long): Boolean {
        val userId = _userId.value ?: return false
        val snapshot = _settings.value ?: return false
        if (snapshot.offsets.size <= 1 || snapshot.offsets.none { it.id == offsetId }) return false
        mutate(userId) { current ->
            val remaining = current.offsets.filter { it.id != offsetId }
            if (remaining.isEmpty() || remaining.size == current.offsets.size) current
            else current.copy(offsets = remaining)
        }
        return true
    }

    /** Mark a single inbox entry read and return its notice id for navigation. */
    fun openInboxEntry(entry: NotificationInboxEntry): String? {
        val userId = _userId.value ?: return null
        if (entry.userId != userId) return null
        viewModelScope.launch {
            reminderRepository.markInboxEntryRead(entry.id, userId)
        }
        return entry.noticeId
    }

    /** Marks exactly the inbox entry for a tapped phone notification as read. */
    fun markNoticeReadFromNotification(noticeId: String) {
        val userId = _userId.value
            ?: sessionStore.userId?.takeIf { it.isNotBlank() }
            ?: return
        viewModelScope.launch {
            reminderRepository.markInboxEntryReadForNotice(userId, noticeId)
            if (_userId.value == userId) refreshInbox(userId)
        }
    }

    fun markAllInboxRead() {
        val userId = _userId.value ?: return
        viewModelScope.launch {
            reminderRepository.markAllInboxRead(userId)
        }
    }
}
