package app.noticesync.data

import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NoticePdfParserTest {

    private lateinit var previousTimeZone: TimeZone

    @Before
    fun setUp() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun date(year: Int, month: Int, day: Int): Date {
        return Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }.time
    }

    @Test
    fun `clear notice prefills subject deadline and section target`() {
        val text = """
            NOTICE
            Subject: Internal Assessment Schedule
            CSE-2024 / Section B
            Deadline: 18/12/2026 4:00 PM

            The semester 3 internal assessment will be held as per the attached schedule.
            Students must report 15 minutes before the start.
        """.trimIndent()

        val draft = NoticePdfParser.parse(
            text = text,
            fileName = "notice.pdf",
            targets = listOf(PublishTarget("CSE-2024", "B")),
            now = date(2026, 12, 10),
        )

        assertEquals("Internal Assessment Schedule", draft.title)
        assertEquals("CSE-2024", draft.classId)
        assertEquals("B", draft.sectionId)
        assertEquals("section", draft.audience)
        assertEquals("2026-12-18T10:30:00Z", draft.deadlineIso)
        assertTrue(draft.body.contains("internal assessment"))
        assertTrue(draft.reviewFlags.none { it.contains("Audience") })
    }

    @Test
    fun `ambiguous day month is flagged`() {
        val draft = NoticePdfParser.parse(
            text = """
                NOTICE
                Subject: Fee payment
                Deadline: 05/06/2026
                Pay the fee at the office.
            """.trimIndent(),
            fileName = "fee.pdf",
            targets = listOf(PublishTarget("CSE-2024", "B")),
            now = date(2026, 1, 10),
        )

        assertEquals("2026-06-05T18:29:00Z", draft.deadlineIso)
        assertTrue(draft.reviewFlags.any { it.contains("ambiguous") })
        assertTrue(draft.reviewFlags.any { it.contains("11:59 PM") })
    }

    @Test
    fun `missing deadline is flagged but not fabricated`() {
        val draft = NoticePdfParser.parse(
            text = """
                NOTICE
                Subject: Library timing
                Section B students may use the library until 8 PM.
            """.trimIndent(),
            fileName = "library.pdf",
            targets = listOf(PublishTarget("CSE-2024", "B")),
            now = date(2026, 12, 10),
        )

        assertNull(draft.deadlineIso)
        assertTrue(draft.reviewFlags.any { it.contains("No deadline") })
    }

    @Test
    fun `unpermitted section is flagged and no target is chosen`() {
        val draft = NoticePdfParser.parse(
            text = """
                NOTICE
                Subject: Lab change
                This applies to Section A only.
                Deadline: 12/12/2026 9:00 AM
            """.trimIndent(),
            fileName = "lab.pdf",
            targets = listOf(PublishTarget("CSE-2024", "B")),
            now = date(2026, 12, 10),
        )

        assertEquals("", draft.classId)
        assertNull(draft.sectionId)
        assertTrue(draft.reviewFlags.any { it.contains("Section A") })
    }

    @Test
    fun `filename is used when no usable heading exists`() {
        val draft = NoticePdfParser.parse(
            text = "Deadline: 12/12/2026\nBring your ID card.",
            fileName = "semester_exam_notice.pdf",
            targets = listOf(PublishTarget("CSE-2024", "B")),
            now = date(2026, 12, 10),
        )

        assertEquals("Semester exam notice", draft.title)
        assertTrue(draft.reviewFlags.any { it.contains("file name") })
    }

    @Test
    fun `personal import matches the saved class profile`() {
        val draft = NoticePdfParser.parsePersonal(
            text = """
                NOTICE
                Subject: Internal Assessment Schedule
                CSE-2024 / Section B
                Deadline: 18/12/2026 4:00 PM

                The semester 3 internal assessment will be held as per the attached schedule.
            """.trimIndent(),
            fileName = "notice.pdf",
            profile = AudienceProfile("CSE", 2024, "B"),
            now = date(2026, 12, 10),
        )

        assertEquals("Internal Assessment Schedule", draft.title)
        assertEquals("CSE-2024 / Section B", draft.intendedAudience)
        assertEquals(NoticeRelevance.FOR_YOU, draft.relevance)
        assertEquals("2026-12-18T10:30:00Z", draft.deadlineIso)
    }

    @Test
    fun `personal import marks another section as not yours`() {
        val draft = NoticePdfParser.parsePersonal(
            text = "The lab has been moved to Room 204 for Section A students.",
            fileName = null,
            profile = AudienceProfile("CSE", 2024, "B"),
            now = date(2026, 12, 10),
        )

        assertEquals(NoticeRelevance.NOT_YOURS, draft.relevance)
        assertEquals("Section A", draft.intendedAudience)
        assertNull(draft.deadlineIso)
    }

    @Test
    fun `personal import leaves a deadline without a time unset`() {
        val draft = NoticePdfParser.parsePersonal(
            text = """
                Subject: Fee payment
                Deadline: 18/12/2026
                Pay the fee at the office.
            """.trimIndent(),
            fileName = "fee.pdf",
            profile = AudienceProfile("CSE", 2024, "B"),
            now = date(2026, 12, 10),
        )

        assertNull(draft.deadlineIso)
        assertTrue(draft.reviewFlags.any { it.contains("time") })
    }

    @Test
    fun `personal import needs review when audience is missing`() {
        val draft = NoticePdfParser.parsePersonal(
            text = "The library will remain open until 8 PM on weekdays.",
            fileName = null,
            profile = AudienceProfile("CSE", 2024, "B"),
            now = date(2026, 12, 10),
        )

        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertEquals("", draft.intendedAudience)
    }

    @Test
    fun `one line shared text uses its first sentence as a title`() {
        val text = "Workshop on resume writing for Section B students. " +
            "Deadline: 20/12/2026 2:00 PM. Attend in Seminar Hall 2."

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = AudienceProfile("CSE", 2024, "B"),
            now = date(2026, 12, 10),
        )

        assertEquals("Workshop on resume writing for Section B students", draft.title)
        assertEquals(NoticeRelevance.FOR_YOU, draft.relevance)
        assertEquals("2026-12-20T08:30:00Z", draft.deadlineIso)
        assertTrue(draft.reviewFlags.any { it.contains("title") })
        // The saved body is the short summary; the full source text is kept
        // under originalText for "View original text".
        assertEquals(draft.summary, draft.body)
        assertEquals(text, draft.originalText)
    }
}
