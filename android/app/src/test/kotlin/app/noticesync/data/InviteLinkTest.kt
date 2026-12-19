package app.noticesync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class InviteLinkTest {

    private val code = "0123456789abcdef0123456789abcdef"
    private val host = "noticesync.animetoonsekai.workers.dev"

    @Test
    fun `builds canonical https link with fragment code`() {
        assertEquals(
            "https://$host/join#$code",
            InviteLink.buildUrl("https://$host/", code),
        )
        assertEquals(
            "https://$host/join#$code",
            InviteLink.buildUrl(InviteLink.DEFAULT_BASE_URL, code),
        )
    }

    @Test
    fun `normalizes uppercase code`() {
        val upper = code.uppercase()
        assertEquals(
            "https://$host/join#$code",
            InviteLink.buildUrl("https://$host", upper),
        )
        assertEquals(InviteLink(code), InviteLink.parse("https://$host/join#${upper}"))
        assertEquals(InviteLink(code), InviteLink.parse("noticesync://join/${upper}"))
    }

    @Test
    fun `parses canonical https link and custom scheme fallback`() {
        assertEquals(InviteLink(code), InviteLink.parse("https://$host/join#$code"))
        assertEquals(InviteLink(code), InviteLink.parse("https://$host/join/#$code"))
        assertEquals(InviteLink(code), InviteLink.parse("noticesync://join/$code"))
        assertEquals(InviteLink(code), InviteLink.parse("noticesync://join#$code"))
        assertEquals(
            InviteLink(code),
            InviteLink.parse("https://$host/join#$code", expectedHost = host),
        )
    }

    @Test
    fun `rejects insecure and malformed links`() {
        assertNull(InviteLink.parse(null))
        assertNull(InviteLink.parse(""))
        assertNull(InviteLink.parse("   "))
        assertNull(InviteLink.parse("http://$host/join#$code"))
        assertNull(InviteLink.parse("https://$host/joinfoo#$code"))
        assertNull(InviteLink.parse("https://$host/join#short"))
        assertNull(InviteLink.parse("https://$host/join#${"g".repeat(32)}"))
        assertNull(InviteLink.parse("https://$host/join"))
        assertNull(InviteLink.parse("https://$host/join?code=$code#$code"))
        assertNull(InviteLink.parse(code))
        assertNull(InviteLink.parse("noticesync://other/$code"))
        assertNull(InviteLink.parse("noticesync://join/$code/extra"))
        assertNull(InviteLink.parse("https://$host/join#$code", expectedHost = "evil.example"))
    }

    @Test
    fun `refuses non-https or path-bearing base urls when building`() {
        assertNull(InviteLink.buildUrl("http://$host", code))
        assertNull(InviteLink.buildUrl("https://$host/app", code))
        assertNull(InviteLink.buildUrl("https://$host/?x=1", code))
        assertNull(InviteLink.buildUrl("https://$host/#frag", code))
        assertNull(InviteLink.buildUrl("https://$host", "not-a-code"))
        assertNull(InviteLink.buildUrl("", code))
        assertNotNull(InviteLink.buildUrl("https://$host", code))
    }
}
