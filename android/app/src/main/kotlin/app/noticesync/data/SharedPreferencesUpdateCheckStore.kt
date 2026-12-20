package app.noticesync.data

import android.content.Context

/** Persists the last automatic update-check attempt so throttling survives restarts. */
class SharedPreferencesUpdateCheckStore(context: Context) : UpdateCheckStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun lastAttemptAtMillis(): Long = prefs.getLong(KEY_LAST_ATTEMPT_AT, 0L)

    override fun setLastAttemptAtMillis(value: Long) {
        prefs.edit().putLong(KEY_LAST_ATTEMPT_AT, value).apply()
    }

    private companion object {
        const val PREFS_NAME = "noticesync_update_check"
        const val KEY_LAST_ATTEMPT_AT = "last_attempt_at"
    }
}
