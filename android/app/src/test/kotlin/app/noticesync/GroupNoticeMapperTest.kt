package app.noticesync

import app.noticesync.data.NoticeRelevance
import app.noticesync.data.PersonalNoticeSource
import app.noticesync.data.ReceivedGroupNotice
import app.noticesync.data.ReminderOffset
import app.noticesync.data.ReminderPolicy
import app.noticesync.data.ReminderSettings
import app.noticesync.data.ReviewDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupNoticeMapperTest {

    private fun serverNotice(
        audienceLabel: String? = "Group B/2",
        sendToAll: Boolean = false,
        deadline: String? = "2026-12-26T09:00:00Z",
        intendedAudience: String = "Students",
        reminderOffsets: List<Long> = emptyList(),
    ) = ReceivedGroupNotice(
        id = "notice-1",
        groupId = "group-1",
        groupName = "CS Group B",
        senderId = "admin-1",
        senderUsername = "admin",
        title = "Practical exam",
        body = "Bring record book.",
        originalText = "Original text",
        intendedAudience = intendedAudience,
        audienceLabel = audienceLabel,
        deadline = deadline,
        sendToAll = sendToAll,
        createdAt = "2026-12-18T09:00:00Z",
        deliveredAt = "2026-12-18T09:00:01Z",
        reminderOffsets = reminderOffsets,
    )

    @Test
    fun `delivered group notice maps to For you with source group name`() {
        val mapped = GroupNoticeMapper.toPersonalNotice(
            notice = serverNotice(),
            userId = "student-1",
            now = 1_700_000_000_000L,
        )
        assertEquals("student-1", mapped.userId)
        assertEquals("CS Group B", mapped.sourceName)
        assertEquals(PersonalNoticeSource.GROUP, mapped.source)
        assertEquals(NoticeRelevance.FOR_YOU, mapped.relevance)
        assertEquals(ReviewDecision.FOR_ME, mapped.reviewDecision)
        assertEquals("Students", mapped.intendedAudience)
        assertEquals("2026-12-26T09:00:00Z", mapped.deadlineIso)
        assertTrue(mapped.adminReminderOffsets.isEmpty())
        assertEquals(
            NoticeDateHelper.parseIsoUtc("2026-12-18T09:00:00Z")?.time,
            mapped.createdAt,
        )
        assertNotNull(NoticeDateHelper.parseIsoUtc(mapped.deadlineIso))
    }

    @Test
    fun `send to all notice without label falls back to all group members audience`() {
        val mapped = GroupNoticeMapper.toPersonalNotice(
            notice = serverNotice(
                audienceLabel = null,
                sendToAll = true,
                deadline = null,
                intendedAudience = "",
            ),
            userId = "student-1",
            now = 123L,
        )
        assertEquals("All group members", mapped.intendedAudience)
        assertEquals(null, mapped.deadlineIso)
        assertEquals(123L, mapped.updatedAt)
    }

    @Test
    fun `mapped notice with future deadline is reminder eligible`() {
        val mapped = GroupNoticeMapper.toPersonalNotice(
            notice = serverNotice(deadline = "2026-12-26T09:00:00Z"),
            userId = "student-1",
            now = NoticeDateHelper.parseIsoUtc("2026-12-18T09:00:00Z")!!.time,
        )
        val settings = ReminderSettings(
            userId = "student-1",
            remindersEnabled = true,
            includeNeedsReview = false,
            offsets = listOf(ReminderOffset(1, 60, true)),
        )
        assertTrue(ReminderPolicy.shouldRemind(mapped, settings))
        val triggers = ReminderPolicy.futureTriggers(
            dueIso = mapped.deadlineIso,
            offsets = settings.offsets,
            now = NoticeDateHelper.parseIsoUtc("2026-12-18T09:00:00Z")!!.time,
        )
        assertEquals(1, triggers.size)
        assertEquals(60, triggers.first().offsetMinutes)
    }

    @Test
    fun `mapped admin offset list is normalized and sorted`() {
        val mapped = GroupNoticeMapper.toPersonalNotice(
            notice = serverNotice(reminderOffsets = listOf(60, 30, 60, 0, -5)),
            userId = "student-1",
            now = 123L,
        )
        assertEquals(listOf(30L, 60L), mapped.adminReminderOffsets)
    }

    @Test
    fun `mapped admin reminders merge with enabled student offsets into three schedules`() {
        val mapped = GroupNoticeMapper.toPersonalNotice(
            notice = serverNotice(
                deadline = "2026-12-26T09:00:00Z",
                reminderOffsets = listOf(60, 30),
            ),
            userId = "student-1",
            now = NoticeDateHelper.parseIsoUtc("2026-12-18T09:00:00Z")!!.time,
        )
        val settings = ReminderSettings(
            userId = "student-1",
            remindersEnabled = true,
            includeNeedsReview = false,
            offsets = listOf(
                ReminderOffset(1, 1440, true),
                ReminderOffset(2, 30, true),
                ReminderOffset(3, 300, false),
            ),
        )
        val triggers = ReminderPolicy.futureTriggers(
            dueIso = mapped.deadlineIso,
            personalOffsets = settings.offsets,
            adminOffsets = mapped.adminReminderOffsets,
            now = NoticeDateHelper.parseIsoUtc("2026-12-18T09:00:00Z")!!.time,
        )
        assertEquals(listOf(1440L, 60L, 30L), triggers.map { it.offsetMinutes })
        assertEquals(3, triggers.map { it.triggerAt }.distinct().size)
    }
}
