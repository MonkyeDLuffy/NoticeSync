package app.noticesync.data

import app.noticesync.NoticeDateHelper

/** Pure reminder rules shared by scheduling, reconciliation, and delivery. */
object ReminderPolicy {

    /**
     * Merges enabled personal offsets with admin-set offsets (always implied
     * enabled; the student's global Reminders switch still governs scheduling).
     * Duplicate minutes collapse so a trigger present in both lists maps to one
     * alarm and one inbox entry.
     */
    fun mergedOffsets(
        personalOffsets: List<ReminderOffset>,
        adminOffsets: List<Long>,
    ): List<Long> = normalizeReminderOffsetMinutes(
        (
            personalOffsets.asSequence().filter { it.enabled }.map { it.minutes } +
                adminOffsets.asSequence()
            ).toList(),
    )

    /**
     * Future trigger times for a notice given its due time and the user's
     * enabled offsets. Only triggers strictly in the future are returned;
     * offsets that have already passed are skipped.
     */
    fun futureTriggers(
        dueIso: String?,
        offsets: List<ReminderOffset>,
        now: Long = System.currentTimeMillis(),
    ): List<ReminderSchedule> = futureTriggers(dueIso, offsets, emptyList(), now)

    /**
     * Future trigger times merging enabled personal offsets with admin-set
     * offsets. Deduplicated by trigger time so one due time produces at most one
     * schedule per distinct offset.
     */
    fun futureTriggers(
        dueIso: String?,
        personalOffsets: List<ReminderOffset>,
        adminOffsets: List<Long>,
        now: Long = System.currentTimeMillis(),
    ): List<ReminderSchedule> {
        if (dueIso.isNullOrBlank()) return emptyList()
        val due = NoticeDateHelper.parseIsoUtc(dueIso)?.time ?: return emptyList()
        return mergedOffsets(personalOffsets, adminOffsets)
            .asSequence()
            .mapNotNull { minutes ->
                val triggerAt = safeTriggerAt(due, minutes) ?: return@mapNotNull null
                ReminderSchedule(minutes, triggerAt)
            }
            .filter { it.triggerAt > now }
            .distinctBy { it.triggerAt }
            .sortedBy { it.triggerAt }
            .toList()
    }

    /** Exact epoch millis when an offset should fire for a due time, or null. */
    fun expectedTrigger(dueIso: String?, offsetMinutes: Long): Long? {
        if (dueIso.isNullOrBlank() || offsetMinutes <= 0) return null
        val due = NoticeDateHelper.parseIsoUtc(dueIso)?.time ?: return null
        return safeTriggerAt(due, offsetMinutes)
    }

    private const val MILLIS_PER_MINUTE = 60_000L

    private fun safeTriggerAt(dueMillis: Long, offsetMinutes: Long): Long? {
        if (offsetMinutes <= 0 || offsetMinutes > Long.MAX_VALUE / MILLIS_PER_MINUTE) {
            return null
        }
        return dueMillis - offsetMinutes * MILLIS_PER_MINUTE
    }

    /**
     * True when this notice should produce reminders under [settings].
     * "For me" is eligible, "Not for me" is always silent, "For you" is
     * eligible, "Needs review" is opt-in, and "Not yours" is silent.
     * Notices without a due time are never reminded.
     */
    fun shouldRemind(notice: PersonalNotice, settings: ReminderSettings): Boolean {
        if (!settings.remindersEnabled) return false
        if (notice.deadlineIso.isNullOrBlank()) return false
        return when (notice.reviewDecision) {
            ReviewDecision.FOR_ME -> true
            ReviewDecision.NOT_FOR_ME -> false
            ReviewDecision.NONE -> when (notice.relevance) {
                NoticeRelevance.FOR_YOU -> true
                NoticeRelevance.NEEDS_REVIEW -> settings.includeNeedsReview
                NoticeRelevance.NOT_YOURS -> false
            }
        }
    }
}
