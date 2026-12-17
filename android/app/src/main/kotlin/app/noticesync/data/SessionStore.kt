package app.noticesync.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists the Supabase Auth session (access token, refresh token, and the
 * authenticated user's id/email) in [SharedPreferences] so the app can restore
 * the session on launch. Credentials never leave the device and are not
 * committed to Git.
 */
class SessionStore(private val context: Context) {

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences("noticesync_session", Context.MODE_PRIVATE)
    }

    companion object {
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_USER_ID = "user_id"
        const val KEY_USER_EMAIL = "user_email"
        const val KEY_EXPIRES_AT = "expires_at"
    }

    val accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)

    val refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)

    val userId: String?
        get() = prefs.getString(KEY_USER_ID, null)

    val userEmail: String?
        get() = prefs.getString(KEY_USER_EMAIL, null)

    val isLoggedIn: Boolean
        get() {
            val token = accessToken
            return token != null && token.isNotEmpty()
        }

    fun saveSession(
        accessToken: String,
        refreshToken: String?,
        userId: String,
        userEmail: String?,
        expiresInSeconds: Long,
    ) {
        val expiresAt = System.currentTimeMillis() + (expiresInSeconds * 1000)
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, accessToken)
            .putString(KEY_REFRESH_TOKEN, refreshToken ?: "")
            .putString(KEY_USER_ID, userId)
            .putString(KEY_USER_EMAIL, userEmail ?: "")
            .putLong(KEY_EXPIRES_AT, expiresAt)
            .apply()
    }

    fun clearSession() {
        prefs.edit().clear().apply()
    }

    /** True if a stored access token exists and has not yet expired. */
    val hasValidSession: Boolean
        get() {
            val token = accessToken ?: return false
            if (token.isEmpty()) return false
            val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0)
            return expiresAt > 0 && System.currentTimeMillis() < expiresAt
        }
}
