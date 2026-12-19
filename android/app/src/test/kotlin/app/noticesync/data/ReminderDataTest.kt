package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderDataTest {

    @Test
    fun `normalizeReminderOffsetMinutes removes non positive duplicates and sorts`() {
        assertEquals(
            listOf(15L, 30L, 60L),
            normalizeReminderOffsetMinutes(listOf(60, 0, -30, 30, 60, 15)),
        )
        assertEquals(emptyList<Long>(), normalizeReminderOffsetMinutes(emptyList()))
    }

    @Test
    fun `admin offsets encode and decode as normalized csv`() {
        val encoded = encodeReminderOffsetMinutes(listOf(60, 30, 60, 0, -5))
        assertEquals("30,60", encoded)
        assertEquals(listOf(30L, 60L), decodeReminderOffsetMinutes(encoded))
        assertEquals(emptyList<Long>(), decodeReminderOffsetMinutes(null))
        assertEquals(emptyList<Long>(), decodeReminderOffsetMinutes(""))
        assertEquals(
            listOf(30L, 60L),
            decodeReminderOffsetMinutes("bad, 60, 30, , -1"),
        )
    }

    @Test
    fun `formatReminderOffset uses singular and plural day hour minute labels`() {
        assertEquals("1 day", formatReminderOffset(1440))
        assertEquals("2 days", formatReminderOffset(2880))
        assertEquals("1 hour", formatReminderOffset(60))
        assertEquals("5 hours", formatReminderOffset(300))
        assertEquals("30 minutes", formatReminderOffset(30))
        assertEquals("1 minute", formatReminderOffset(1))
        assertEquals("90 minutes", formatReminderOffset(90))
    }

    @Test
    fun `formatReminderOffsets orders longest first and dedupes`() {
        assertEquals(
            "1 day, 1 hour, 30 minutes",
            formatReminderOffsets(listOf(60, 1440, 30, 60)),
        )
        assertEquals("", formatReminderOffsets(emptyList()))
    }

    @Test
    fun `personal notice entity round trips normalized admin reminder offsets`() {
        val notice = PersonalNotice(
            id = "n1",
            userId = "u1",
            title = "Notice",
            body = "Body",
            originalText = null,
            intendedAudience = "Section A",
            deadlineIso = "2026-12-26T09:00:00Z",
            relevance = NoticeRelevance.FOR_YOU,
            reviewDecision = ReviewDecision.FOR_ME,
            source = PersonalNoticeSource.GROUP,
            sourceName = "CS Group",
            createdAt = 1L,
            updatedAt = 2L,
            adminReminderOffsets = listOf(60, 30, 60),
        )
        val entity = notice.toEntity()
        assertEquals("30,60", entity.adminReminderOffsets)
        assertEquals(listOf(30L, 60L), entity.toModel().adminReminderOffsets)
    }

    @Test
    fun `older notice rows decode with no admin reminder offsets`() {
        val notice = PersonalNotice(
            id = "n2",
            userId = "u1",
            title = "Old notice",
            body = "Body",
            originalText = null,
            intendedAudience = "Section A",
            deadlineIso = "2026-12-26T09:00:00Z",
            relevance = NoticeRelevance.FOR_YOU,
            reviewDecision = ReviewDecision.NONE,
            source = PersonalNoticeSource.MANUAL,
            sourceName = null,
            createdAt = 1L,
            updatedAt = 2L,
        )
        val entity = notice.toEntity()
        assertEquals("", entity.adminReminderOffsets)
        assertEquals(emptyList<Long>(), entity.toModel().adminReminderOffsets)
    }

    @Test
    fun `notification inbox trigger keys distinguish immediate and reminder entries`() {
        val immediate = NotificationInboxEntryEntity(
            id = "u1:n1:new",
            userId = "u1",
            noticeId = "n1",
            title = "Notice",
            dueIso = "2026-12-26T09:00:00Z",
            reminderAt = 100L,
            read = false,
            createdAt = 100L,
        )
        val countdown = NotificationInboxEntryEntity(
            id = "u1:n1:reminder:200",
            userId = "u1",
            noticeId = "n1",
            triggerKey = "reminder:200",
            title = "Notice",
            dueIso = "2026-12-26T09:00:00Z",
            reminderAt = 200L,
            read = false,
            createdAt = 200L,
        )
        assertEquals("new", immediate.toModel().triggerKey)
        assertEquals("reminder:200", countdown.toModel().triggerKey)
        assertEquals("u1:n1:new", immediate.toModel().id)
    }
}
