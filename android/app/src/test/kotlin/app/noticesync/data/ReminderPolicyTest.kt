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

    @Test
    fun `merged offsets combine enabled personal offsets with admin offsets and dedupe`() {
        val personal = listOf(
            ReminderOffset(1, 1440, enabled = true),
            ReminderOffset(2, 30, enabled = true),
            ReminderOffset(3, 300, enabled = false),
            ReminderOffset(4, 60, enabled = true),
        )
        val merged = ReminderPolicy.mergedOffsets(
            personalOffsets = personal,
            adminOffsets = listOf(60, 30, 15, 0, -5, 30),
        )
        assertEquals(listOf(15L, 30L, 60L, 1440L), merged)
    }

    @Test
    fun `admin one hour and thirty minutes merge with student day and thirty minutes into three triggers`() {
        val due = "2026-12-17T15:00:00Z"
        val dueMs = app.noticesync.NoticeDateHelper.parseIsoUtc(due)!!.time
        val now = dueMs - 2 * 24 * 60 * 60_000L
        val personal = listOf(
            ReminderOffset(1, 1440, enabled = true),
            ReminderOffset(2, 30, enabled = true),
        )
        val triggers = ReminderPolicy.futureTriggers(
            dueIso = due,
            personalOffsets = personal,
            adminOffsets = listOf(60, 30),
            now = now,
        )
        assertEquals(listOf(1440L, 60L, 30L), triggers.map { it.offsetMinutes })
        assertEquals(
            listOf(
                dueMs - 1440 * 60_000L,
                dueMs - 60 * 60_000L,
                dueMs - 30 * 60_000L,
            ),
            triggers.map { it.triggerAt },
        )
        assertEquals(3, triggers.map { it.triggerAt }.distinct().size)
    }

    @Test
    fun `past admin offsets are skipped while future admin offsets remain`() {
        val due = "2026-12-17T15:00:00Z"
        val dueMs = app.noticesync.NoticeDateHelper.parseIsoUtc(due)!!.time
        val now = dueMs - 45 * 60_000L
        val triggers = ReminderPolicy.futureTriggers(
            dueIso = due,
            personalOffsets = listOf(ReminderOffset(1, 1440, enabled = true)),
            adminOffsets = listOf(60, 30),
            now = now,
        )
        assertEquals(listOf(30L), triggers.map { it.offsetMinutes })
        assertEquals(dueMs - 30 * 60_000L, triggers.single().triggerAt)
    }

    @Test
    fun `admin offsets respect reminders off and notice eligibility`() {
        val withAdmin = notice().copy(adminReminderOffsets = listOf(30, 60))
        assertTrue(ReminderPolicy.shouldRemind(withAdmin, settings()))
        assertFalse(ReminderPolicy.shouldRemind(withAdmin, settings(enabled = false)))
        assertFalse(
            ReminderPolicy.shouldRemind(
                withAdmin.copy(relevance = NoticeRelevance.NOT_YOURS),
                settings(),
            ),
        )
        assertFalse(
            ReminderPolicy.shouldRemind(
                withAdmin.copy(relevance = NoticeRelevance.NEEDS_REVIEW),
                settings(includeNeedsReview = false),
            ),
        )
        assertTrue(
            ReminderPolicy.shouldRemind(
                withAdmin.copy(relevance = NoticeRelevance.NEEDS_REVIEW),
                settings(includeNeedsReview = true),
            ),
        )
    }

    @Test
    fun `missing deadline yields no triggers even with admin offsets`() {
        assertTrue(ReminderPolicy.futureTriggers(null, DEFAULT_OFFSETS, listOf(30), 0L).isEmpty())
        assertTrue(ReminderPolicy.futureTriggers("", emptyList(), listOf(30), 0L).isEmpty())
        assertEquals(null, ReminderPolicy.expectedTrigger(null, 30))
    }

    @Test
    fun `huge admin offsets do not overflow trigger arithmetic`() {
        val due = "2026-12-17T15:00:00Z"
        assertEquals(null, ReminderPolicy.expectedTrigger(due, Long.MAX_VALUE))
        assertTrue(
            ReminderPolicy.futureTriggers(
                dueIso = due,
                personalOffsets = emptyList(),
                adminOffsets = listOf(Long.MAX_VALUE, 30),
                now = 0L,
            ).all { it.offsetMinutes == 30L },
        )
    }
}
