package app.noticesync

import android.content.Context
import androidx.core.content.edit
import app.noticesync.data.GroupsApiResult
import app.noticesync.data.GroupsRepository
import app.noticesync.data.SessionStore
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Owns the FCM registration token lifecycle for the signed-in account:
 * register on sign-in/account switch, refresh on token rotation, unregister on
 * sign-out. Everything is a no-op until Firebase client identifiers are
 * configured in local.properties, so the app still runs on WorkManager sync.
 */
class PushTokenManager(context: Context) {
    private val appContext = context.applicationContext
    private val sessionStore = SessionStore(appContext)
    private val repository = GroupsRepository(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isConfigured(): Boolean =
        BuildConfig.FCM_PROJECT_ID.isNotBlank() &&
            BuildConfig.FCM_API_KEY.isNotBlank() &&
            BuildConfig.FCM_SENDER_ID.isNotBlank()

    /** Initializes the default FirebaseApp from BuildConfig without google-services.json. */
    fun ensureFirebase(): Boolean {
        if (!isConfigured()) return false
        return try {
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                val appId = resolveApplicationId()
                val options = FirebaseOptions.Builder()
                    .setProjectId(BuildConfig.FCM_PROJECT_ID)
                    .setApplicationId(appId)
                    .setApiKey(BuildConfig.FCM_API_KEY)
                    .setGcmSenderId(BuildConfig.FCM_SENDER_ID)
                    .build()
                FirebaseApp.initializeApp(appContext, options)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Firebase Android App ID for this build. The debug package has its own
     * Firebase app registration; FCM_APPLICATION_ID_DEBUG overrides the
     * release value when present.
     */
    internal fun resolveApplicationId(): String {
        val configured = if (BuildConfig.DEBUG && BuildConfig.FCM_APPLICATION_ID_DEBUG.isNotBlank()) {
            BuildConfig.FCM_APPLICATION_ID_DEBUG
        } else {
            BuildConfig.FCM_APPLICATION_ID
        }
        return configured.ifBlank { BuildConfig.APPLICATION_ID }
    }

    /** Fetches the current FCM token and registers it for the signed-in account. */
    suspend fun registerCurrent(): Boolean = withContext(Dispatchers.IO) {
        if (!ensureFirebase()) return@withContext false
        val access = sessionStore.accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext false
        try {
            val token = FirebaseMessaging.getInstance().token.await()
            if (token.isBlank()) return@withContext false
            prefs.edit { putString(KEY_TOKEN, token) }
            registerToken(access, token)
        } catch (_: Exception) {
            false
        }
    }

    /** Removes this device's token on the Worker before the local session is cleared. */
    suspend fun unregisterCurrent() = withContext(Dispatchers.IO) {
        val token = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
            ?: return@withContext
        val access = sessionStore.accessToken?.takeIf { it.isNotBlank() }
        if (access != null) {
            try {
                repository.unregisterDeviceToken(access, token)
            } catch (_: Exception) {
                // Best-effort; the token is reassigned if another account signs in.
            }
        }
        prefs.edit {
            remove(KEY_TOKEN)
            remove(KEY_REGISTERED_TOKEN)
            remove(KEY_REGISTERED_USER)
        }
    }

    /** Handles FCM token rotation, with or without an active session. */
    suspend fun onNewToken(newToken: String) = withContext(Dispatchers.IO) {
        if (newToken.isBlank()) return@withContext
        prefs.edit { putString(KEY_TOKEN, newToken) }
        val access = sessionStore.accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext
        try {
            registerToken(access, newToken)
        } catch (_: Exception) {
            // Retried on next foreground/sign-in registration.
        }
    }

    private suspend fun registerToken(accessToken: String, token: String): Boolean {
        return when (repository.registerDeviceToken(accessToken, token)) {
            is GroupsApiResult.Success -> {
                prefs.edit {
                    putString(KEY_REGISTERED_TOKEN, token)
                    putString(KEY_REGISTERED_USER, sessionStore.userId)
                }
                true
            }
            is GroupsApiResult.Failure -> false
        }
    }

    companion object {
        private const val PREFS = "noticesync_push"
        private const val KEY_TOKEN = "fcm_token"
        private const val KEY_REGISTERED_TOKEN = "fcm_registered_token"
        private const val KEY_REGISTERED_USER = "fcm_registered_user"
    }
}
