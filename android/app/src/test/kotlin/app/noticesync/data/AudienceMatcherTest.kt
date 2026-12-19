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
    fun `alphabetic group B matches only Group B profile`() {
        val profileB = AudienceProfile("CSE", 2024, "B", GroupType.ALPHABET, "B")
        val profile2 = AudienceProfile("CSE", 2024, "B", GroupType.NUMBER, "2")

        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Practical exam for Group B students", profileB).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Practical exam for Group B students", profile2).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Practical exam for Group 2 students", profileB).relevance,
        )
        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Practical exam for Group 2 students", profile2).relevance,
        )
    }

    @Test
    fun `combined group label B over 2 is always ambiguous and never assumed`() {
        val profileB = AudienceProfile("CSE", 2024, "B", GroupType.ALPHABET, "B")
        val profile2 = AudienceProfile("CSE", 2024, "B", GroupType.NUMBER, "2")

        for (profile in listOf(profileB, profile2)) {
            val result = AudienceMatcher.evaluate("Practical exam for Group B/2 is on 26 Dec", profile)
            assertEquals(NoticeRelevance.NEEDS_REVIEW, result.relevance)
            assertTrue(result.flags.any { it.contains("combined group label") })
        }
        val bare = AudienceMatcher.evaluate("B/2 students only", profileB)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, bare.relevance)
    }

    @Test
    fun `section and group stay separate during matching`() {
        val profile = AudienceProfile("CSE", 2024, "B", GroupType.ALPHABET, "B")

        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Section B Group B students", profile).relevance,
        )
        // Matching group cannot override a different section.
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section A Group B students", profile).relevance,
        )
        // Matching section cannot override a different group.
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section B Group 2 students", profile).relevance,
        )
        assertEquals(
            NoticeRelevance.NEEDS_REVIEW,
            AudienceMatcher.evaluate("Section B Group B/2 students", profile).relevance,
        )
    }

    @Test
    fun `numeric section 5 matches only section 5 independently of group`() {
        val section5Group5 = AudienceProfile("CSE", 2024, "5", GroupType.NUMBER, "5")
        val sectionEGroup2 = AudienceProfile("CSE", 2024, "E", GroupType.NUMBER, "2")

        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Section 5 students only", section5Group5).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section 6 students only", section5Group5).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section 5 students only", sectionEGroup2).relevance,
        )
        assertEquals(
            "Section 5",
            AudienceMatcher.extractLabel("Section 5 students only", section5Group5),
        )
        // Leading zeros in a written section compare canonically with saved 5.
        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Section 05 students only", section5Group5).relevance,
        )

        // Group 5 matches Group 5, not Group 2 or Group E.
        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Group 5 students only", section5Group5).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Group 2 students only", section5Group5).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Group 5 students only", sectionEGroup2).relevance,
        )
        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Section E Group 2 students", sectionEGroup2).relevance,
        )
        assertEquals(
            NoticeRelevance.FOR_YOU,
            AudienceMatcher.evaluate("Section 5 Group 5 students", section5Group5).relevance,
        )
        // Matching section cannot override a different group and vice versa.
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section 5 Group 2 students", section5Group5).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section E Group 5 students", sectionEGroup2).relevance,
        )
        assertEquals(
            NoticeRelevance.NOT_YOURS,
            AudienceMatcher.evaluate("Section 6 Group 5 students", section5Group5).relevance,
        )
    }

    @Test
    fun `profile without a group does not match group targeted notice`() {
        val result = AudienceMatcher.evaluate("Only for Group B students", profile)
        assertEquals(NoticeRelevance.NOT_YOURS, result.relevance)
        assertTrue(result.flags.any { it.contains("different group") })
    }

    @Test
    fun `reference line and all section phrasing do not poison audience`() {
        val text = """
            Ref: GEC/ACAD/2026/118
            All Section B students are informed that the library will remain open until 9:00 PM.
        """.trimIndent()
        assertEquals("Section B", AudienceMatcher.extractLabel(text, profile))
        assertEquals(NoticeRelevance.FOR_YOU, AudienceMatcher.evaluate("Section B", profile).relevance)
        assertEquals(NoticeRelevance.FOR_YOU, AudienceMatcher.evaluate("All Section B students", profile).relevance)
        assertEquals("Section B", AudienceMatcher.extractLabel("All Section B students", profile))
    }

    @Test
    fun `groups B and 2 both preserve type in extracted audience label`() {
        assertEquals(
            "Section B / Group B",
            AudienceMatcher.extractLabel("Section B Group B students", null),
        )
        assertEquals(
            "Section B / Group 2",
            AudienceMatcher.extractLabel("Section B Group 2 students", null),
        )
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
