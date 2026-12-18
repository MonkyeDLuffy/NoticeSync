package app.noticesync

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Formats ISO-8601 timestamps from the server into the device's local time.
 */
object NoticeDateHelper {

    private val isoFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    private val displayFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
    }

    private val isoMillisFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    /** Parses an ISO-8601 UTC timestamp; returns null if it cannot be parsed. */
    fun parseIsoUtc(value: String?): Date? {
        if (value == null || value.isBlank()) return null
        val trimmed = value.trim()
        return try {
            isoFormat.get().parse(trimmed)
        } catch (_: ParseException) {
            try {
                isoMillisFormat.get().parse(trimmed)
            } catch (_: ParseException) {
                null
            }
        }
    }

    /** Formats a Date in the device's local time. */
    fun formatLocal(date: Date?): String? {
        if (date == null) return null
        return displayFormat.get().format(date)
    }

    /** Formats an ISO-8601 UTC timestamp into the device's local time. */
    fun formatIsoToLocal(value: String?): String? {
        return formatLocal(parseIsoUtc(value))
    }

    /**
     * Accepts an ISO-8601 UTC timestamp or a few common local date/time forms
     * and returns the canonical `yyyy-MM-dd'T'HH:mm:ss'Z'` string the Worker
     * stores. Returns null when the text cannot be understood.
     */
    fun normalizeToIsoUtc(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val trimmed = value.trim()
        parseIsoUtc(trimmed)?.let { return isoFormat.get().format(it) }

        val utcPatterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
        )
        utcPatterns.forEach { pattern ->
            parseWith(pattern, trimmed, TimeZone.getTimeZone("UTC"))?.let {
                return isoFormat.get().format(it)
            }
        }

        val offsetPatterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mmXXX",
        )
        offsetPatterns.forEach { pattern ->
            parseWith(pattern, trimmed, null)?.let {
                return isoFormat.get().format(it)
            }
        }

        val timedLocalPatterns = listOf(
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd'T'HH:mm",
            "dd/MM/yyyy HH:mm",
            "dd-MM-yyyy HH:mm",
            "d MMM yyyy HH:mm",
            "d MMMM yyyy HH:mm",
        )
        timedLocalPatterns.forEach { pattern ->
            parseWith(pattern, trimmed, TimeZone.getDefault())?.let {
                return isoFormat.get().format(it)
            }
        }

        val dateOnlyLocalPatterns = listOf(
            "yyyy-MM-dd",
            "dd/MM/yyyy",
            "dd-MM-yyyy",
            "d MMM yyyy",
            "d MMMM yyyy",
        )
        dateOnlyLocalPatterns.forEach { pattern ->
            parseWith(pattern, trimmed, TimeZone.getDefault())?.let { date ->
                val calendar = java.util.Calendar.getInstance().apply {
                    time = date
                    set(java.util.Calendar.HOUR_OF_DAY, 23)
                    set(java.util.Calendar.MINUTE, 59)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }
                return isoFormat.get().format(calendar.time)
            }
        }
        return null
    }

    private fun parseWith(pattern: String, value: String, timeZone: TimeZone?): Date? {
        return try {
            val format = SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                if (timeZone != null) this.timeZone = timeZone
            }
            format.parse(value)
        } catch (_: ParseException) {
            null
        }
    }
}
