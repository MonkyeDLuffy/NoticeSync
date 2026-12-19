package app.noticesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {

    // ---------- Settings ----------

    @Query("SELECT * FROM reminder_settings WHERE userId = :userId LIMIT 1")
    suspend fun getSettings(userId: String): ReminderSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: ReminderSettingsEntity)

    // ---------- Schedules ----------

    @Query(
        "SELECT * FROM reminder_schedules WHERE userId = :userId AND noticeId = :noticeId " +
            "ORDER BY triggerAt ASC",
    )
    suspend fun getSchedulesForNotice(userId: String, noticeId: String): List<ReminderScheduleEntity>

    @Query(
        "SELECT * FROM reminder_schedules WHERE userId = :userId AND fired = 0 " +
            "ORDER BY triggerAt ASC",
    )
    suspend fun getPendingSchedules(userId: String): List<ReminderScheduleEntity>

    @Query("SELECT * FROM reminder_schedules WHERE id = :id AND userId = :userId LIMIT 1")
    suspend fun getSchedule(id: String, userId: String): ReminderScheduleEntity?

    @Query("SELECT * FROM reminder_schedules WHERE id = :id LIMIT 1")
    suspend fun getScheduleById(id: String): ReminderScheduleEntity?

    @Query("SELECT * FROM reminder_schedules WHERE userId = :userId ORDER BY triggerAt ASC")
    suspend fun getAllSchedules(userId: String): List<ReminderScheduleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSchedule(schedule: ReminderScheduleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSchedules(schedules: List<ReminderScheduleEntity>)

    @Query("DELETE FROM reminder_schedules WHERE id = :id AND userId = :userId")
    suspend fun deleteSchedule(id: String, userId: String)

    @Query("DELETE FROM reminder_schedules WHERE userId = :userId AND noticeId = :noticeId")
    suspend fun deleteSchedulesForNotice(userId: String, noticeId: String)

    @Query("DELETE FROM reminder_schedules WHERE userId = :userId")
    suspend fun deleteAllSchedules(userId: String)

    @Query(
        "UPDATE reminder_schedules SET fired = 1 WHERE id = :id AND userId = :userId",
    )
    suspend fun markFired(id: String, userId: String)

    /** Atomically claims an unfired schedule; returns 1 only for the first caller. */
    @Query(
        "UPDATE reminder_schedules SET fired = 1 " +
            "WHERE id = :id AND userId = :userId AND fired = 0",
    )
    suspend fun claimSchedule(id: String, userId: String): Int

    // ---------- Notification Inbox ----------

    @Query(
        "SELECT * FROM notification_inbox WHERE userId = :userId " +
            "ORDER BY createdAt DESC",
    )
    fun observeInbox(userId: String): Flow<List<NotificationInboxEntryEntity>>

    @Query(
        "SELECT * FROM notification_inbox WHERE userId = :userId ORDER BY createdAt DESC"
    )
    suspend fun getInbox(userId: String): List<NotificationInboxEntryEntity>

    @Query(
        "SELECT * FROM notification_inbox WHERE userId = :userId AND read = 0 " +
            "ORDER BY createdAt DESC"
    )
    suspend fun getUnreadInbox(userId: String): List<NotificationInboxEntryEntity>

    @Query("SELECT * FROM notification_inbox WHERE id = :id AND userId = :userId LIMIT 1")
    suspend fun getInboxEntry(id: String, userId: String): NotificationInboxEntryEntity?

    @Query(
        "SELECT * FROM notification_inbox WHERE noticeId = :noticeId AND userId = :userId LIMIT 1"
    )
    suspend fun getInboxEntryByNotice(userId: String, noticeId: String): NotificationInboxEntryEntity?

    @Query(
        "SELECT * FROM notification_inbox WHERE userId = :userId AND noticeId = :noticeId " +
            "AND triggerKey = :triggerKey LIMIT 1"
    )
    suspend fun getInboxEntryByTrigger(
        userId: String,
        noticeId: String,
        triggerKey: String,
    ): NotificationInboxEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInboxEntry(entry: NotificationInboxEntryEntity)

    @Query("UPDATE notification_inbox SET read = 1 WHERE id = :id AND userId = :userId")
    suspend fun markInboxEntryRead(id: String, userId: String)

    @Query("UPDATE notification_inbox SET read = 1 WHERE userId = :userId AND noticeId = :noticeId")
    suspend fun markInboxEntriesReadForNotice(userId: String, noticeId: String)

    @Query("UPDATE notification_inbox SET read = 1 WHERE userId = :userId")
    suspend fun markAllInboxRead(userId: String)

    @Query("DELETE FROM notification_inbox WHERE id = :id AND userId = :userId")
    suspend fun deleteInboxEntry(id: String, userId: String)

    @Query("DELETE FROM notification_inbox WHERE userId = :userId")
    suspend fun deleteAllInbox(userId: String)

    @Query("DELETE FROM notification_inbox WHERE noticeId = :noticeId AND userId = :userId")
    suspend fun deleteInboxEntryByNotice(userId: String, noticeId: String)
}
