package app.noticesync

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.noticesync.data.reminderRequestCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Notification channel for deadline reminders. */
object ReminderChannel {
    const val CHANNEL_ID = "app.noticesync.deadline_reminders"
    const val CHANNEL_NAME = "Deadline reminders"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Reminders for upcoming notice deadlines"
            enableLights(false)
            enableVibration(true)
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }
}

/**
 * Schedules and cancels device alarms that deliver deadline reminders.
 *
 * Uses exact alarms where available and permitted (AlarmManager
 * setExactAndAllowWhileIdle with the SCHEDULE_EXACT_ALARM permission on
 * Android 12+). Falls back to an inexact window starting at the target time
 * when exact alarms are not permitted; in that case reminders may arrive late,
 * which is surfaced in Settings.
 */
class ReminderScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val alarmManager =
        appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** Legacy request code from app versions before per-account alarms. */
    private fun legacyRequestCode(id: String, offsetMinutes: Long): Int {
        val hash = (id.hashCode() * 31 + offsetMinutes.toInt()) and 0x7fffffff
        return hash % 100000
    }

    private fun reminderIntent(
        userId: String?,
        id: String,
        offsetMinutes: Long,
        triggerAtMillis: Long,
    ): Intent {
        val action = "app.noticesync.action.REMINDER"
        return Intent(appContext, ReminderReceiver::class.java).apply {
            setAction(action)
            if (userId != null) putExtra("userId", userId)
            putExtra("noticeId", id)
            putExtra("offsetMinutes", offsetMinutes)
            putExtra("triggerAt", triggerAtMillis)
        }
    }

    private fun intentFor(
        userId: String,
        id: String,
        offsetMinutes: Long,
        triggerAtMillis: Long,
    ): PendingIntent {
        return PendingIntent.getBroadcast(
            appContext,
            reminderRequestCode(userId, id, offsetMinutes),
            reminderIntent(userId, id, offsetMinutes, triggerAtMillis),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Cancels an alarm left behind by an older app version (no userId extra). */
    private fun cancelLegacyAlarm(id: String, offsetMinutes: Long) {
        val existing = PendingIntent.getBroadcast(
            appContext,
            legacyRequestCode(id, offsetMinutes),
            reminderIntent(null, id, offsetMinutes, 0L),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarmManager.cancel(existing)
        existing.cancel()
    }

    /** Schedule one reminder alarm. Uses exact alarms when permitted and an
     *  inexact fallback window (never earlier than the target) otherwise. */
    fun schedule(userId: String, id: String, offsetMinutes: Long, triggerAtMillis: Long) {
        cancelLegacyAlarm(id, offsetMinutes)
        val pending = intentFor(userId, id, offsetMinutes, triggerAtMillis)
        when {
            canScheduleExact() -> {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pending,
                )
            }
            else -> {
                // Inexact fallback: fire in a 15-minute window starting at the
                // target time so an alarm is never delivered early.
                // setWindow's third argument is the window LENGTH in ms, not
                // the window end timestamp.
                val windowLength = java.util.concurrent.TimeUnit.MINUTES.toMillis(15)
                val start = maxOf(triggerAtMillis, System.currentTimeMillis() + 1000L)
                alarmManager.setWindow(
                    AlarmManager.RTC_WAKEUP,
                    start,
                    windowLength,
                    pending,
                )
            }
        }
    }

    fun cancel(userId: String, id: String, offsetMinutes: Long) {
        cancelLegacyAlarm(id, offsetMinutes)
        val pending = intentFor(userId, id, offsetMinutes, 0L)
        alarmManager.cancel(pending)
        pending.cancel()
    }

    /** True when exact alarms are available and permitted. */
    fun canScheduleExact(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }
}

/** BroadcastReceiver that delivers a reminder notification and records an inbox entry. */
class ReminderReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: android.content.Intent?) {
        // Alarms created before version 12 have no userId extra and are ignored.
        val userId = intent?.getStringExtra("userId")?.takeIf { it.isNotBlank() } ?: return
        val noticeId = intent?.getStringExtra("noticeId") ?: return
        val offsetMinutes = intent?.getLongExtra("offsetMinutes", -1) ?: -1
        val triggerAt = intent?.getLongExtra("triggerAt", -1L) ?: -1L
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderDelivery.deliver(
                    context.applicationContext,
                    userId,
                    noticeId,
                    offsetMinutes,
                    triggerAt,
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
