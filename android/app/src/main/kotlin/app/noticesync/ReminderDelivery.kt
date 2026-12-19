package app.noticesync

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.noticesync.data.NoticeSyncDatabase
import app.noticesync.data.PersonalNotice
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.ReminderPolicy
import app.noticesync.data.ReminderRepository
import app.noticesync.data.SessionStore
import app.noticesync.data.formatReminderOffset
import app.noticesync.data.toModel

/** Delivers a reminder notification and records an in-app inbox entry. */
object ReminderDelivery {

    const val NOTIFICATION_ID_BASE = 10000

    suspend fun deliver(
        context: Context,
        noticeId: String,
        offsetMinutes: Long,
        intentTriggerAt: Long = -1L,
    ) {
        val appContext = context.applicationContext
        val database = NoticeSyncDatabase.get(appContext)
        val dao = database.reminderDao()

        // Find the pending schedule matching this notice to learn the account.
        val scheduleId = "${noticeId}-$offsetMinutes"
        val schedule = dao.getScheduleById(scheduleId) ?: return
        if (schedule.fired) return

        // A broadcast from an older reschedule must not touch the current schedule.
        if (intentTriggerAt > 0L && schedule.triggerAt != intentTriggerAt) return

        val userId = schedule.userId
        // Account switch / sign-out safety: never deliver an alarm that belongs
        // to a different (or signed-out) account. Cancel the stale alarm and
        // drop its schedule silently, keeping inbox history intact.
        val signedInUserId = SessionStore(appContext).userId
        if (signedInUserId != userId) {
            ReminderScheduler(appContext).cancel(noticeId, offsetMinutes)
            dao.deleteSchedule(scheduleId, userId)
            return
        }
        val repository = ReminderRepository(
            appContext,
            dao,
            PersonalNoticeRepository(database.personalNoticeDao()),
        )

        // Re-validate against current data/settings before claiming the schedule.
        val noticeEntity = database.personalNoticeDao().getById(noticeId, userId)
        val notice = noticeEntity?.toModel()
        val settings = repository.getOrDefaultSettings(userId)
        val expectedTrigger = notice?.let {
            ReminderPolicy.expectedTrigger(it.deadlineIso, offsetMinutes)
        }
        val activeOffset = notice != null &&
            ReminderPolicy.mergedOffsets(settings.offsets, notice.adminReminderOffsets)
                .contains(offsetMinutes)
        val eligible = notice != null &&
            ReminderPolicy.shouldRemind(notice, settings) &&
            activeOffset &&
            expectedTrigger != null &&
            expectedTrigger == schedule.triggerAt &&
            System.currentTimeMillis() + 15_000L >= schedule.triggerAt

        // Claim atomically so duplicate broadcasts cannot deliver twice.
        if (dao.claimSchedule(scheduleId, userId) == 0) return

        if (!eligible || notice == null) {
            // Stale/deleted/Not for me/removed deadline/reminders off: stay silent.
            ReminderScheduler(appContext).cancel(noticeId, offsetMinutes)
            dao.deleteSchedule(scheduleId, userId)
            return
        }

        val now = System.currentTimeMillis()
        postNotificationIfPermitted(
            appContext,
            notice,
            offsetMinutes,
            now,
            schedule.triggerAt,
        )
        repository.addInboxEntry(
            notice = notice,
            reminderAt = now,
            triggerKey = "reminder:${schedule.triggerAt}",
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun postNotificationIfPermitted(
        context: Context,
        notice: PersonalNotice,
        offsetMinutes: Long,
        firedAt: Long,
        triggerAt: Long,
    ) {
        // Reminders still land in the in-app inbox when phone alerts are disabled.
        if (!canPostNotifications(context)) return
        postNotification(context, notice, offsetMinutes, firedAt, triggerAt)
    }

    private fun postNotification(
        context: Context,
        notice: PersonalNotice,
        offsetMinutes: Long,
        firedAt: Long,
        triggerAt: Long,
    ) {
        ReminderChannel.ensure(context)
        val manager = NotificationManagerCompat.from(context)

        val offsetLabel = formatReminderOffset(offsetMinutes)

        val dueText = notice.deadlineIso?.let {
            NoticeDateHelper.formatIsoToLocal(it)
        } ?: "no due time"

        val contentIntent = PendingIntent.getActivity(
            context,
            (notice.id.hashCode() and 0x7fffffff),
            Intent(context, MainActivity::class.java).apply {
                action = "app.noticesync.action.OPEN_NOTICE"
                putExtra("noticeId", notice.id)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, ReminderChannel.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(notice.title)
            .setContentText("$offsetLabel before due — due $dueText")
            .setSubText("NoticeSync deadline reminder")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(true)
            .setWhen(firedAt)
            .build()

        // Distinct ids per notice + trigger so later trigger times on the same
        // notice each alert instead of updating the first notification silently.
        val notificationKey = "${notice.id}:$offsetMinutes:$triggerAt"
        val notificationId =
            (NOTIFICATION_ID_BASE + (notificationKey.hashCode() and 0x7fffffff)) % 1000000
        manager.notify(notificationId, notification)
    }
}
