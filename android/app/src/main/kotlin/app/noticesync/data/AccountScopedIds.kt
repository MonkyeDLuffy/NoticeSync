package app.noticesync.data

/**
 * Pure helpers for account-scoped identifiers and session checks shared by
 * reminder alarms, notifications, push handling, and group-notice sync.
 */

/** Stable schedule row id for one notice trigger (unique per account via PK). */
fun reminderScheduleId(noticeId: String, offsetMinutes: Long): String =
    "$noticeId-$offsetMinutes"

/** PendingIntent request code scoped to an account and key. */
fun scopedRequestCode(userId: String, key: String): Int {
    var hash = userId.hashCode()
    hash = 31 * hash + key.hashCode()
    return (hash and 0x7fffffff) % 100000
}

/** Request code for one account's reminder alarm. */
fun reminderRequestCode(userId: String, noticeId: String, offsetMinutes: Long): Int =
    scopedRequestCode(userId, "reminder:$noticeId:$offsetMinutes")

/** Notification id in [0, 1_000_000) scoped to an account and key. */
fun scopedNotificationId(base: Int, userId: String, key: String): Int {
    var hash = userId.hashCode()
    hash = 31 * hash + key.hashCode()
    return (base + (hash and 0x7fffffff)) % 1_000_000
}

/**
 * True only when the captured session (user id + access token) still matches
 * the current session. Used to drop in-flight work after sign-out or an
 * account switch.
 */
fun sessionMatches(
    capturedUserId: String?,
    capturedAccessToken: String?,
    currentUserId: String?,
    currentAccessToken: String?,
): Boolean {
    if (capturedUserId.isNullOrBlank() || capturedAccessToken.isNullOrBlank()) return false
    if (currentUserId.isNullOrBlank() || currentAccessToken.isNullOrBlank()) return false
    return capturedUserId == currentUserId && capturedAccessToken == currentAccessToken
}
