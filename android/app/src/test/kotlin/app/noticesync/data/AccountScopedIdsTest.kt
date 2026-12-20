package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountScopedIdsTest {

    @Test
    fun `reminder schedule ids remain stable and are scoped by composite primary key`() {
        assertEquals("notice-1-30", reminderScheduleId("notice-1", 30))
        assertEquals("notice-1-1440", reminderScheduleId("notice-1", 1440))
    }

    @Test
    fun `reminder request codes differ across accounts for the same notice and offset`() {
        val userA = reminderRequestCode("user-a", "shared-notice", 30)
        val userB = reminderRequestCode("user-b", "shared-notice", 30)
        assertNotEquals(userA, userB)
        assertTrue(userA in 0 until 100_000)
        assertTrue(userB in 0 until 100_000)
        assertEquals(userA, reminderRequestCode("user-a", "shared-notice", 30))
        assertNotEquals(userA, reminderRequestCode("user-a", "shared-notice", 60))
        assertNotEquals(userA, reminderRequestCode("user-a", "other-notice", 30))
    }

    @Test
    fun `scoped request codes and notification ids differ across accounts and stay in range`() {
        val codeA = scopedRequestCode("user-a", "open-notice:n1")
        val codeB = scopedRequestCode("user-b", "open-notice:n1")
        assertNotEquals(codeA, codeB)
        assertTrue(codeA in 0 until 100_000)
        assertTrue(codeB in 0 until 100_000)

        val idA = scopedNotificationId(20000, "user-a", "group-notice:n1")
        val idB = scopedNotificationId(20000, "user-b", "group-notice:n1")
        assertNotEquals(idA, idB)
        assertTrue(idA in 0 until 1_000_000)
        assertTrue(idB in 0 until 1_000_000)
        assertEquals(idA, scopedNotificationId(20000, "user-a", "group-notice:n1"))
        assertNotEquals(idA, scopedNotificationId(20000, "user-a", "group-notice:n2"))
    }

    @Test
    fun `sessionMatches requires the exact captured user and access token`() {
        assertTrue(sessionMatches("u1", "token-1", "u1", "token-1"))
        assertFalse(sessionMatches("u1", "token-1", "u2", "token-1"))
        assertFalse(sessionMatches("u1", "token-1", "u1", "token-2"))
        assertFalse(sessionMatches("u1", "token-1", null, null))
        assertFalse(sessionMatches("u1", "token-1", "", "token-1"))
        assertFalse(sessionMatches("u1", "token-1", "u1", ""))
        assertFalse(sessionMatches(null, "token-1", null, "token-1"))
        assertFalse(sessionMatches("", "", "", ""))
    }
}
