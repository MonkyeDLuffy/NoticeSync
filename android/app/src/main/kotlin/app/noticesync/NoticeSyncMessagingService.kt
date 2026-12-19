package app.noticesync

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives data-only FCM events. All work is delegated to WorkManager so the
 * process can be killed safely after onMessageReceived returns.
 */
class NoticeSyncMessagingService : FirebaseMessagingService() {
    override fun onCreate() {
        super.onCreate()
        PushTokenManager(applicationContext).ensureFirebase()
    }

    override fun onNewToken(token: String) {
        if (token.isNotBlank()) {
            PushTokenRefreshWorker.enqueue(applicationContext, token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data["event_id"].isNullOrBlank() || data["type"].isNullOrBlank()) return
        // Never log message contents; notice text is fetched later via the authenticated API.
        PushEventWorker.enqueue(applicationContext, data)
    }
}
