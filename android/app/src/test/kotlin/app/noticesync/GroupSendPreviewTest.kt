package app.noticesync

import app.noticesync.data.GroupLabel
import app.noticesync.data.GroupMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupSendPreviewTest {

    private val labels = listOf(
        GroupLabel("Group A", listOf("A")),
        GroupLabel("Group B/2", listOf("B/2", "B2")),
    )

    private val members = listOf(
        GroupMember("admin", "Admin", "admin", "NS-AAAAAAAA", "admin", null),
        GroupMember("b1", "Bob", "bob", "NS-BBBBBBBB", "member", "Group B/2"),
        GroupMember("b2", "Cara", "cara", "NS-CCCCCCCC", "member", "Group B/2"),
        GroupMember("a1", "Dan", "dan", "NS-DDDDDDDD", "member", "Group A"),
    )

    private fun state(
        text: String,
        extracted: String = "",
        selectedLabel: String? = null,
        sendToAll: Boolean = false,
    ) = GroupSendUiState(
        groupId = "g1",
        groupName = "CS Group",
        labels = labels,
        members = members,
        loadingGroup = false,
        title = "Practical exam",
        body = "Short summary",
        originalText = text,
        intendedAudience = extracted,
        extractedAudience = extracted,
        deadlineIso = "2026-12-26T09:00:00Z",
        selectedLabel = selectedLabel,
        sendToAll = sendToAll,
        clientKey = "key",
        hasDraft = true,
    )

    @Test
    fun `unambiguous B over 2 match previews that label and its recipients`() {
        val preview = state(text = "Group B/2 practical on 26 Dec").preview()
        assertEquals("Group B/2", preview.effectiveLabel)
        assertEquals(2, preview.recipientCount)
        assertTrue(preview.canSend)
    }

    @Test
    fun `ambiguous text requires admin selection and cannot send`() {
        val preview = state(text = "Group A and Group B/2 combined lab").preview()
        assertNull(preview.effectiveLabel)
        assertEquals(0, preview.recipientCount)
        assertFalse(preview.canSend)
        assertTrue(preview.resolution.ambiguous)
    }

    @Test
    fun `unmatched text never widens and cannot send until selected`() {
        val unmatched = state(text = "All students attend the seminar").preview()
        assertNull(unmatched.effectiveLabel)
        assertEquals(0, unmatched.recipientCount)
        assertFalse(unmatched.canSend)

        val chosen = state(
            text = "All students attend the seminar",
            selectedLabel = "Group A",
        ).preview()
        assertEquals("Group A", chosen.effectiveLabel)
        assertEquals(1, chosen.recipientCount)
        assertTrue(chosen.canSend)
    }

    @Test
    fun `admin selection overrides an ambiguous resolver result`() {
        val preview = state(
            text = "Group A and Group B/2 combined lab",
            selectedLabel = "Group B/2",
        ).preview()
        assertEquals("Group B/2", preview.effectiveLabel)
        assertEquals(2, preview.recipientCount)
        assertTrue(preview.canSend)
    }

    @Test
    fun `send to all overrides label and counts every member`() {
        val preview = state(
            text = "All students attend the seminar",
            sendToAll = true,
        ).preview()
        assertNull(preview.effectiveLabel)
        assertEquals(4, preview.recipientCount)
        assertTrue(preview.canSend)
    }

    @Test
    fun `label with no assigned members disables send`() {
        val onlyEmpty = GroupSendUiState(
            groupId = "g1",
            groupName = "CS Group",
            labels = labels,
            members = listOf(members.first()),
            loadingGroup = false,
            title = "Exam",
            body = "Summary",
            intendedAudience = "Group A",
            extractedAudience = "Group A",
            clientKey = "key",
            hasDraft = true,
        )
        val preview = onlyEmpty.preview()
        assertEquals("Group A", preview.effectiveLabel)
        assertEquals(0, preview.recipientCount)
        assertFalse(preview.canSend)
    }
}
