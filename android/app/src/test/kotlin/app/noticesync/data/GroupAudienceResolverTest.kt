package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupAudienceResolverTest {

    private val labels = listOf(
        GroupLabel("Group A", listOf("A")),
        GroupLabel("Group B", listOf("B")),
        GroupLabel("Group B/2", listOf("B/2", "B2")),
    )

    @Test
    fun `resolves B over 2 phrase against actual group configuration`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Practical exam for Group B/2 is on 26 Dec",
            extractedLabel = "",
            labels = labels,
        )
        assertEquals("Group B/2", result.label)
        assertFalse(result.ambiguous)
        assertFalse(result.needsSelection)
        assertEquals(listOf("Group B/2"), result.matchedLabels)
    }

    @Test
    fun `resolves alias case-insensitively`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Practical for b2 on Monday",
            extractedLabel = "",
            labels = labels,
        )
        assertEquals("Group B/2", result.label)
        assertFalse(result.ambiguous)
    }

    @Test
    fun `longer B over 2 label beats shorter Group B mention at same span`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Exam for Group B/2 students",
            extractedLabel = "",
            labels = listOf(GroupLabel("Group B"), GroupLabel("Group B/2", listOf("B/2"))),
        )
        assertEquals("Group B/2", result.label)
        assertFalse(result.ambiguous)
    }

    @Test
    fun `two distinct labels in text is ambiguous and requires selection`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Group A and Group B/2 have a combined lab",
            extractedLabel = "",
            labels = labels,
        )
        assertNull(result.label)
        assertTrue(result.ambiguous)
        assertTrue(result.needsSelection)
        assertEquals(setOf("Group A", "Group B/2"), result.matchedLabels.toSet())
    }

    @Test
    fun `no matching label requires explicit selection and never widens`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "All students should attend the seminar",
            extractedLabel = "",
            labels = labels,
        )
        assertNull(result.label)
        assertFalse(result.ambiguous)
        assertTrue(result.needsSelection)
    }

    @Test
    fun `extracted label exact match resolves when source text has no label words`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Exam on Friday",
            extractedLabel = "Group A",
            labels = labels,
        )
        assertEquals("Group A", result.label)
        assertFalse(result.needsSelection)
    }

    @Test
    fun `extracted label conflicting with text label is ambiguous`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Group A exam",
            extractedLabel = "Group B",
            labels = labels,
        )
        assertNull(result.label)
        assertTrue(result.ambiguous)
    }

    @Test
    fun `empty label configuration requires selection`() {
        val result = GroupAudienceResolver.resolve(
            sourceText = "Group B/2 exam",
            extractedLabel = "",
            labels = emptyList(),
        )
        assertNull(result.label)
        assertTrue(result.needsSelection)
    }

    @Test
    fun `recipient count never widens for null label and counts send to all`() {
        val members = listOf(
            GroupMember("1", "Admin", "admin", "NS-AAAAAAAA", "admin", null),
            GroupMember("2", "Bob", "bob", "NS-BBBBBBBB", "member", "Group B/2"),
            GroupMember("3", "Carol", "carol", "NS-CCCCCCCC", "member", "Group A"),
            GroupMember("4", "Dan", "dan", "NS-DDDDDDDD", "member", "Group B/2"),
        )
        assertEquals(0, GroupAudienceResolver.recipientCount(members, null, false))
        assertEquals(2, GroupAudienceResolver.recipientCount(members, "Group B/2", false))
        assertEquals(4, GroupAudienceResolver.recipientCount(members, null, true))
    }
}
