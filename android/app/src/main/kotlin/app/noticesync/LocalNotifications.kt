package app.noticesync

import android.content.Context
import androidx.core.app.NotificationManagerCompat

/** Local notification cleanup helpers. */
object LocalNotifications {

    /**
     * Removes all posted NoticeSync notifications from the shade. Called on
     * sign-out and when the session becomes unauthenticated so a previous
     * account's notice/reminder text does not linger for the next user.
     */
    fun cancelAll(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context.applicationContext).cancelAll()
        }
    }
}
