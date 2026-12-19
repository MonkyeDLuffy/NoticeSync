package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcademicGroupTest {

    @Test
    fun `normalizes alphabetic and numeric group values`() {
        assertEquals("B", AcademicGroup.normalizeValue(GroupType.ALPHABET, " b "))
        assertEquals("AA", AcademicGroup.normalizeValue(GroupType.ALPHABET, "aa"))
        assertEquals("2", AcademicGroup.normalizeValue(GroupType.NUMBER, " 02 "))
        assertEquals("10", AcademicGroup.normalizeValue(GroupType.NUMBER, "10"))
        assertNull(AcademicGroup.normalizeValue(GroupType.NONE, "B"))
    }

    @Test
    fun `rejects invalid group values and reports validation messages`() {
        assertNull(AcademicGroup.normalizeValue(GroupType.ALPHABET, "2"))
        assertNull(AcademicGroup.normalizeValue(GroupType.ALPHABET, "B2"))
        assertNull(AcademicGroup.normalizeValue(GroupType.ALPHABET, "ABCDEFGHIJK"))
        assertNull(AcademicGroup.normalizeValue(GroupType.NUMBER, "0"))
        assertNull(AcademicGroup.normalizeValue(GroupType.NUMBER, "B"))
        assertNull(AcademicGroup.normalizeValue(GroupType.NUMBER, "10000"))
        assertEquals("Enter a group value", AcademicGroup.validationError(GroupType.NUMBER, " "))
        assertNotNull(AcademicGroup.validationError(GroupType.ALPHABET, "2"))
        assertNotNull(AcademicGroup.validationError(GroupType.NUMBER, "B"))
        assertNull(AcademicGroup.validationError(GroupType.NUMBER, "2"))
        assertNull(AcademicGroup.validationError(GroupType.NONE, null))
    }

    @Test
    fun `canonical legacy mirror is only for typed groups`() {
        assertEquals("Group B", AcademicGroup.canonicalLabGroup(GroupType.ALPHABET, "b"))
        assertEquals("Group 2", AcademicGroup.canonicalLabGroup(GroupType.NUMBER, "02"))
        assertNull(AcademicGroup.canonicalLabGroup(GroupType.NONE, "B"))
        assertNull(AcademicGroup.canonicalLabGroup(GroupType.ALPHABET, "2"))
    }

    @Test
    fun `parses simple legacy lab_group values but never combined labels`() {
        assertEquals(GroupType.ALPHABET to "B", AcademicGroup.parseLegacyLabGroup("Group B"))
        assertEquals(GroupType.ALPHABET to "B", AcademicGroup.parseLegacyLabGroup("b"))
        assertEquals(GroupType.ALPHABET to "D", AcademicGroup.parseLegacyLabGroup("Alphabet D"))
        assertEquals(GroupType.NUMBER to "2", AcademicGroup.parseLegacyLabGroup("Group 2"))
        assertEquals(GroupType.NUMBER to "2", AcademicGroup.parseLegacyLabGroup("02"))
        assertEquals(GroupType.NUMBER to "12", AcademicGroup.parseLegacyLabGroup("Number 12"))
        assertNull(AcademicGroup.parseLegacyLabGroup("B/2"))
        assertNull(AcademicGroup.parseLegacyLabGroup("Group B/2"))
        assertNull(AcademicGroup.parseLegacyLabGroup("Group B2"))
        assertNull(AcademicGroup.parseLegacyLabGroup(""))
    }

    @Test
    fun `stored group resolution prefers typed fields and falls back for old profiles`() {
        val typed = AcademicGroup.resolveStoredGroup(
            hasTypedGroup = true,
            storedType = "NUMBER",
            storedValue = "02",
            legacyLabGroup = "B/2",
        )
        assertEquals(AcademicGroup.StoredGroup(GroupType.NUMBER, "2"), typed)

        // Explicit NONE is authoritative even if old text is still present.
        val cleared = AcademicGroup.resolveStoredGroup(
            hasTypedGroup = true,
            storedType = "NONE",
            storedValue = null,
            legacyLabGroup = "Group B",
        )
        assertEquals(AcademicGroup.StoredGroup(GroupType.NONE, null), cleared)

        val legacy = AcademicGroup.resolveStoredGroup(
            hasTypedGroup = false,
            storedType = null,
            storedValue = null,
            legacyLabGroup = "Group B",
        )
        assertEquals(AcademicGroup.StoredGroup(GroupType.ALPHABET, "B"), legacy)

        val combined = AcademicGroup.resolveStoredGroup(
            hasTypedGroup = false,
            storedType = null,
            storedValue = null,
            legacyLabGroup = "B/2",
        )
        assertEquals(AcademicGroup.StoredGroup(GroupType.NONE, null), combined)
    }

    @Test
    fun `section formats normalize validate infer and display clearly`() {
        assertEquals("5", AcademicGroup.normalizeValue(GroupType.NUMBER, "05"))
        assertEquals("E", AcademicGroup.normalizeValue(GroupType.ALPHABET, "e"))
        assertNotNull(AcademicGroup.sectionValidationError(GroupType.NUMBER, "E"))
        assertNotNull(AcademicGroup.sectionValidationError(GroupType.ALPHABET, "5"))
        assertNull(AcademicGroup.sectionValidationError(GroupType.NUMBER, "5"))
        assertNull(AcademicGroup.sectionValidationError(GroupType.ALPHABET, "E"))
        assertEquals(GroupType.NUMBER, AcademicGroup.inferSectionType("05"))
        assertEquals(GroupType.ALPHABET, AcademicGroup.inferSectionType("e"))
        assertEquals("Number · 5", AcademicGroup.sectionDisplayLabel("05"))
        assertEquals("Alphabet · E", AcademicGroup.sectionDisplayLabel("e"))
        assertEquals("A-1 (legacy)", AcademicGroup.sectionDisplayLabel("A-1"))
        assertEquals("5", AcademicGroup.normalizeSection("05"))
        assertEquals("E", AcademicGroup.normalizeSection(" e "))
        assertEquals("A-1", AcademicGroup.normalizeSection("a-1"))
    }

    @Test
    fun `display labels show group type and preserve legacy text`() {
        assertEquals("Number · 2", AcademicGroup.displayLabel(GroupType.NUMBER, "2"))
        assertEquals("Alphabet · B", AcademicGroup.displayLabel(GroupType.ALPHABET, "b"))
        assertEquals("No group", AcademicGroup.displayLabel(GroupType.NONE, null))
        assertEquals("B/2 (legacy)", AcademicGroup.displayLabel(GroupType.NONE, null, "B/2"))
        assertEquals("Number group 2", AcademicGroup.headerLabel(GroupType.NUMBER, "2"))
        assertEquals("Alphabet group B", AcademicGroup.headerLabel(GroupType.ALPHABET, "b"))
        assertEquals("B/2", AcademicGroup.headerLabel(GroupType.NONE, null, "B/2"))
        assertNull(AcademicGroup.headerLabel(GroupType.NONE, null))
    }

    @Test
    fun `profile context mapping round trips section and group separately`() {
        val numberProfile = AudienceProfile(
            courseBranch = "CSE",
            batchYear = 2024,
            section = "B",
            groupType = GroupType.NUMBER,
            groupValue = "02",
        )
        val numberEntity = numberProfile.toContextEntity("user-1", 123L)
        assertEquals("B", numberEntity.section)
        assertEquals("NUMBER", numberEntity.groupType)
        assertEquals("2", numberEntity.groupValue)
        assertEquals(
            AudienceProfile("CSE", 2024, "B", GroupType.NUMBER, "2"),
            numberEntity.toAudienceProfile(),
        )

        val alphabetProfile = AudienceProfile(
            courseBranch = "CSE",
            batchYear = 2024,
            section = "A",
            groupType = GroupType.ALPHABET,
            groupValue = "b",
        )
        val alphabetEntity = alphabetProfile.toContextEntity("user-2", 456L)
        assertEquals(
            AudienceProfile("CSE", 2024, "A", GroupType.ALPHABET, "B"),
            alphabetEntity.toAudienceProfile(),
        )

        // Invalid stored value collapses to NONE rather than guessing.
        val invalid = AudienceProfile(
            courseBranch = "CSE",
            batchYear = 2024,
            section = "A",
            groupType = GroupType.ALPHABET,
            groupValue = "2",
        )
        val invalidEntity = invalid.toContextEntity("user-3", 789L)
        assertEquals("NONE", invalidEntity.groupType)
        assertNull(invalidEntity.groupValue)
        assertNull(
            ProfileContextEntity(
                userId = "u",
                courseBranch = "",
                batchYear = 2024,
                section = "A",
                updatedAt = 0L,
            ).toAudienceProfile(),
        )
    }

    @Test
    fun `audience profile from profile keeps group fields`() {
        val profile = Profile(
            id = "u1",
            fullName = "Student",
            username = "student",
            college = "VGU",
            courseBranch = "CSE",
            batchYear = 2024,
            semester = 5,
            section = "B",
            labGroup = "Group 2",
            rollNumber = null,
            erpNumber = null,
            role = "student",
            nid = "NS-ABCDEFGH",
            canPublish = false,
            publishTargets = emptyList(),
            groupType = GroupType.NUMBER,
            groupValue = "2",
        )
        assertEquals(
            AudienceProfile("CSE", 2024, "B", GroupType.NUMBER, "2"),
            AudienceProfile.from(profile),
        )
    }

    @Test
    fun `review flags encode and decode cleanly without duplicates`() {
        val encoded = encodeReviewFlags(
            listOf("  Check   dates  ", "Check dates", "", "  ", "OCR text needs review"),
        )
        assertEquals("Check dates\nOCR text needs review", encoded)
        assertEquals(listOf("Check dates", "OCR text needs review"), decodeReviewFlags(encoded))
        assertTrue(decodeReviewFlags("").isEmpty())
    }

    @Test
    fun `personal notice entity round trip keeps review flags and fields`() {
        val notice = PersonalNotice(
            id = "n1",
            userId = "u1",
            title = "Title",
            body = "Body",
            originalText = "Original",
            intendedAudience = "Section B",
            deadlineIso = "2026-12-18T10:30:00Z",
            relevance = NoticeRelevance.NEEDS_REVIEW,
            reviewDecision = ReviewDecision.NONE,
            source = PersonalNoticeSource.PDF,
            sourceName = "notice.pdf",
            createdAt = 1L,
            updatedAt = 2L,
            reviewFlags = listOf("Check dates", "OCR text needs review"),
        )
        val restored = notice.toEntity().toModel()
        assertEquals(notice, restored)
        assertTrue(restored.reviewFlags.size == 2)
    }

    @Test
    fun `profile change recalculates unreviewed notices but preserves manual decisions`() {
        val sectionB = AudienceProfile("CSE", 2024, "B", GroupType.NUMBER, "2")
        val groupB = AudienceProfile("CSE", 2024, "A", GroupType.ALPHABET, "B")

        // Unreviewed notice is re-evaluated against the new profile.
        val before = recalculatedRelevanceForProfile(
            ReviewDecision.NONE,
            "Group 2",
            sectionB,
        )
        val after = recalculatedRelevanceForProfile(
            ReviewDecision.NONE,
            "Group 2",
            groupB,
        )
        assertEquals(NoticeRelevance.FOR_YOU, before)
        assertEquals(NoticeRelevance.NOT_YOURS, after)

        // Combined labels stay ambiguous under either profile.
        assertEquals(
            NoticeRelevance.NEEDS_REVIEW,
            recalculatedRelevanceForProfile(ReviewDecision.NONE, "Group B/2", groupB),
        )

        // Saved manual decisions are never flipped by recalculation.
        assertNull(recalculatedRelevanceForProfile(ReviewDecision.FOR_ME, "Group 2", groupB))
        assertNull(recalculatedRelevanceForProfile(ReviewDecision.NOT_FOR_ME, "Group B", groupB))
        assertFalse(GroupType.ALPHABET == GroupType.NUMBER)
    }
}
