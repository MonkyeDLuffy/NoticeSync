package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderPolicyTest {

    private fun notice(
        deadlineIso: String? = "2026-12-17T15:00:00Z",
        relevance: NoticeRelevance = NoticeRelevance.FOR_YOU,
        reviewDecision: ReviewDecision = ReviewDecision.NONE,
        userId: String = "u1",
    ) = PersonalNotice(
        id = "n1",
        userId = userId,
        title = "Notice",
        body = "Body",
        originalText = null,
        intendedAudience = "Section A",
        deadlineIso = deadlineIso,
        relevance = relevance,
        reviewDecision = reviewDecision,
        source = PersonalNoticeSource.MANUAL,
        sourceName = null,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun settings(
        enabled: Boolean = true,
        includeNeedsReview: Boolean = false,
        offsets: List<ReminderOffset> = DEFAULT_OFFSETS,
    ) = ReminderSettings(
        userId = "u1",
        remindersEnabled = enabled,
        includeNeedsReview = includeNeedsReview,
        offsets = offsets,
    )

    @Test
    fun `defaults are one day five hours and thirty minutes all enabled`() {
        val defaults = defaultSettings("u1")
        assertTrue(defaults.remindersEnabled)
        assertFalse(defaults.includeNeedsReview)
        assertEquals(listOf(1440L, 300L, 30L), defaults.offsets.map { it.minutes })
        assertTrue(defaults.offsets.all { it.enabled })
    }

    @Test
    fun `futureTriggers keeps only future enabled offsets relative to due time`() {
        val due = "2026-12-17T15:00:00Z"
        val dueMs = app.noticesync.NoticeDateHelper.parseIsoUtc(due)!!.time
        val offsets = listOf(
            ReminderOffset(1, 60, enabled = true),   // 14:00Z
            ReminderOffset(2, 5, enabled = true),    // 14:55Z
            ReminderOffset(3, 2, enabled = false),   // disabled
            ReminderOffset(4, 1, enabled = true),    // 14:59Z
            ReminderOffset(5, 120, enabled = true),  // 13:00Z (past)
        )
        val now = dueMs - 6 * 60_000L // 14:54Z
        val triggers = ReminderPolicy.futureTriggers(due, offsets, now)
        assertEquals(listOf(5L, 1L), triggers.map { it.offsetMinutes })
        assertEquals(dueMs - 5 * 60_000L, triggers[0].triggerAt)
        assertEquals(dueMs - 60_000L, triggers[1].triggerAt)
    }

    @Test
    fun `notice without due time has no triggers`() {
        val now = 1000L
        assertTrue(ReminderPolicy.futureTriggers(null, DEFAULT_OFFSETS, now).isEmpty())
        assertTrue(ReminderPolicy.futureTriggers("", DEFAULT_OFFSETS, now).isEmpty())
        assertTrue(ReminderPolicy.futureTriggers("not-a-date", DEFAULT_OFFSETS, now).isEmpty())
    }

    @Test
    fun `for you is eligible but not yours is silent`() {
        assertTrue(ReminderPolicy.shouldRemind(notice(), settings()))
        assertFalse(
            ReminderPolicy.shouldRemind(
                notice(relevance = NoticeRelevance.NOT_YOURS),
                settings(),
            ),
        )
    }

    @Test
    fun `needs review is opt in`() {
        val needsReview = notice(relevance = NoticeRelevance.NEEDS_REVIEW)
        assertFalse(ReminderPolicy.shouldRemind(needsReview, settings(includeNeedsReview = false)))
        assertTrue(ReminderPolicy.shouldRemind(needsReview, settings(includeNeedsReview = true)))
    }

    @Test
    fun `review decisions override computed relevance and reminders off silences all`() {
        val notYoursForMe = notice(
            relevance = NoticeRelevance.NOT_YOURS,
            reviewDecision = ReviewDecision.FOR_ME,
        )
        assertTrue(ReminderPolicy.shouldRemind(notYoursForMe, settings()))
        val forYouNotForMe = notice(
            relevance = NoticeRelevance.FOR_YOU,
            reviewDecision = ReviewDecision.NOT_FOR_ME,
        )
        assertFalse(ReminderPolicy.shouldRemind(forYouNotForMe, settings()))
        assertFalse(ReminderPolicy.shouldRemind(notice(), settings(enabled = false)))
        assertFalse(ReminderPolicy.shouldRemind(notice(deadlineIso = null), settings()))
    }

    @Test
    fun `expected trigger matches due minus offset`() {
        val due = "2026-12-17T15:00:00Z"
        val dueMs = app.noticesync.NoticeDateHelper.parseIsoUtc(due)!!.time
        assertEquals(dueMs - 5 * 60_000L, ReminderPolicy.expectedTrigger(due, 5))
        assertEquals(null, ReminderPolicy.expectedTrigger(null, 5))
    }
}
