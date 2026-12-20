package app.noticesync.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date

/** One reminder offset the user wants (e.g. 1440 minutes = 1 day before due). */
data class ReminderOffset(
    val id: Long,
    val minutes: Long,
    val enabled: Boolean,
)

/** User's reminder preferences, scoped by signed-in user id. */
@Entity(
    tableName = "reminder_settings",
    indices = [Index(value = ["userId"], unique = true)],
)
data class ReminderSettingsEntity(
    @PrimaryKey val userId: String,
    /** Whether reminders are enabled at all for this account. */
    val remindersEnabled: Boolean,
    /** Whether to also remind for "Needs review" notices (default false: For you only). */
    val includeNeedsReview: Boolean,
    /** Offsets as JSON: list of {id, minutes, enabled}. */
    val offsetsJson: String,
    val updatedAt: Long,
)

data class ReminderSettings(
    val userId: String,
    val remindersEnabled: Boolean,
    val includeNeedsReview: Boolean,
    val offsets: List<ReminderOffset>,
)

/** A single scheduled reminder for a notice; keys are scoped per account. */
@Entity(
    tableName = "reminder_schedules",
    primaryKeys = ["userId", "id"],
    indices = [
        Index(value = ["userId"]),
        Index(value = ["userId", "noticeId"]),
        Index(value = ["triggerAt"]),
    ],
)
data class ReminderScheduleEntity(
    val id: String,
    val userId: String,
    val noticeId: String,
    /** Epoch milliseconds when this reminder should fire. */
    val triggerAt: Long,
    val offsetMinutes: Long,
    /** Whether this reminder has already been delivered. */
    val fired: Boolean,
)

/** One entry in the in-app Notification Inbox. */
@Entity(
    tableName = "notification_inbox",
    indices = [
        Index(value = ["userId"]),
        Index(value = ["userId", "read"]),
        Index(value = ["userId", "createdAt"]),
        Index(value = ["userId", "noticeId", "triggerKey"], unique = true),
    ],
)
data class NotificationInboxEntryEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val noticeId: String,
    /** Identifies the immediate new-notice entry vs. one countdown trigger time. */
    val triggerKey: String = "new",
    val title: String,
    /** ISO-8601 UTC due time of the source notice, or null. */
    val dueIso: String?,
    /** Epoch milliseconds when the reminder fired / entry was created. */
    val reminderAt: Long,
    val read: Boolean,
    val createdAt: Long,
)

data class NotificationInboxEntry(
    val id: String,
    val userId: String,
    val noticeId: String,
    val title: String,
    val dueIso: String?,
    val reminderAt: Long,
    val read: Boolean,
    val createdAt: Long,
    val triggerKey: String = "new",
)

fun ReminderSettingsEntity.toModel(): ReminderSettings =
    ReminderSettings(
        userId = userId,
        remindersEnabled = remindersEnabled,
        includeNeedsReview = includeNeedsReview,
        offsets = parseOffsets(offsetsJson),
    )

fun ReminderSettings.toEntity(): ReminderSettingsEntity =
    ReminderSettingsEntity(
        userId = userId,
        remindersEnabled = remindersEnabled,
        includeNeedsReview = includeNeedsReview,
        offsetsJson = offsetsToJson(offsets),
        updatedAt = System.currentTimeMillis(),
    )

fun ReminderScheduleEntity.toModel() = this
fun NotificationInboxEntryEntity.toModel(): NotificationInboxEntry = NotificationInboxEntry(
    id = id,
    userId = userId,
    noticeId = noticeId,
    title = title,
    dueIso = dueIso,
    reminderAt = reminderAt,
    read = read,
    createdAt = createdAt,
    triggerKey = triggerKey,
)

/** Default offsets: 1 day, 5 hours, 30 minutes before due (all enabled). */
val DEFAULT_OFFSETS: List<ReminderOffset> = listOf(
    ReminderOffset(id = 1, minutes = 60 * 24, enabled = true),    // 1 day
    ReminderOffset(id = 2, minutes = 60 * 5, enabled = true),      // 5 hours
    ReminderOffset(id = 3, minutes = 30, enabled = true),          // 30 minutes
)

/** Default settings: reminders on, For you only, default offsets. */
fun defaultSettings(userId: String): ReminderSettings =
    ReminderSettings(
        userId = userId,
        remindersEnabled = true,
        includeNeedsReview = false,
        offsets = DEFAULT_OFFSETS,
    )

// ---------- minimal JSON for offsets (avoids adding a Gson dependency) ----------

private fun offsetsToJson(offsets: List<ReminderOffset>): String {
    val parts = offsets.joinToString(",") { o ->
        "{\"id\":${o.id},\"minutes\":${o.minutes},\"enabled\":${if (o.enabled) "true" else "false"}}"
    }
    return "[$parts]"
}

private fun parseOffsets(json: String): List<ReminderOffset> {
    val trimmed = json.trim()
    if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
    // Strip outer brackets and split on },{
    val inner = trimmed.removePrefix("[").removeSuffix("]")
    return inner
        .split("},")
        .mapIndexed { index, part ->
            val fixed = if (index < inner.lastIndexOf("},") || index == inner.split("},").size - 1) {
                part
            } else {
                part + "}"
            }
            val id = longBetween(fixed, "\"id\":")
            val minutes = longBetween(fixed, "\"minutes\":")
            val enabled = fixed.contains("\"enabled\":true")
            ReminderOffset(id = id, minutes = minutes, enabled = enabled)
        }
}

private fun longBetween(text: String, key: String): Long {
    val start = text.indexOf(key) + key.length
    val end = text.indexOfAny(charArrayOf(',', '}'), start)
    val slice = if (end == -1) text.substring(start) else text.substring(start, end)
    return slice.toLongOrNull() ?: 0L
}

/** Converts a java.util.Date to epoch milliseconds for storage. */
fun Date.toEpochMillis(): Long = time

/** Converts epoch milliseconds to a java.util.Date. */
fun Long.toDate(): Date = Date(this)

/** Positive, distinct, ascending admin reminder offsets in minutes. */
fun normalizeReminderOffsetMinutes(values: Iterable<Long>): List<Long> =
    values.asSequence()
        .filter { it > 0 }
        .distinct()
        .sorted()
        .toList()

/** Compact storage format for admin reminder offsets on a local notice row. */
fun encodeReminderOffsetMinutes(values: Iterable<Long>): String =
    normalizeReminderOffsetMinutes(values).joinToString(",")

/** Reads admin reminder offsets from local storage; older rows default to empty. */
fun decodeReminderOffsetMinutes(raw: String?): List<Long> {
    if (raw.isNullOrBlank()) return emptyList()
    return normalizeReminderOffsetMinutes(
        raw.split(',').mapNotNull { it.trim().toLongOrNull() },
    )
}

/** Human-readable label for one offset, e.g. `1 hour` or `30 minutes`. */
fun formatReminderOffset(minutes: Long): String {
    val (value, unit) = when {
        minutes > 0 && minutes % 1440L == 0L -> minutes / 1440 to "day"
        minutes > 0 && minutes % 60L == 0L -> minutes / 60 to "hour"
        else -> minutes to "minute"
    }
    return "$value $unit" + if (value == 1L) "" else "s"
}

/** Human-readable list of admin offsets, longest first (e.g. `1 hour, 30 minutes`). */
fun formatReminderOffsets(minutes: Iterable<Long>): String =
    normalizeReminderOffsetMinutes(minutes)
        .sortedDescending()
        .joinToString(", ") { formatReminderOffset(it) }
