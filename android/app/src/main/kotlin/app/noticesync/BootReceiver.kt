package app.noticesync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.noticesync.data.NoticeSyncDatabase
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.ReminderRepository
import app.noticesync.data.SessionStore
import kotlinx.coroutines.runBlocking

/** Reconciles reminder schedules after a device reboot so pending reminders are not lost. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != "android.intent.action.BOOT_COMPLETED" &&
            action != "android.intent.action.MY_PACKAGE_REPLACED"
        ) return
        runBlocking {
            val sessionStore = SessionStore(context.applicationContext)
            val userId = sessionStore.userId ?: return@runBlocking
            val database = NoticeSyncDatabase.get(context.applicationContext)
            val repository = ReminderRepository(
                context.applicationContext,
                database.reminderDao(),
                PersonalNoticeRepository(database.personalNoticeDao()),
            )
            repository.reconcile(userId)
        }
    }
}
