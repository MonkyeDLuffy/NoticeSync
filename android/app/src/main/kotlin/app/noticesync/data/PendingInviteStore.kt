package app.noticesync.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists an invite code opened from a deep link while signed out or still
 * onboarding, so the confirmation survives login and process death until the
 * preview is triggered (or the user cancels it).
 */
class PendingInviteStore(context: Context) {

    private val prefs: SharedPreferences by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    var pendingCode: String?
        get() = InviteLink.normalizeCode(prefs.getString(KEY_CODE, null))
        set(value) {
            val code = InviteLink.normalizeCode(value)
            if (code == null) {
                prefs.edit().remove(KEY_CODE).apply()
            } else {
                prefs.edit().putString(KEY_CODE, code).apply()
            }
        }

    fun clear() {
        prefs.edit().remove(KEY_CODE).apply()
    }

    companion object {
        private const val PREFS_NAME = "noticesync_pending_invite"
        private const val KEY_CODE = "code"
    }
}
