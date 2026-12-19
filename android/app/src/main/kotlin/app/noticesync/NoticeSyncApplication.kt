package app.noticesync

import android.app.Application

/** Initializes optional Firebase configuration before FCM or the UI starts. */
class NoticeSyncApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PushTokenManager(this).ensureFirebase()
    }
}
