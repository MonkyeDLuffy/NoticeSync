package app.noticesync.data

import app.noticesync.NoticeDateHelper
import java.util.concurrent.TimeUnit

/** Pure reminder rules shared by scheduling, reconciliation, and delivery. */
object ReminderPolicy {

    /**
     * Future trigger times for a notice given its due time and the user's
     * enabled offsets. Only triggers strictly in the future are returned;
     * offsets that have already passed are skipped.
     */
    fun futureTriggers(
        dueIso: String?,
        offsets: List<ReminderOffset>,
        now: Long = System.currentTimeMillis(),
    ): List<ReminderSchedule> {
        if (dueIso.isNullOrBlank()) return emptyList()
        val due = NoticeDateHelper.parseIsoUtc(dueIso)?.time ?: return emptyList()
        return offsets
            .asSequence()
            .filter { it.enabled && it.minutes > 0 }
            .mapNotNull { offset ->
                val triggerAt = due - TimeUnit.MINUTES.toMillis(offset.minutes)
                if (triggerAt > now) ReminderSchedule(offset.minutes, triggerAt) else null
            }
            .sortedBy { it.triggerAt }
            .toList()
    }

    /** Exact epoch millis when an offset should fire for a due time, or null. */
    fun expectedTrigger(dueIso: String?, offsetMinutes: Long): Long? {
        if (dueIso.isNullOrBlank() || offsetMinutes <= 0) return null
        val due = NoticeDateHelper.parseIsoUtc(dueIso)?.time ?: return null
        return due - TimeUnit.MINUTES.toMillis(offsetMinutes)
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
