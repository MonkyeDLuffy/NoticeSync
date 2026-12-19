package app.noticesync

import app.noticesync.data.GroupHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupHistoryEntryTest {

    private fun entry(
        sendToAll: Boolean = false,
        audienceLabel: String? = null,
        intendedAudience: String = "",
    ) = GroupHistoryEntry(
        id = "n1",
        groupId = "g1",
        groupName = "CS Group",
        title = "Practical exam",
        intendedAudience = intendedAudience,
        audienceLabel = audienceLabel,
        deadline = null,
        sendToAll = sendToAll,
        createdAt = "2026-12-18T10:00:00Z",
        recipientCount = 2,
    )

    @Test
    fun `send to all is labeled Send to all even with a stale audience label`() {
        val entry = entry(
            sendToAll = true,
            audienceLabel = "Group B/2",
            intendedAudience = "Group B/2",
        )
        assertEquals("Send to all", entry.audienceDisplay)
    }

    @Test
    fun `targeted entry shows its configured audience label`() {
        val entry = entry(
            sendToAll = false,
            audienceLabel = "Group B/2",
            intendedAudience = "Some other text",
        )
        assertEquals("Group B/2", entry.audienceDisplay)
    }

    @Test
    fun `targeted entry falls back to intended audience when no label is stored`() {
        val entry = entry(
            sendToAll = false,
            audienceLabel = null,
            intendedAudience = "Group A",
        )
        assertEquals("Group A", entry.audienceDisplay)
    }

    @Test
    fun `entry with neither label nor audience is still labeled Targeted`() {
        val entry = entry(
            sendToAll = false,
            audienceLabel = null,
            intendedAudience = "   ",
        )
        assertEquals("Targeted", entry.audienceDisplay)
    }
}
