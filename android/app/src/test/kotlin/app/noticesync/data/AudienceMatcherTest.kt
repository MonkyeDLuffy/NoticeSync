package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudienceMatcherTest {

    private val profile = AudienceProfile(
        courseBranch = "CSE",
        batchYear = 2024,
        section = "B",
    )

    @Test
    fun `matching section is for you`() {
        val result = AudienceMatcher.evaluate("Section B students only", profile)
        assertEquals(NoticeRelevance.FOR_YOU, result.relevance)
    }

    @Test
    fun `other section is not yours`() {
        val result = AudienceMatcher.evaluate("This applies to Section A only", profile)
        assertEquals(NoticeRelevance.NOT_YOURS, result.relevance)
    }

    @Test
    fun `missing audience needs review`() {
        val result = AudienceMatcher.evaluate("", profile)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, result.relevance)
    }

    @Test
    fun `unclear audience needs review`() {
        val result = AudienceMatcher.evaluate("For students", profile)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, result.relevance)
    }

    @Test
    fun `matching class code and section is for you`() {
        val result = AudienceMatcher.evaluate("CSE-2024 / Section B", profile)
        assertEquals(NoticeRelevance.FOR_YOU, result.relevance)
    }

    @Test
    fun `different batch is not yours`() {
        val result = AudienceMatcher.evaluate("CSE-2023 / Section B", profile)
        assertEquals(NoticeRelevance.NOT_YOURS, result.relevance)
    }

    @Test
    fun `different course is not yours`() {
        val result = AudienceMatcher.evaluate("ECE-2024 / Section B", profile)
        assertEquals(NoticeRelevance.NOT_YOURS, result.relevance)
    }

    @Test
    fun `all students is for you`() {
        val result = AudienceMatcher.evaluate("All students", profile)
        assertEquals(NoticeRelevance.FOR_YOU, result.relevance)
    }

    @Test
    fun `extracts a readable audience label`() {
        val label = AudienceMatcher.extractLabel(
            "Notice for CSE-2024 / Section B",
            profile,
        )
        assertEquals("CSE-2024 / Section B", label)
    }

    @Test
    fun `month name is not treated as a class code`() {
        val label = AudienceMatcher.extractLabel(
            "The lab has moved for Section A on 19 December 2026.",
            profile,
        )
        assertEquals("Section A", label)
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate(label, profile).relevance,
        )
    }

    @Test
    fun `matching section with a date is still for you`() {
        val result = AudienceMatcher.evaluate(
            "Section B lab on 19 December 2026 at 10:30 AM",
            profile,
        )
        assertEquals(NoticeRelevance.FOR_YOU, result.relevance)
    }

    @Test
    fun `incomplete profile always needs review`() {
        val result = AudienceMatcher.evaluate(
            "Section B",
            AudienceProfile(courseBranch = "", batchYear = 0, section = ""),
        )
        assertEquals(NoticeRelevance.NEEDS_REVIEW, result.relevance)
        assertTrue(result.flags.any { it.contains("profile") })
    }

    @Test
    fun `offsets survive entity round trip`() {
        val json = "[{\"id\":1,\"minutes\":1440,\"enabled\":true}," +
            "{\"id\":2,\"minutes\":300,\"enabled\":true}," +
            "{\"id\":3,\"minutes\":30,\"enabled\":true}," +
            "{\"id\":4,\"minutes\":1,\"enabled\":true}," +
            "{\"id\":5,\"minutes\":5,\"enabled\":true}," +
            "{\"id\":6,\"minutes\":3,\"enabled\":true}," +
            "{\"id\":7,\"minutes\":2,\"enabled\":true}]"
        val entity = ReminderSettingsEntity(
            userId = "u1",
            remindersEnabled = true,
            includeNeedsReview = false,
            offsetsJson = json,
            updatedAt = 123L,
        )
        val settings = entity.toModel()
        assertEquals(7, settings.offsets.size)
        assertEquals(1440L, settings.offsets[0].minutes)
        assertEquals(300L, settings.offsets[1].minutes)
        assertEquals(30L, settings.offsets[2].minutes)
        assertEquals(1L, settings.offsets[3].minutes)
        assertEquals(5L, settings.offsets[4].minutes)
        assertEquals(3L, settings.offsets[5].minutes)
        assertEquals(2L, settings.offsets[6].minutes)
        assertTrue(settings.offsets.all { it.enabled })
    }
}
