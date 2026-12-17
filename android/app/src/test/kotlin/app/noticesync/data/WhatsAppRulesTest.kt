package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppRulesTest {

    @Test
    fun skipsSummaryAndAttachmentPlaceholders() {
        assertTrue(WhatsAppRules.isSummaryText("3 new messages from 2 chats"))
        assertTrue(WhatsAppRules.isSummaryText("2 messages from CSE group"))
        assertTrue(WhatsAppRules.isAttachmentPlaceholder("📷 Photo"))
        assertTrue(WhatsAppRules.isAttachmentPlaceholder("🎤 Voice message (0:12)"))
        assertTrue(WhatsAppRules.isAttachmentPlaceholder("📄 Document: notes.pdf"))
        assertTrue(WhatsAppRules.isAttachmentPlaceholder("Sticker"))
        assertTrue(WhatsAppRules.isAttachmentPlaceholder("This message was deleted"))

        assertFalse(WhatsAppRules.isReadableText("📷 Photo"))
        assertFalse(WhatsAppRules.isReadableText("3 new messages from 2 chats"))
        assertFalse(WhatsAppRules.isReadableText("🎉🎉"))
        assertFalse(WhatsAppRules.isReadableText("   "))
    }

    @Test
    fun recognisesNoticeLikeMessages() {
        assertTrue(WhatsAppRules.isNoticeLike("Submit DBMS assignment by 20 Dec 2026 5:00 pm in Room 204"))
        assertTrue(WhatsAppRules.isNoticeLike("Class test tomorrow at 10 am"))
        assertTrue(WhatsAppRules.isNoticeLike("Notice: Section B lecture moved to Lab 3"))
        assertTrue(WhatsAppRules.isNoticeLike("Please fill the form https://forms.gle/abc"))
        assertFalse(WhatsAppRules.isNoticeLike("ok thanks"))
        assertFalse(WhatsAppRules.isNoticeLike("haha"))
        assertFalse(WhatsAppRules.isNoticeLike("Good morning everyone"))
        assertFalse(WhatsAppRules.isNoticeLike("See you tomorrow"))
    }

    @Test
    fun flagsSameNameChatsAsAmbiguous() {
        val chats = listOf(
            WhatsAppChatIdentity("id:1@g.us", "CSE 2026", WhatsAppChatType.GROUP),
            WhatsAppChatIdentity("id:2@g.us", "CSE 2026", WhatsAppChatType.GROUP),
            WhatsAppChatIdentity("id:3@s.whatsapp.net", "CSE 2026", WhatsAppChatType.DIRECT),
        )
        val ambiguous = WhatsAppRules.findAmbiguousChatKeys(chats)
        assertEquals(setOf("id:1@g.us", "id:2@g.us"), ambiguous)
    }

    @Test
    fun doesNotFlagDifferentTypeWithSameName() {
        val chats = listOf(
            WhatsAppChatIdentity("id:1@g.us", "Family", WhatsAppChatType.GROUP),
            WhatsAppChatIdentity("id:2@s.whatsapp.net", "Family", WhatsAppChatType.DIRECT),
        )
        assertTrue(WhatsAppRules.findAmbiguousChatKeys(chats).isEmpty())
    }

    @Test
    fun messageKeyDeduplicatesSameMessageAcrossUpdatesButNotLaterMessages() {
        val first = WhatsAppRules.messageKey("id:1@g.us", 1_700_000_000_000L, "Submit assignment by Friday 5pm")
        val repeated = WhatsAppRules.messageKey("id:1@g.us", 1_700_000_000_000L, "  Submit   assignment by Friday 5pm ")
        val laterSameText = WhatsAppRules.messageKey("id:1@g.us", 1_700_000_100_000L, "Submit assignment by Friday 5pm")
        val otherChat = WhatsAppRules.messageKey("id:2@g.us", 1_700_000_000_000L, "Submit assignment by Friday 5pm")
        assertEquals(first, repeated)
        assertNotEquals(first, laterSameText)
        assertNotEquals(first, otherChat)
    }

    @Test
    fun fallbackKeyIgnoresCaseAndWhitespaceInNames() {
        val a = WhatsAppRules.chatKeyForFallback(WhatsAppChatType.GROUP, "  CSE  2026 ")
        val b = WhatsAppRules.chatKeyForFallback(WhatsAppChatType.GROUP, "cse 2026")
        assertEquals(a, b)
        assertNotEquals(a, WhatsAppRules.chatKeyForFallback(WhatsAppChatType.DIRECT, "cse 2026"))
    }

    @Test
    fun matchesChatLabelsByPartialName() {
        assertTrue(WhatsAppRules.matchesChatLabel("CSE 2026 Announcements", ""))
        assertTrue(WhatsAppRules.matchesChatLabel("CSE 2026 Announcements", "   "))
        assertTrue(WhatsAppRules.matchesChatLabel("CSE 2026 Announcements", "cse"))
        assertTrue(WhatsAppRules.matchesChatLabel("CSE 2026 Announcements", "2026 ann"))
        assertTrue(WhatsAppRules.matchesChatLabel("  CSE   2026  Announcements ", "cse 2026"))
        assertFalse(WhatsAppRules.matchesChatLabel("CSE 2026 Announcements", "Placements"))
        assertFalse(WhatsAppRules.matchesChatLabel("", "anything"))
    }
}
