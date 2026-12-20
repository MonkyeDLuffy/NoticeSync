package app.noticesync.data

import android.content.Context
import app.noticesync.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Local-only reminder and notification-inbox logic, scoped by signed-in user id.
 *
 * Responsibilities:
 *   - CRUD for reminder settings (enabled toggles, offsets, include Needs review).
 *   - Scheduling/cancelling real AlarmManager alarms alongside Room schedule rows.
 *   - Reconciling pending schedules after deadline/relevance/settings changes,
 *     delete/Undo, sign-out/in, and reboot.
 *   - Managing notification-inbox entries (read/unread, mark all read).
 */
class ReminderRepository(
    context: Context,
    private val dao: ReminderDao,
    private val personalNoticeRepository: PersonalNoticeRepository,
) {
    private val scheduler = ReminderScheduler(context.applicationContext)
    private val mutex = Mutex()

    /** Stored settings for this account, or null if nothing was saved yet. */
    suspend fun getStoredSettings(userId: String): ReminderSettings? =
        dao.getSettings(userId)?.toModel()

    /** Stored settings, falling back to defaults only when no record exists. */
    suspend fun getOrDefaultSettings(userId: String): ReminderSettings =
        getStoredSettings(userId) ?: defaultSettings(userId)

    suspend fun saveSettings(settings: ReminderSettings) = withContext(Dispatchers.Default) {
        dao.upsertSettings(settings.toEntity())
    }

    suspend fun areRemindersEnabled(userId: String): Boolean =
        (getStoredSettings(userId) ?: defaultSettings(userId)).remindersEnabled

    suspend fun shouldIncludeNeedsReview(userId: String): Boolean =
        (getStoredSettings(userId) ?: defaultSettings(userId)).includeNeedsReview

    suspend fun getOffsets(userId: String): List<ReminderOffset> =
        (getStoredSettings(userId) ?: defaultSettings(userId)).offsets

    /** See [ReminderPolicy.futureTriggers]. */
    fun futureTriggers(
        dueIso: String?,
        offsets: List<ReminderOffset>,
        now: Long = System.currentTimeMillis(),
    ): List<ReminderSchedule> = ReminderPolicy.futureTriggers(dueIso, offsets, now)

    /** See [ReminderPolicy.shouldRemind]. */
    fun isEligible(notice: PersonalNotice, settings: ReminderSettings): Boolean =
        ReminderPolicy.shouldRemind(notice, settings)

    /**
     * Schedules reminders for a single notice: always cancels existing alarms
     * and deletes old rows first, then inserts and arms fresh future triggers
     * when the notice is eligible. Safe to call after create/edit/relevance
     * changes.
     */
    suspend fun scheduleNoticeReminders(notice: PersonalNotice) = withContext(Dispatchers.Default) {
        mutex.withLock { scheduleNoticeRemindersLocked(notice) }
    }

    private suspend fun scheduleNoticeRemindersLocked(notice: PersonalNotice) {
        val userId = notice.userId
        clearNoticeSchedulesLocked(userId, notice.id)

        val settings = getOrDefaultSettings(userId)
        if (!isEligible(notice, settings)) return
        val triggers = ReminderPolicy.futureTriggers(
            dueIso = notice.deadlineIso,
            personalOffsets = settings.offsets,
            adminOffsets = notice.adminReminderOffsets,
        )
        if (triggers.isEmpty()) return

        val schedules = triggers.map { trigger ->
            ReminderScheduleEntity(
                id = reminderScheduleId(notice.id, trigger.offsetMinutes),
                userId = userId,
                noticeId = notice.id,
                triggerAt = trigger.triggerAt,
                offsetMinutes = trigger.offsetMinutes,
                fired = false,
            )
        }
        dao.upsertSchedules(schedules)
        for (trigger in triggers) {
            scheduler.schedule(userId, notice.id, trigger.offsetMinutes, trigger.triggerAt)
        }
    }

    private suspend fun clearNoticeSchedulesLocked(userId: String, noticeId: String) {
        val existing = dao.getSchedulesForNotice(userId, noticeId)
        for (schedule in existing) {
            scheduler.cancel(userId, noticeId, schedule.offsetMinutes)
        }
        dao.deleteSchedulesForNotice(userId, noticeId)
    }

    private suspend fun clearAllSchedulesLocked(userId: String) {
        val existing = dao.getAllSchedules(userId)
        for (schedule in existing) {
            scheduler.cancel(userId, schedule.noticeId, schedule.offsetMinutes)
        }
        dao.deleteAllSchedules(userId)
    }

    /** Cancels all pending schedules and alarms for a notice (delete / edit / relevance change). */
    suspend fun cancelNoticeReminders(userId: String, noticeId: String) = withContext(Dispatchers.Default) {
        mutex.withLock { clearNoticeSchedulesLocked(userId, noticeId) }
    }

    /**
     * Cancels all pending alarms/schedules for this account (sign-out or
     * reminders disabled). Inbox history is kept and remains account-scoped.
     */
    suspend fun cancelAllReminders(userId: String) = withContext(Dispatchers.Default) {
        mutex.withLock { clearAllSchedulesLocked(userId) }
    }

    /**
     * Reconciles all schedules for the account: cancels existing alarms, then
     * re-creates schedules for every currently eligible notice. Drops schedules
     * for deleted notices, Not yours / Not for me, removed deadlines, removed
     * offsets, or reminders turned off.
     */
    suspend fun reconcile(userId: String) = withContext(Dispatchers.Default) {
        mutex.withLock {
            clearAllSchedulesLocked(userId)
            val settings = getOrDefaultSettings(userId)
            if (!settings.remindersEnabled) return@withLock
            val notices = personalNoticeRepository.observe(userId).first()
            for (notice in notices) {
                if (isEligible(notice, settings)) {
                    scheduleNoticeRemindersLocked(notice)
                }
            }
        }
    }

    // ---------- Notification Inbox ----------

    fun observeInbox(userId: String): Flow<List<NotificationInboxEntry>> =
        dao.observeInbox(userId).map { entities -> entities.map { it.toModel() } }

    suspend fun getInbox(userId: String): List<NotificationInboxEntry> =
        dao.getInbox(userId).map { it.toModel() }

    suspend fun getUnreadCount(userId: String): Int =
        dao.getUnreadInbox(userId).size

    /**
     * Creates (or refreshes) one inbox entry for the given trigger key. The
     * immediate new-notice entry uses `new`; each countdown reminder uses its
     * trigger time so different triggers each keep their own entry.
     */
    suspend fun addInboxEntry(
        notice: PersonalNotice,
        reminderAt: Long,
        triggerKey: String = "new",
    ) = withContext(Dispatchers.Default) {
        val existing = dao.getInboxEntryByTrigger(notice.userId, notice.id, triggerKey)
        val entry = NotificationInboxEntryEntity(
            id = existing?.id ?: "${notice.userId}:${notice.id}:$triggerKey",
            userId = notice.userId,
            noticeId = notice.id,
            triggerKey = triggerKey,
            title = notice.title,
            dueIso = notice.deadlineIso,
            reminderAt = reminderAt,
            read = false,
            createdAt = reminderAt,
        )
        dao.upsertInboxEntry(entry)
    }

    suspend fun markInboxEntryRead(entryId: String, userId: String) = withContext(Dispatchers.Default) {
        dao.markInboxEntryRead(entryId, userId)
    }

    /** Marks all inbox entries for the notice as read (tapped reminder alert). */
    suspend fun markInboxEntryReadForNotice(userId: String, noticeId: String) = withContext(Dispatchers.Default) {
        dao.markInboxEntriesReadForNotice(userId, noticeId)
    }

    suspend fun markAllInboxRead(userId: String) = withContext(Dispatchers.Default) {
        dao.markAllInboxRead(userId)
    }

    suspend fun deleteInboxEntryForNotice(userId: String, noticeId: String) = withContext(Dispatchers.Default) {
        dao.deleteInboxEntryByNotice(userId, noticeId)
    }
}

/** A computed future reminder trigger. */
data class ReminderSchedule(val offsetMinutes: Long, val triggerAt: Long)
