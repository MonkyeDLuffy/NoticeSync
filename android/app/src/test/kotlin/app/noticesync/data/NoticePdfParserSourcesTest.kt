package app.noticesync.data

import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Source-grounded title/body, deadline, venue, and OCR review tests. */
class NoticePdfParserSourcesTest {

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

    private val sectionB = AudienceProfile("CSE", 2024, "B")

    @Test
    fun `exam pdf keeps schedule and reporting instructions without rigid labels`() {
        val text = """
            VEER SURENDRA SAI UNIVERSITY OF TECHNOLOGY
            OFFICE OF THE EXAMINATION CELL
            NOTICE
            Subject: Mid Semester Examination Schedule
            Ref No: VGU/EXAM/2026/042
            Date of Issue: 10/12/2026 10:00 AM
            Deadline: 18/12/2026 4:00 PM

            The Mid Semester Examination for CSE-2024 Section B will be held from 20/12/2026 to 24/12/2026 in Room 204.
            Students must report 15 minutes before the start of each exam and carry their college ID card.
            Mobile phones are not allowed in the examination hall.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = "mid_sem_exam.pdf",
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertEquals("Mid Semester Examination Schedule", draft.title)
        // Due is the explicit deadline; issue date and event dates are separate.
        assertEquals("2026-12-18T10:30:00Z", draft.deadlineIso)
        assertEquals(NoticeRelevance.FOR_YOU, draft.relevance)
        assertFalse(draft.requiresReview)
        assertTrue(draft.body.contains("Room 204"))
        assertTrue(draft.body.contains("report 15 minutes before"))
        assertTrue(draft.body.contains("ID card"))
        assertFalse(draft.body.contains("VGU/EXAM"))
        assertFalse(draft.body.contains("VEER SURENDRA"))
        assertFalse(draft.body.contains("Date of Issue"))
        val labels = listOf("Topic:", "What to do:", "How to do it:")
        assertTrue(labels.none { draft.body.contains(it) })
    }

    @Test
    fun `assignment screenshot summarizes task and submission method and flags OCR`() {
        val text = """
            CSE-2024 Section B
            Data Structures Assignment 3
            Submit your assignment on Google Classroom by 21/12/2026 11:59 PM.
            The assignment must include a PDF report with source code and output screenshots.
            Late submissions will lose 10% marks per day.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = "screenshot.png",
            profile = sectionB,
            now = date(2026, 12, 10),
            fromOcr = true,
        )

        assertEquals("Data Structures Assignment 3", draft.title)
        assertEquals("2026-12-21T18:29:00Z", draft.deadlineIso)
        assertTrue(draft.body.contains("Submit your assignment on Google Classroom"))
        assertTrue(draft.body.contains("PDF report"))
        assertTrue(draft.summary == draft.body)
        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("OCR") })
        assertTrue(draft.reviewFlags.any { it.contains("title") || it.contains("OCR") })
        val labels = listOf("Topic:", "What to do:", "How to do it:")
        assertTrue(labels.none { draft.body.contains(it) })
    }

    @Test
    fun `timetable change body leads with what changed`() {
        val text = """
            NOTICE
            Class Timetable Revision
            The Data Structures lecture for Section B originally scheduled on Monday at 10:00 AM has been shifted to Wednesday at 11:00 AM in Room 302.
            The lab session will remain at 2:00 PM in Lab 2.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertEquals("Class Timetable Revision", draft.title)
        assertTrue(draft.body.contains("shifted to Wednesday at 11:00 AM"))
        assertTrue(draft.body.contains("Room 302"))
        assertNull(draft.deadlineIso)
        assertEquals(NoticeRelevance.FOR_YOU, draft.relevance)
        assertFalse(draft.requiresReview)
    }

    @Test
    fun `noisy scan ignores college header and reference lines and flags OCR review`() {
        val text = """
            GOVERNMENT ENGINEERING COLLEGE, BHOPAL
            OFFICE OF THE DEAN (ACADEMICS)
            Ref: GEC/ACAD/2026/118
            CIRCULAR

            Revised Library Timings
            Date of Issue: 12/12/2026
            All Section B students are informed that the central library will remain open until 9:00 PM during the examination period.
            Students must carry their college ID card after 7:00 PM.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = "scan.png",
            profile = sectionB,
            now = date(2026, 12, 10),
            fromOcr = true,
        )

        assertEquals("Revised Library Timings", draft.title)
        assertTrue(draft.body.contains("central library will remain open until 9:00 PM"))
        assertTrue(draft.body.contains("ID card"))
        assertFalse(draft.title.contains("GOVERNMENT"))
        assertFalse(draft.body.contains("GEC/ACAD"))
        assertFalse(draft.body.contains("OFFICE OF THE DEAN"))
        assertNull(draft.deadlineIso)
        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("OCR") })
    }

    @Test
    fun `conflicting deadline dates are unset and surfaced for review`() {
        val text = """
            NOTICE
            Subject: Industrial Visit
            The industrial visit for Section B will be held on 18/12/2026.
            Deadline: 15/12/2026 5:00 PM
            Students must submit the consent form by 16/12/2026 5:00 PM.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertEquals("Industrial Visit", draft.title)
        assertNull(draft.deadlineIso)
        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("Conflicting deadline dates") })
        // Event date and consent date are kept in source text/summary, not Due.
        assertTrue(draft.originalText.contains("18/12/2026"))
        assertFalse(draft.reviewFlags.any { it.contains("No deadline") })
    }

    @Test
    fun `conflicting deadline times on the same date are unset and surfaced for review`() {
        val text = """
            Subject: Form Submission
            Section B students must submit the consent form.
            Deadline: 18/12/2026 4:00 PM
            Submit the form by 18/12/2026 6:00 PM.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertNull(draft.deadlineIso)
        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("Conflicting deadline times") })
    }

    @Test
    fun `conflicting venues are surfaced for review`() {
        val text = """
            NOTICE
            Subject: Workshop on Cloud Computing
            Venue: Seminar Hall 2
            Location: Auditorium
            The workshop for Section B will be held on 22/12/2026 at 10:00 AM.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertEquals("Workshop on Cloud Computing", draft.title)
        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("Conflicting venues") })
        assertTrue(draft.body.contains("workshop"))
    }

    @Test
    fun `unconfirmed venue is surfaced for review`() {
        val text = """
            Subject: Sports Day
            Venue: TBA
            All Section B students should attend the sports day on 22/12/2026 at 10:00 AM.
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("venue") })
    }

    @Test
    fun `unclear subject uses a neutral title without forcing review by itself`() {
        val text = "Section B students are advised that the library will remain closed on 20/12/2026 for maintenance."

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = null,
            profile = sectionB,
            now = date(2026, 12, 10),
        )

        assertEquals("Notice", draft.title)
        assertTrue(draft.reviewFlags.any { it.contains("neutral title") })
        assertFalse(draft.requiresReview)
        assertEquals(NoticeRelevance.FOR_YOU, draft.relevance)
        assertNull(draft.deadlineIso)
    }

    @Test
    fun `uncertain OCR with a clear deadline still requires review`() {
        val text = """
            Subject: Fee Payment Reminder
            Section B students must pay the semester fee.
            Deadline: 20/12/2026 3:00 PM
        """.trimIndent()

        val draft = NoticePdfParser.parsePersonal(
            text = text,
            fileName = "fee.png",
            profile = sectionB,
            now = date(2026, 12, 10),
            fromOcr = true,
        )

        assertEquals("Fee Payment Reminder", draft.title)
        assertEquals("2026-12-20T09:30:00Z", draft.deadlineIso)
        assertTrue(draft.requiresReview)
        assertEquals(NoticeRelevance.NEEDS_REVIEW, draft.relevance)
        assertTrue(draft.reviewFlags.any { it.contains("OCR") })
    }
}
