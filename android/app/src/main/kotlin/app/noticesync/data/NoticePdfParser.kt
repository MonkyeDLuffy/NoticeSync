package app.noticesync.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Deterministic, on-device prefill for a notice draft extracted from PDF text.
 *
 * The parser only fills fields when the source is reasonably clear. Anything
 * missing or ambiguous is added to [PdfDraft.reviewFlags] so the rep can
 * review it before publishing. Nothing is published automatically.
 */
object NoticePdfParser {

    private val subjectLine = Regex("""(?i)^\s*(?:subject|sub)\s*[:\-]\s*(.+)$""")
    private val noticeWithText = Regex("""(?i)^\s*(?:notice|circular|announcement|reminder)\s*[:\-]\s*(.+)$""")
    private val noticeOnly = Regex("""(?i)^\s*(?:notice|circular|announcement|reminder)\s*$""")
    private val deadlineKeyword = Regex(
        """(?i)\b(deadline|due\s+date|last\s+date|last\s+day|submit\s+(?:by|on)|submission\s+(?:by|on)|on\s+or\s+before|before|by)\b""",
    )
    private val audienceMetaLine = Regex(
        """(?i)^\s*(class|section|sec\.?|semester|sem\.?|batch|branch|course|venue|time|date|to|from)\b.*$""",
    )

    /** Generic notice labels that are never a useful title or summary sentence. */
    private val genericHeadingOnly = Regex(
        """(?i)^\s*(?:notice|circular|announcement|reminder|memorandum|office\s+order|public\s+notice|important\s+notice|information)\s*[:\-]?\s*$""",
    )
    private val genericTitleValue = Regex(
        """(?i)^\s*(?:notice|circular|announcement|reminder|memorandum|office\s+order|public\s+notice|important\s+notice|information|update)\s*[:\-.]?\s*$""",
    )
    private val refLine = Regex(
        """(?i)^\s*(?:ref(?:erence)?\.?\s*(?:no\.?|number)?|file\s*no\.?|circular\s*no\.?|notice\s*no\.?|our\s+ref\.?|your\s+ref\.?|no\.)\s*[:\-.#/]?\s*[\w/\-.]+""",
    )
    private val refMention = Regex(
        """(?i)\b(?:ref\.?\s*no|reference\s*no|circular\s*no|file\s*no|notice\s*no)\b""",
    )
    private val pageNumberLine = Regex(
        """(?i)^\s*(?:(?:page|pg\.?)\s*)?\d{1,3}\s*(?:of|/)\s*\d{1,3}\s*$|^\s*[-–—]?\s*\d{1,3}\s*[-–—]?\s*$|^\s*(?:page|pg\.?)\s+\d{1,3}\s*$""",
    )
    private val signatureLine = Regex(
        """(?i)^\s*(?:sincerely|yours\s+(?:faithfully|sincerely)|regards|with\s+best\s+regards|thanks?(?:\s+you)?|signature|authori[sz]ed\s+signatory|principal|dean|hod|head\s+of\s+(?:the\s+)?department|registrar|controller\s+of\s+examinations?|coordinator|class\s+coordinator|programme\s+coordinator|director)\b[\s.,:-]*(?:\(.*\))?\s*$""",
    )
    private val nameSignatureLine = Regex(
        """^\s*(?:Dr\.?|Prof\.?|Mr\.?|Ms\.?|Mrs\.?|Shri|Smt\.?)\s+[A-Z][A-Za-z.']*(?:\s+[A-Z][A-Za-z.']*){0,4}\s*$""",
    )
    private val greetingLine = Regex("""(?i)^\s*(?:dear|respected|hello|hi)\b""")
    private val letterheadWord = Regex(
        """(?i)\b(?:university|college|institute|institution|polytechnic|academy|department\s+of|dept\.?\s+of|faculty\s+of|office\s+of|registrar|principal|examination\s+(?:cell|branch)|exam\s+cell)\b""",
    )
    private val contactLine = Regex(
        """(?i)(?:https?://|www\.|[\w.+-]+@[\w-]+\.[\w.]+|\b(?:phone|tel|mobile|fax|email|pin\s*code|website)\b\s*[:\-]|\b\d{10}\b)""",
    )
    private val metadataLabelLine = Regex(
        """(?i)^\s*(?:date|dated|issue\s+date|date\s+of\s+issue|issued\s+on|deadline|due\s+date|last\s+date|last\s+day|time|venue|location|room|hall|class|section|sec\.?|semester|sem\.?|batch|branch|course|to|from|cc|subject|sub|ref(?:erence)?\.?|file\s+no\.?|circular\s+no\.?|notice\s+no\.?|page)\b\s*[:.\-]""",
    )
    private val issueDateLine = Regex(
        """(?i)^\s*(?:date|dated|issue\s+date|issued\s+on|date\s+of\s+issue)\b\s*[:\-]""",
    )
    private val topicKeyword = Regex(
        """(?i)\b(?:exam(?:ination)?s?|test|assessment|quiz|viva|practical|assignment|submission|project|homework|timetable|time\s+table|schedule|reschedul\w*|postpon\w*|shift\w*|change[sd]?|workshop|seminar|webinar|lecture|meeting|event|fest|competition|sports|cultural|registration|fee|payment|scholarship|result|holiday|vacation|library|hostel|placement|internship|orientation|class|session|lab(?:oratory)?)\b""",
    )
    private val bodyVerb = Regex(
        """(?i)\b(?:will|shall|must|should|has\s+been|have\s+been|is\s+hereby|are\s+required|are\s+requested|may|can|is\s+scheduled|was|were|has|have)\b""",
    )
    private val venueUncertain = Regex(
        """(?i)\b(?:tba|tbd|to\s+be\s+(?:announced|decided|confirmed|intimated|informed)|venue\s+(?:is\s+)?not\s+(?:yet\s+)?(?:confirmed|finalized|decided)|(?:venue|room|hall|location)\s+will\s+be\s+(?:announced|intimated|informed|shared))\b""",
    )
    private val venueAmbiguousChoices = Regex(
        """(?i)\b(?:room|hall|lab(?:oratory)?|venue)\s*(?:no\.?|number)?\s*[:\-]?\s*[A-Z0-9][A-Za-z0-9-]*\s*(?:or|/)\s*(?:room|hall|lab(?:oratory)?\s*)?[A-Z0-9][A-Za-z0-9-]*\b""",
    )
    private val venueLabelLine = Regex("""(?i)^\s*(?:venue|location)\s*[:\-]\s*(.+)$""")
    private val abbreviationEnd = Regex(
        """(?i)(?:^|[\s(])(?:dr|mr|mrs|ms|prof|no|rs|st|vs|etc|e\.g|i\.e|sr|jr|smt|shri)\.$""",
    )

    private val dmyDate = Regex("""\b(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2,4})\b""")
    private val ymdDate = Regex("""\b(\d{4})[/\-.](\d{1,2})[/\-.](\d{1,2})\b""")
    private val dayMonthNameDate = Regex(
        """(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\b(?:\s*,?\s*(\d{4}))?""",
    )
    private val monthNameDayDate = Regex(
        """(?i)\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\s+(\d{1,2})(?:st|nd|rd|th)?(?:\s*,?\s*(\d{4}))?""",
    )
    private val clockTime = Regex("""(?i)\b(\d{1,2})[:.](\d{2})\s*(am|pm)?\b""")
    private val hourAmPm = Regex("""(?i)\b(\d{1,2})\s*(am|pm)\b""")

    private val monthNumbers = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12,
    )

    private val isoUtcFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    fun parse(
        text: String,
        fileName: String?,
        targets: List<PublishTarget>,
        now: Date = Date(),
    ): PdfDraft {
        val rawLines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        val nonEmpty = rawLines.withIndex().filter { it.value.isNotBlank() }

        val (title, titleLineIndex, titleFromFileName) = extractTitle(nonEmpty, fileName)
        val body = buildBody(rawLines, titleLineIndex)
        val deadline = findDeadline(nonEmpty.map { it.value }, now)
        val audienceDraft = selectAudience(text, targets)

        val flags = mutableListOf<String>()
        if (titleFromFileName) {
            flags += "Title was taken from the file name. Edit it if the PDF has a clearer heading."
        }
        if (body.length < 40) {
            flags += "Very little selectable text was found. Check that the body is complete."
        }
        if (deadline == null) {
            flags += "No deadline was found. Add one if this notice has a deadline."
        } else {
            if (!deadline.fromKeywordLine) {
                flags += "Deadline was inferred from a date in the text. Confirm it."
            }
            if (deadline.ambiguousDayMonth) {
                flags += "Date format is ambiguous; it was read as day/month. Confirm the deadline."
            }
            if (deadline.timeAssumed) {
                flags += "No time was found next to the date; the deadline was set to 11:59 PM. Adjust if needed."
            }
            if (deadline.yearAssumed) {
                flags += "No year was found next to the date; the current year was assumed. Confirm it."
            }
        }
        flags += audienceDraft.flags

        return PdfDraft(
            title = title,
            body = body,
            deadlineIso = deadline?.isoUtc,
            audience = audienceDraft.audience,
            classId = audienceDraft.classId,
            sectionId = audienceDraft.sectionId,
            reviewFlags = flags.distinct(),
        )
    }

    /**
     * Personal-inbox prefill. Unlike the publish parser, this compares the
     * intended audience with the signed-in user's saved class profile instead
     * of Worker publish targets, and it leaves an uncertain deadline unset.
     */
    fun parsePersonal(
        text: String,
        fileName: String?,
        profile: AudienceProfile?,
        now: Date = Date(),
        fromOcr: Boolean = false,
    ): PersonalNoticeDraft {
        val rawLines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        val nonEmpty = rawLines.withIndex().filter { it.value.isNotBlank() }
        val sourceLines = nonEmpty.map { it.value }

        val titleResult = extractPersonalTitle(nonEmpty, fileName)
        val cleanedBody = buildBody(rawLines, titleResult.lineIndex)
        val originalText = cleanedBody.ifBlank { text.trim() }
        val summary = summarizePersonal(cleanedBody, titleResult.title)
        val deadlineOutcome = findStrictDeadline(sourceLines, now)
        val venueOutcome = checkVenue(sourceLines)
        val audienceLabel = AudienceMatcher.extractLabel(text, profile)
        val audienceResult = AudienceMatcher.evaluate(audienceLabel, profile)

        val flags = mutableListOf<String>()
        var requiresReview = false

        if (fromOcr) {
            flags += "Text was read with OCR from an image or scan. Check names, dates, and numbers against the original."
            requiresReview = true
        }
        when {
            titleResult.fromFileName -> {
                flags += "Title was taken from the file name. Edit it if the notice has a clearer heading."
            }
            titleResult.unclear -> {
                flags += "No clear heading was found, so a neutral title was used. Edit it if needed."
            }
            titleResult.generated -> {
                flags += "No clear heading was found, so a title was generated from the text. Edit it if needed."
            }
        }
        if (cleanedBody.length < 40) {
            flags += "Very little text was found. Check that the body is complete."
        }
        if (summary.isBlank()) {
            flags += "Body could not be summarized from the source. Please edit it."
            requiresReview = true
        }
        flags += deadlineOutcome.flags
        if (deadlineOutcome.requiresReview) requiresReview = true
        flags += venueOutcome.flags
        if (venueOutcome.requiresReview) requiresReview = true
        flags += audienceResult.flags
        if (audienceResult.relevance == NoticeRelevance.NEEDS_REVIEW) requiresReview = true

        val relevance = if (requiresReview) NoticeRelevance.NEEDS_REVIEW else audienceResult.relevance

        return PersonalNoticeDraft(
            title = titleResult.title.ifBlank { "Notice" },
            body = summary,
            summary = summary,
            originalText = originalText,
            intendedAudience = audienceLabel,
            deadlineIso = deadlineOutcome.deadline?.isoUtc,
            relevance = relevance,
            reviewFlags = flags.distinct(),
            requiresReview = requiresReview,
        )
    }

    /**
     * Produces a concise, source-grounded body for an imported notice, entirely
     * on-device. Sentences are taken from the source (never invented) and
     * selected according to the notice type:
     *   - EXAM: schedule details + reporting instructions
     *   - ASSIGNMENT: task + submission method (and deadline/policy when stated)
     *   - TIMETABLE: what changed (new date/time/venue, effective from)
     *   - EVENT: what, when, where, how to register
     *   - GENERAL: the main announcement, which may be one sentence
     *
     * Letterheads, generic headings, reference numbers, signatures, page
     * numbers, greetings, and OCR fragments are removed. Returns blank when no
     * usable source sentence remains so the caller can flag it for review. The
     * full source stays under "View original text".
     */
    fun summarizePersonal(body: String, title: String? = null): String {
        val sentences = extractSummarySentences(body, title)
        if (sentences.isEmpty()) return ""
        val kind = detectNoticeKind((title.orEmpty() + "\n" + body).trim())
        return selectSummarySentences(sentences, kind)
    }

    private fun extractSummarySentences(body: String, title: String?): List<String> {
        val raw = mutableListOf<String>()
        body.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || isSummaryNoiseLine(trimmed)) return@forEach
            splitSentences(trimmed).forEach { sentence ->
                val cleaned = sentence.replace(Regex("""\s+"""), " ").trim()
                if (cleaned.length >= 3 && !isSummaryNoiseLine(cleaned)) {
                    raw += cleaned
                }
            }
        }
        val titleNorm = title?.trim()?.trimEnd('.', '!', '?', ',', ';', ':')?.lowercase(Locale.US)
        return raw
            .map { it.trim() }
            .filter { sentence ->
                val norm = sentence.trimEnd('.', '!', '?', ',', ';', ':').lowercase(Locale.US)
                titleNorm.isNullOrBlank() || norm != titleNorm
            }
            .distinctBy { it.lowercase(Locale.US) }
    }

    private fun splitSentences(line: String): List<String> {
        val text = line.trim()
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?') {
                var j = i + 1
                while (j < text.length && (text[j] == '"' || text[j] == '\'' || text[j] == ')' || text[j] == ']')) {
                    j++
                }
                if (j >= text.length) {
                    val tail = text.substring(start).trim()
                    if (tail.isNotEmpty()) result += tail
                    start = text.length
                    break
                }
                if (text[j].isWhitespace()) {
                    var next = j
                    while (next < text.length && text[next].isWhitespace()) next++
                    val nextChar = text.getOrNull(next)
                    val startsSentence = nextChar != null &&
                        (nextChar.isUpperCase() || nextChar.isDigit() || nextChar == '"' || nextChar == '\'' || nextChar == '(')
                    if (startsSentence) {
                        val prefix = text.substring(start, i + 1).trimEnd()
                        if (ch == '.' && abbreviationEnd.containsMatchIn(prefix)) {
                            i++
                            continue
                        }
                        val piece = text.substring(start, j).trim()
                        if (piece.isNotEmpty()) result += piece
                        start = next
                        i = next
                        continue
                    }
                }
            }
            i++
        }
        if (start < text.length) {
            val tail = text.substring(start).trim()
            if (tail.isNotEmpty()) result += tail
        }
        return result.filter { it.isNotBlank() }
    }

    private fun isSummaryNoiseLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3) return true
        if (isNoticeBoilerplate(trimmed)) return true
        if (genericHeadingOnly.matches(trimmed)) return true
        if (refLine.containsMatchIn(trimmed) || refMention.containsMatchIn(trimmed)) return true
        if (pageNumberLine.matches(trimmed)) return true
        if (signatureLine.matches(trimmed) || nameSignatureLine.matches(trimmed)) return true
        if (greetingLine.containsMatchIn(trimmed)) return true
        if (contactLine.containsMatchIn(trimmed)) return true
        if (metadataLabelLine.containsMatchIn(trimmed)) return true
        if (isLetterheadLine(trimmed)) return true
        if (isAudienceOnlyLine(trimmed)) return true
        if (looksLikeOcrFragment(trimmed)) return true
        return false
    }

    private fun isNoticeBoilerplate(line: String): Boolean {
        val l = line.lowercase(Locale.US).trim()
        if (l.length < 3) return true
        if (genericHeadingOnly.matches(line)) return true
        return l.startsWith("dear ") ||
            l.startsWith("respected ") ||
            l.contains("thank you") ||
            l.startsWith("thanks") ||
            l.startsWith("regards") ||
            l.contains("with best regards") ||
            l.contains("sincerely") ||
            l.contains("yours faithfully") ||
            l.contains("for your information") ||
            l.contains("circulated by") ||
            l.contains("issued by") ||
            l.contains("issued on")
    }

    private enum class NoticeKind { EXAM, ASSIGNMENT, TIMETABLE, EVENT, GENERAL }

    private fun containsTerm(textLower: String, term: String): Boolean =
        Regex("""(?<![a-z])${Regex.escape(term)}""").containsMatchIn(textLower)

    private fun mentionsAny(textLower: String, vararg terms: String): Boolean =
        terms.any { containsTerm(textLower, it) }

    private fun termCount(textLower: String, term: String): Int =
        Regex("""(?<![a-z])${Regex.escape(term)}(?![a-z])""").findAll(textLower).count()

    private fun detectNoticeKind(text: String): NoticeKind {
        val t = text.lowercase(Locale.US)
        fun score(vararg weighted: Pair<String, Int>): Int =
            weighted.sumOf { (term, weight) -> termCount(t, term) * weight }

        var exam = score(
            "exam" to 3, "exams" to 3, "examination" to 3, "examinations" to 3,
            "internal assessment" to 4, "assessment" to 2, "mid semester" to 3,
            "mid-semester" to 3, "end semester" to 2, "viva" to 3, "test" to 2,
            "tests" to 2, "quiz" to 2, "practical exam" to 4, "practical" to 1,
        )
        if (Regex("""(?i)\bexam\s+(?:timetable|time\s+table|schedule)\b""").containsMatchIn(t)) {
            exam += 6
        }
        val assignment = score(
            "assignment" to 4, "assignments" to 4, "homework" to 4,
            "submission" to 2, "submit" to 3, "submitted" to 2, "upload" to 2,
            "project" to 2, "report" to 1, "lab record" to 3, "deliverable" to 2,
            "google classroom" to 2,
        )
        val timetable = score(
            "timetable" to 5, "time table" to 5, "rescheduled" to 4, "reschedule" to 4,
            "shifted" to 4, "postponed" to 3, "cancelled" to 3, "canceled" to 3,
            "new timing" to 4, "new timings" to 4, "timing change" to 4,
            "schedule change" to 4, "changed" to 2, "moved" to 2,
            "lecture" to 1, "class" to 1,
        )
        val event = score(
            "workshop" to 5, "seminar" to 5, "webinar" to 5, "guest lecture" to 4,
            "fest" to 3, "competition" to 3, "sports" to 2, "cultural" to 3,
            "conference" to 3, "orientation" to 3, "meeting" to 2, "event" to 1,
        )
        val best = listOf(
            NoticeKind.EXAM to exam,
            NoticeKind.ASSIGNMENT to assignment,
            NoticeKind.TIMETABLE to timetable,
            NoticeKind.EVENT to event,
        ).maxByOrNull { it.second }
        return if (best == null || best.second <= 0) NoticeKind.GENERAL else best.first
    }

    private fun selectSummarySentences(sentences: List<String>, kind: NoticeKind): String {
        if (sentences.isEmpty()) return ""
        val scored = sentences.mapIndexed { index, sentence ->
            index to scoreSentence(sentence, kind, index)
        }
        val maxCount = when (kind) {
            NoticeKind.EXAM, NoticeKind.ASSIGNMENT, NoticeKind.TIMETABLE -> 3
            NoticeKind.EVENT, NoticeKind.GENERAL -> 2
        }
        val minScore = if (kind == NoticeKind.GENERAL) 2 else 1
        val ranked = scored.sortedWith(
            compareByDescending<Pair<Int, Int>> { it.second }.thenBy { it.first },
        )
        val selected = ranked
            .filter { it.second >= minScore }
            .take(maxCount)
            .map { it.first }
            .sorted()
            .map { sentences[it] }
        return (selected.ifEmpty { listOf(sentences.first()) }).joinToString(" ")
    }

    private fun scoreSentence(sentence: String, kind: NoticeKind, index: Int): Int {
        val s = sentence.lowercase(Locale.US)
        var score = if (index == 0) 1 else 0
        val hasDateTime = containsDate(sentence) ||
            Regex("""(?i)\b(?:\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{1,2}\s*(?:am|pm))\b""").containsMatchIn(sentence) ||
            Regex("""(?i)\b(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""").containsMatchIn(sentence)
        val hasVenue = mentionsAny(
            s, "room", "hall", "venue", "location", "lab", "auditorium",
            "seminar hall", "online", "zoom", "teams", "google meet", "campus", "ground",
        )
        val hasLink = mentionsAny(s, "http", "www", "link", "form", "portal")
        val hasReporting = mentionsAny(
            s, "report", "reach", "arrive", "bring", "carry", "wear", "dress",
            "id card", "identity card", "admit card", "hall ticket", "minutes before",
            "before the start", "late", "allowed", "permitted",
        )
        val hasSubmit = mentionsAny(
            s, "submit", "submission", "upload", "hand in", "send", "email",
            "classroom", "drive", "portal", "turn in", "drop",
        )
        val hasTask = mentionsAny(
            s, "assignment", "task", "project", "homework", "solve", "implement",
            "write", "prepare", "complete", "build", "create", "read", "record", "present",
        )
        val hasSchedule = mentionsAny(
            s, "schedule", "as per", "attached", "will be held", "held on", "exam",
            "examination", "test", "assessment", "practical", "viva", "paper", "semester",
        )
        val hasChange = mentionsAny(
            s, "shifted", "rescheduled", "reschedule", "postponed", "moved", "changed",
            "new timing", "new timings", "new date", "cancelled", "canceled", "instead of",
            "effective", "revised", "updated",
        )
        val hasEvent = mentionsAny(
            s, "workshop", "seminar", "webinar", "lecture", "guest", "session",
            "fest", "competition", "event", "conference", "orientation",
        )
        val hasRegistration = mentionsAny(s, "register", "registration", "sign up", "rsvp", "form", "link", "fee")
        val hasAction = mentionsAny(
            s, "submit", "bring", "pay", "register", "attend", "complete", "return",
            "provide", "report", "collect", "visit", "contact", "must", "required",
            "mandatory", "should",
        )
        val hasInstruction = mentionsAny(s, "must", "should", "required", "mandatory", "please", "kindly", "ensure", "note that")

        when (kind) {
            NoticeKind.EXAM -> {
                if (hasSchedule) score += 3
                if (hasDateTime) score += 2
                if (hasReporting) score += 3
                if (hasVenue) score += 2
                if (mentionsAny(s, "id card", "identity card", "admit card", "hall ticket", "dress", "uniform", "syllabus", "portion", "minutes before")) score += 2
                if (hasInstruction) score += 1
            }
            NoticeKind.ASSIGNMENT -> {
                if (hasTask) score += 3
                if (hasSubmit) score += 3
                if (hasDateTime) score += 2
                if (mentionsAny(s, "format", "pdf", "doc", "file name", "plagiarism", "citation", "reference", "pages", "marks", "late")) score += 1
                if (hasInstruction) score += 1
                if (hasVenue && !hasSubmit) score += 1
            }
            NoticeKind.TIMETABLE -> {
                if (hasChange) score += 4
                if (hasDateTime) score += 2
                if (hasVenue) score += 2
                if (mentionsAny(s, "lecture", "class", "lab", "session", "subject", "period", "batch", "section", "group")) score += 1
                if (mentionsAny(s, "new", "old", "previous", "instead", "effective from", "with effect from")) score += 1
            }
            NoticeKind.EVENT -> {
                if (hasEvent) score += 3
                if (hasDateTime) score += 2
                if (hasVenue) score += 2
                if (hasRegistration) score += 2
                if (mentionsAny(s, "chief guest", "speaker", "resource person", "coordinator", "convenor", "all students")) score += 1
            }
            NoticeKind.GENERAL -> {
                if (hasAction) score += 3
                if (hasDateTime) score += 2
                if (hasVenue || hasLink) score += 2
                if (hasInstruction) score += 1
            }
        }
        return score
    }

    /* ------------------------------------------------------------------ */
    /* personal title extraction                                          */
    /* ------------------------------------------------------------------ */

    private data class PersonalTitleResult(
        val title: String,
        val lineIndex: Int?,
        val fromFileName: Boolean = false,
        val generated: Boolean = false,
        val unclear: Boolean = false,
    )

    private fun extractPersonalTitle(
        nonEmpty: List<IndexedValue<String>>,
        fileName: String?,
    ): PersonalTitleResult {
        if (nonEmpty.isEmpty()) {
            return PersonalTitleResult("Notice", null, unclear = true)
        }

        // 1. "Subject: ..." is the clearest source of a notice title.
        nonEmpty.forEach { (index, line) ->
            subjectLine.find(line)?.let { match ->
                cleanTitleValue(match.groupValues[1])?.let { cleaned ->
                    return PersonalTitleResult(cleaned, index)
                }
            }
        }

        // 2. "NOTICE: ..." / "CIRCULAR: ..."
        nonEmpty.forEach { (index, line) ->
            noticeWithText.find(line)?.let { match ->
                cleanTitleValue(match.groupValues[1])?.let { cleaned ->
                    return PersonalTitleResult(cleaned, index)
                }
            }
        }

        // 3. A lone "NOTICE" followed by a heading line.
        if (noticeOnly.matches(nonEmpty.first().value)) {
            nonEmpty.drop(1).take(2).forEach { (index, line) ->
                if (scoreHeadingCandidate(line, index) >= 4) {
                    cleanTitleValue(line)?.let { cleaned ->
                        return PersonalTitleResult(cleaned, index)
                    }
                }
            }
        }

        // 4. Single-block shared/pasted text with no heading: use the first
        // sentence as a source-grounded title, flagged as generated, while
        // keeping the full source under originalText.
        if (fileName.isNullOrBlank() && nonEmpty.size == 1) {
            val single = nonEmpty.first().value.trim()
            val firstSentence = splitSentences(single).firstOrNull()
            val cleaned = firstSentence?.let { cleanTitleValue(it) }
            if (cleaned != null && scoreHeadingCandidate(cleaned, 0) >= 4) {
                return PersonalTitleResult(cleaned, null, generated = true)
            }
        }

        // 5. Heading-like lines, filtering letterheads, generic labels,
        // reference numbers, metadata, signatures, and OCR fragments.
        var best: Triple<String, Int, Int>? = null
        nonEmpty.take(12).forEachIndexed { position, indexed ->
            val line = indexed.value.trim()
            if (line.endsWith(".") && line.length > 45) return@forEachIndexed
            val score = scoreHeadingCandidate(line, position)
            if (score >= 5) {
                val cleaned = cleanTitleValue(line) ?: return@forEachIndexed
                if (best == null || score > best!!.third) {
                    best = Triple(cleaned, indexed.index, score)
                }
            }
        }
        best?.let { return PersonalTitleResult(it.first, it.second) }

        // 6. Subject unclear: neutral title + review flag.
        return PersonalTitleResult("Notice", null, unclear = true)
    }

    private fun scoreHeadingCandidate(line: String, position: Int): Int {
        val trimmed = line.trim().trimEnd('.', ',', ';', ':')
        if (trimmed.length !in 3..110) return -1
        if (trimmed.count { it.isLetter() } < 3) return -1
        if (isTitleNoiseLine(line)) return -1
        if (genericTitleValue.matches(trimmed)) return -1
        if (trimmed.split(Regex("""\s+""")).size > 18) return -1
        // Lines that read like body sentences ("will be held", "must report")
        // are not headings; they belong in the body.
        if (bodyVerb.containsMatchIn(trimmed)) return -1
        var score = 1
        if (topicKeyword.containsMatchIn(trimmed)) score += 3
        if (Regex("""[:|–—-]""").containsMatchIn(trimmed)) score += 1
        if (trimmed.first().isUpperCase()) score += 1
        if (!line.trim().endsWith(".")) score += 1
        if (trimmed.length in 8..72) score += 1
        if (position <= 3) score += 1
        return score
    }

    private fun cleanTitleValue(raw: String): String? {
        val cleaned = raw
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('"', '\'', ':', '-', '–', '—', ',', ';')
            .trimEnd('.')
            .trim()
        if (cleaned.length !in 3..140) return null
        if (cleaned.count { it.isLetter() } < 3) return null
        if (genericTitleValue.matches(cleaned)) return null
        if (refLine.containsMatchIn(cleaned) || refMention.containsMatchIn(cleaned)) return null
        if (isLetterheadLine(cleaned)) return null
        if (looksLikeOcrFragment(cleaned)) return null
        if (isAudienceOnlyLine(cleaned)) return null
        if (containsDate(cleaned) && cleaned.count { it.isLetter() } < 25) return null
        return cleaned
    }

    private fun isTitleNoiseLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3) return true
        if (genericHeadingOnly.matches(trimmed)) return true
        if (refLine.containsMatchIn(trimmed) || refMention.containsMatchIn(trimmed)) return true
        if (pageNumberLine.matches(trimmed)) return true
        if (signatureLine.matches(trimmed) || nameSignatureLine.matches(trimmed)) return true
        if (greetingLine.containsMatchIn(trimmed)) return true
        if (contactLine.containsMatchIn(trimmed)) return true
        if (metadataLabelLine.containsMatchIn(trimmed)) return true
        if (isLetterheadLine(trimmed)) return true
        if (isAudienceOnlyLine(trimmed)) return true
        if (looksLikeOcrFragment(trimmed)) return true
        if (containsDate(trimmed) && trimmed.count { it.isLetter() } < 25) return true
        return false
    }

    private fun isLetterheadLine(line: String): Boolean {
        val trimmed = line.trim()
        if (!letterheadWord.containsMatchIn(trimmed)) return false
        if (contactLine.containsMatchIn(trimmed)) return true
        val hasTopic = topicKeyword.containsMatchIn(trimmed)
        if (!hasTopic) {
            // Sentences that merely mention a college (e.g. "carry your
            // college ID card") are body content, not letterhead.
            if (bodyVerb.containsMatchIn(trimmed)) return false
            if (trimmed.split(Regex("""\s+""")).size > 9) return false
            return true
        }
        val wordCount = trimmed.split(Regex("""\s+""")).size
        if (wordCount <= 6 && Regex(
                """(?i)^(?:the\s+)?(?:department\s+of|dept\.?\s+of|faculty\s+of|office\s+of|examination\s+(?:cell|branch)|exam\s+cell|registrar|principal)\b""",
            ).containsMatchIn(trimmed)
        ) {
            return true
        }
        if (Regex("""(?i)\b(?:university|college|institute|polytechnic|academy)\s*$""").containsMatchIn(trimmed)) {
            return true
        }
        if (Regex("""(?i)\b(?:road|street|marg|nagar|campus|city|state|india)\b|\b\d{6}\b""").containsMatchIn(trimmed)) {
            return true
        }
        return false
    }

    private fun isAudienceOnlyLine(line: String): Boolean {
        val stripped = line.trim().trim(':', '-', '–', '—')
        if (stripped.isEmpty()) return true
        val tokens = stripped.split(Regex("""[\s,/|;•·]+""")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return true
        val audienceToken = Regex(
            """(?i)^(?:class|classes|section|sec\.?|semester|sem\.?|batch|batch\s+of|branch|course|group|grp\.?|all|students?|of|for|to|and|only|[a-z]{2,8}[-–]?(?:19|20)\d{2}|\d{4}|[a-z]|\d{1,2}|b\.?tech|m\.?tech|bca|mca|bsc|msc|bba|mba|b\.?e\.?|m\.?e\.?)$""",
        )
        val marker = Regex("""(?i)^(?:section|sec\.?|class|batch|semester|sem\.?|group|grp\.?|[a-z]{2,8}[-–]?(?:19|20)\d{2})$""")
        return tokens.all { audienceToken.matches(it) } && tokens.any { marker.matches(it) }
    }

    private fun looksLikeOcrFragment(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3) return true
        val nonSpace = trimmed.count { !it.isWhitespace() }
        if (nonSpace == 0) return true
        val letters = trimmed.count { it.isLetter() }
        if (letters < 3) return true
        if (letters.toDouble() / nonSpace < 0.55) return true
        if (Regex("""[|~^_`]{2,}""").containsMatchIn(trimmed)) return true
        val tokens = trimmed.split(Regex("""\s+"""))
        val suspicious = tokens.count { token ->
            val clean = token.trim('.', ',', ':', ';', '(', ')', '-', '/')
            clean.length >= 3 && clean.any { it.isLetter() } && clean.any { it.isDigit() } &&
                !Regex("""^[A-Z]{2,6}-?\d{2,4}$""").matches(clean) &&
                !Regex("""^\d{1,2}(?:st|nd|rd|th)$""", RegexOption.IGNORE_CASE).matches(clean)
        }
        if (suspicious >= 1) return true
        if (tokens.count { it.length == 1 && it[0].isLetter() } >= 3) return true
        return false
    }

    /* ------------------------------------------------------------------ */
    /* title / body                                                       */
    /* ------------------------------------------------------------------ */

    private fun extractTitle(
        nonEmpty: List<IndexedValue<String>>,
        fileName: String?,
    ): TitleResult {
        if (nonEmpty.isEmpty()) {
            return TitleResult(prettyFileName(fileName), null, true)
        }

        // "Subject: ..." is the clearest source of a notice title.
        nonEmpty.forEach { (index, line) ->
            subjectLine.find(line)?.let { match ->
                return TitleResult(match.groupValues[1].trim(), index, false)
            }
        }

        // "NOTICE: ..." / "CIRCULAR: ..."
        nonEmpty.forEach { (index, line) ->
            noticeWithText.find(line)?.let { match ->
                return TitleResult(match.groupValues[1].trim(), index, false)
            }
        }

        // A lone "NOTICE" followed by a heading line.
        val first = nonEmpty.first()
        if (noticeOnly.matches(first.value)) {
            val next = nonEmpty.getOrNull(1)
            if (next != null && isPlausibleTitle(next.value)) {
                return TitleResult(next.value.trim(), next.index, false)
            }
            val nextLine = next?.value?.trim()
            if (!nextLine.isNullOrBlank() && !looksLikeMetadata(nextLine)) {
                return TitleResult(nextLine, next.index, false)
            }
            return TitleResult("NOTICE", first.index, false)
        }

        // Otherwise the first heading-like line, if it is not metadata.
        if (isPlausibleTitle(first.value)) {
            return TitleResult(first.value.trim(), first.index, false)
        }

        return TitleResult(prettyFileName(fileName), null, true)
    }

    private fun isPlausibleTitle(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length !in 3..140) return false
        if (!trimmed.any { it.isLetter() }) return false
        if (looksLikeMetadata(trimmed)) return false
        // A line that is only a date is not a title.
        if (dmyDate.matches(trimmed) || ymdDate.matches(trimmed)) return false
        return true
    }

    private fun looksLikeMetadata(line: String): Boolean {
        if (audienceMetaLine.matches(line)) return true
        if (deadlineKeyword.containsMatchIn(line) && containsDate(line)) return true
        return false
    }

    private fun buildBody(rawLines: List<String>, titleLineIndex: Int?): String {
        val kept = rawLines.filterIndexed { index, _ -> index != titleLineIndex }
        val body = kept.joinToString("\n").trim()
        return if (body.isBlank()) rawLines.joinToString("\n").trim() else body
    }

    private fun prettyFileName(fileName: String?): String {
        val base = fileName
            ?.substringBeforeLast('.', fileName)
            ?.replace('_', ' ')
            ?.replace('-', ' ')
            ?.trim()
        if (base.isNullOrBlank()) return "Imported notice"
        return base.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    /* ------------------------------------------------------------------ */
    /* deadline                                                           */
    /* ------------------------------------------------------------------ */

    private data class ParsedDate(
        val year: Int,
        val month: Int,
        val day: Int,
        val endIndex: Int,
        val ambiguousDayMonth: Boolean,
        val yearAssumed: Boolean,
        val startIndex: Int = 0,
    )

    private data class DeadlineResult(
        val isoUtc: String,
        val fromKeywordLine: Boolean,
        val ambiguousDayMonth: Boolean,
        val timeAssumed: Boolean,
        val yearAssumed: Boolean,
    )

    private data class StrictDeadlineOutcome(
        val deadline: DeadlineResult?,
        val flags: List<String>,
        val requiresReview: Boolean,
    )

    private data class DeadlineCandidate(
        val year: Int,
        val month: Int,
        val day: Int,
        val hour: Int?,
        val minute: Int?,
        val ambiguousDayMonth: Boolean,
        val yearAssumed: Boolean,
    )

    private fun findDeadline(lines: List<String>, now: Date): DeadlineResult? {
        val keywordIndices = lines.indices.filter { deadlineKeyword.containsMatchIn(lines[it]) }
        for (index in keywordIndices) {
            parseLine(lines[index], now)?.let { return it.copy(fromKeywordLine = true) }
            val next = lines.getOrNull(index + 1)
            if (next != null) {
                parseLine(next, now)?.let { return it.copy(fromKeywordLine = true) }
            }
        }
        // No explicit deadline label: accept a single clear date anywhere.
        for (line in lines) {
            parseLine(line, now)?.let { return it.copy(fromKeywordLine = false) }
        }
        return null
    }

    /**
     * Only returns a Due deadline when the text is explicit enough: a deadline
     * keyword plus an unambiguous date, year, and time, with no conflicting
     * deadline candidates. Issue dates and event dates are never treated as a
     * Due date. Anything uncertain stays unset in the personal inbox and is
     * surfaced for review so no wrong reminder is scheduled.
     */
    private fun findStrictDeadline(
        lines: List<String>,
        now: Date,
    ): StrictDeadlineOutcome {
        val keywordIndices = lines.indices.filter { deadlineKeyword.containsMatchIn(lines[it]) }
        if (keywordIndices.isEmpty()) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("No deadline was found. Add one if this notice has a deadline."),
                requiresReview = false,
            )
        }

        val candidates = mutableListOf<DeadlineCandidate>()
        keywordIndices.forEach { index ->
            val line = lines[index]
            val keywordMatch = deadlineKeyword.find(line) ?: return@forEach
            var clause = line.substring(keywordMatch.range.first).trim()
            val next = lines.getOrNull(index + 1)
            val clauseHasDate = findAllDates(clause, now).isNotEmpty()
            val nextIsContinuation = next != null &&
                !deadlineKeyword.containsMatchIn(next) &&
                !issueDateLine.containsMatchIn(next) &&
                (!clauseHasDate || Regex("""(?i)^\s*(?:at|on|by|before|time|date)?\s*[:\-]?\s*\d{1,2}""").containsMatchIn(next))
            if (nextIsContinuation && next != null && next.length <= 100) {
                clause = clause.trimEnd() + " " + next.trim()
            }
            // Never include a separate issue-date clause that follows the deadline.
            val issueMarker = Regex("""(?i)\b(?:issued\s+on|date\s+of\s+issue|issue\s+date|dated)\b""")
                .find(clause)
            if (issueMarker != null && issueMarker.range.first > 0) {
                clause = clause.substring(0, issueMarker.range.first)
            }
            val dates = findAllDates(clause, now)
            if (dates.isEmpty()) return@forEach
            dates.forEach { parsed ->
                val tailTime = findTime(clause, parsed.endIndex)
                val beforeTime = if (tailTime == null && parsed.startIndex > 0) {
                    val prefixStart = (parsed.startIndex - 24).coerceAtLeast(0)
                    findTime(clause.substring(prefixStart, parsed.startIndex), 0)
                } else {
                    null
                }
                val time = tailTime ?: beforeTime
                candidates += DeadlineCandidate(
                    year = parsed.year,
                    month = parsed.month,
                    day = parsed.day,
                    hour = time?.first,
                    minute = time?.second,
                    ambiguousDayMonth = parsed.ambiguousDayMonth,
                    yearAssumed = parsed.yearAssumed,
                )
            }
        }

        if (candidates.isEmpty()) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("No clear deadline was found. Add one if this notice has a deadline."),
                requiresReview = false,
            )
        }

        val distinctDates = candidates.map { Triple(it.year, it.month, it.day) }.distinct()
        if (distinctDates.size > 1) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("Conflicting deadline dates were found, so the deadline was left unset. Confirm the correct deadline."),
                requiresReview = true,
            )
        }
        val sameDate = candidates.filter {
            it.year == distinctDates.first().first &&
                it.month == distinctDates.first().second &&
                it.day == distinctDates.first().third
        }
        val withTime = sameDate.filter { it.hour != null && it.minute != null }
        val distinctTimes = withTime.map { it.hour to it.minute }.distinct()
        if (distinctTimes.size > 1) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("Conflicting deadline times were found, so the deadline was left unset. Confirm the correct deadline."),
                requiresReview = true,
            )
        }
        val chosen = withTime.firstOrNull() ?: sameDate.first()

        val flags = mutableListOf<String>()
        if (chosen.ambiguousDayMonth) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("A deadline date was ambiguous, so the deadline was left unset."),
                requiresReview = true,
            )
        }
        if (chosen.yearAssumed) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("A deadline date had no year, so the deadline was left unset."),
                requiresReview = true,
            )
        }
        if (chosen.hour == null || chosen.minute == null) {
            return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("A deadline date had no clear time, so the deadline was left unset."),
                requiresReview = true,
            )
        }
        val iso = buildDeadlineIso(chosen.year, chosen.month, chosen.day, chosen.hour, chosen.minute)
            ?: return StrictDeadlineOutcome(
                deadline = null,
                flags = listOf("The deadline date could not be read, so the deadline was left unset."),
                requiresReview = true,
            )
        return StrictDeadlineOutcome(
            deadline = DeadlineResult(
                isoUtc = iso,
                fromKeywordLine = true,
                ambiguousDayMonth = false,
                timeAssumed = false,
                yearAssumed = false,
            ),
            flags = flags,
            requiresReview = false,
        )
    }

    private fun buildDeadlineIso(year: Int, month: Int, day: Int, hour: Int, minute: Int): String? {
        val date = buildDate(year, month, day) ?: return null
        val calendar = Calendar.getInstance().apply {
            this.time = date
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return isoUtcFormat.format(calendar.time)
    }

    private fun findAllDates(line: String, now: Date): List<ParsedDate> {
        val out = mutableListOf<ParsedDate>()
        var remaining = line
        var offset = 0
        while (remaining.isNotEmpty()) {
            val parsed = findDate(remaining, now) ?: break
            out += parsed.copy(
                startIndex = parsed.startIndex + offset,
                endIndex = parsed.endIndex + offset,
            )
            val advance = parsed.endIndex.coerceAtLeast(1)
            remaining = remaining.substring(advance)
            offset += advance
        }
        return out
    }

    private data class VenueOutcome(
        val flags: List<String>,
        val requiresReview: Boolean,
    )

    private fun checkVenue(lines: List<String>): VenueOutcome {
        val flags = linkedSetOf<String>()
        var requiresReview = false
        val joined = lines.joinToString("\n")
        if (venueUncertain.containsMatchIn(joined)) {
            flags += "The venue is not confirmed in the notice. Confirm it before relying on it."
            requiresReview = true
        }
        if (venueAmbiguousChoices.containsMatchIn(joined)) {
            flags += "The venue is ambiguous in the notice. Confirm the correct room or hall."
            requiresReview = true
        }
        val labeledVenues = lines.mapNotNull { line ->
            venueLabelLine.find(line)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }.filter { value ->
            !venueUncertain.containsMatchIn(value) &&
                !Regex("""(?i)^(?:tba|tbd|to be)\b""").containsMatchIn(value)
        }.map {
            it.lowercase(Locale.US).replace(Regex("""\s+"""), " ").trimEnd('.', ',', ';', ':')
        }.distinct()
        if (labeledVenues.size > 1) {
            flags += "Conflicting venues were mentioned. Confirm the correct venue."
            requiresReview = true
        }
        return VenueOutcome(flags.toList(), requiresReview)
    }

    private fun parseLine(line: String, now: Date): DeadlineResult? {
        val parsed = findDate(line, now) ?: return null
        val date = buildDate(parsed.year, parsed.month, parsed.day) ?: return null
        val time = findTime(line, parsed.endIndex)
        val calendar = Calendar.getInstance().apply {
            this.time = date
            if (time != null) {
                set(Calendar.HOUR_OF_DAY, time.first)
                set(Calendar.MINUTE, time.second)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            } else {
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
        val iso = isoUtcFormat.format(calendar.time)
        return DeadlineResult(
            isoUtc = iso,
            fromKeywordLine = false,
            ambiguousDayMonth = parsed.ambiguousDayMonth,
            timeAssumed = time == null,
            yearAssumed = parsed.yearAssumed,
        )
    }

    private fun findDate(line: String, now: Date = Date()): ParsedDate? {
        ymdDate.find(line)?.let { match ->
            val year = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val day = match.groupValues[3].toInt()
            if (validDate(year, month, day)) {
                return ParsedDate(year, month, day, match.range.last + 1, false, false, match.range.first)
            }
        }
        dmyDate.find(line)?.let { match ->
            val a = match.groupValues[1].toInt()
            val b = match.groupValues[2].toInt()
            val rawYear = match.groupValues[3].toInt()
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            val (day, month, ambiguous) = when {
                a > 12 && b <= 12 -> Triple(a, b, false)
                b > 12 && a <= 12 -> Triple(b, a, false)
                else -> Triple(a, b, a != b)
            }
            if (validDate(year, month, day)) {
                return ParsedDate(year, month, day, match.range.last + 1, ambiguous, false, match.range.first)
            }
        }
        dayMonthNameDate.find(line)?.let { match ->
            val day = match.groupValues[1].toInt()
            val month = monthNumbers[match.groupValues[2].lowercase(Locale.US)] ?: return@let
            val yearText = match.groupValues[3]
            val year = yearText.toIntOrNull() ?: nowYearWithRollover(month, day, now)
            if (validDate(year, month, day)) {
                return ParsedDate(
                    year = year,
                    month = month,
                    day = day,
                    endIndex = match.range.last + 1,
                    ambiguousDayMonth = false,
                    yearAssumed = yearText.isBlank(),
                    startIndex = match.range.first,
                )
            }
        }
        monthNameDayDate.find(line)?.let { match ->
            val month = monthNumbers[match.groupValues[1].lowercase(Locale.US)] ?: return@let
            val day = match.groupValues[2].toInt()
            val yearText = match.groupValues[3]
            val year = yearText.toIntOrNull() ?: nowYearWithRollover(month, day, now)
            if (validDate(year, month, day)) {
                return ParsedDate(
                    year = year,
                    month = month,
                    day = day,
                    endIndex = match.range.last + 1,
                    ambiguousDayMonth = false,
                    yearAssumed = yearText.isBlank(),
                    startIndex = match.range.first,
                )
            }
        }
        return null
    }

    private fun findTime(line: String, afterIndex: Int): Pair<Int, Int>? {
        val tail = line.substring(afterIndex.coerceAtMost(line.length))
        clockTime.find(tail)?.let { match ->
            var hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            val suffix = match.groupValues[3].lowercase(Locale.US)
            if (hour > 23 || minute > 59) return null
            if (suffix == "pm" && hour < 12) hour += 12
            if (suffix == "am" && hour == 12) hour = 0
            return hour to minute
        }
        hourAmPm.find(tail)?.let { match ->
            var hour = match.groupValues[1].toInt()
            val suffix = match.groupValues[2].lowercase(Locale.US)
            if (hour > 12) return null
            if (suffix == "pm" && hour < 12) hour += 12
            if (suffix == "am" && hour == 12) hour = 0
            return hour to 0
        }
        return null
    }

    private fun buildDate(year: Int, month: Int, day: Int): Date? {
        return try {
            Calendar.getInstance().apply {
                clear()
                isLenient = false
                set(year, month - 1, day)
            }.time
        } catch (_: Exception) {
            null
        }
    }

    private fun validDate(year: Int, month: Int, day: Int): Boolean {
        if (year !in 1900..2100 || month !in 1..12 || day !in 1..31) return false
        return buildDate(year, month, day) != null
    }

    private fun nowYearWithRollover(month: Int, day: Int, now: Date): Int {
        val calendar = Calendar.getInstance().apply { time = now }
        val currentYear = calendar.get(Calendar.YEAR)
        val candidate = Calendar.getInstance().apply {
            clear()
            isLenient = false
            set(currentYear, month - 1, day)
        }
        return if (candidate.timeInMillis < now.time - 30L * 24 * 60 * 60 * 1000) {
            currentYear + 1
        } else {
            currentYear
        }
    }

    private fun containsDate(line: String): Boolean = findDate(line) != null

    /* ------------------------------------------------------------------ */
    /* audience                                                           */
    /* ------------------------------------------------------------------ */

    private data class AudienceResult(
        val audience: String,
        val classId: String,
        val sectionId: String?,
        val flags: List<String>,
    )

    private fun selectAudience(text: String, targets: List<PublishTarget>): AudienceResult {
        if (targets.isEmpty()) {
            return AudienceResult(
                audience = "section",
                classId = "",
                sectionId = null,
                flags = listOf("No permitted publish target was returned for this account."),
            )
        }

        val textLower = text.lowercase(Locale.US)
        val sectionTargets = targets.filter { !it.sectionId.isNullOrBlank() }
        val sectionMatches = sectionTargets.filter { target ->
            val section = target.sectionId ?: return@filter false
            sectionMention(textLower, section)
        }
        if (sectionMatches.size == 1) {
            return audienceFor(sectionMatches.first(), emptyList())
        }
        if (sectionMatches.size > 1) {
            val classMatch = sectionMatches.firstOrNull {
                textLower.contains(it.classId.lowercase(Locale.US))
            } ?: sectionMatches.first()
            return audienceFor(
                classMatch,
                listOf("The PDF mentions more than one permitted section. Confirm the audience."),
            )
        }

        val classMatches = targets.filter { textLower.contains(it.classId.lowercase(Locale.US)) }
        if (classMatches.size == 1) {
            return audienceFor(classMatches.first(), emptyList())
        }
        if (classMatches.size > 1) {
            return audienceFor(
                classMatches.first(),
                listOf("The PDF mentions more than one permitted class. Confirm the audience."),
            )
        }

        val mentionedSections = Regex("""(?i)\b(?:section|sec\.?)\s*[-:#]?\s*([a-z0-9][a-z0-9.\-]*)""")
            .findAll(text)
            .map { it.groupValues[1].trimEnd('.', ',', ';', ':') }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        if (mentionedSections.isNotEmpty()) {
            return AudienceResult(
                audience = "section",
                classId = "",
                sectionId = null,
                flags = listOf(
                    "The PDF mentions Section ${mentionedSections.joinToString(", ")} but that is not in your permitted targets. Choose a permitted audience.",
                ),
            )
        }

        if (targets.size == 1) {
            return audienceFor(
                targets.first(),
                listOf("Audience was not stated clearly. It was preselected from your only permitted target; confirm it."),
            )
        }

        return AudienceResult(
            audience = "section",
            classId = "",
            sectionId = null,
            flags = listOf("Audience is unclear. Choose one of your permitted class/section targets."),
        )
    }

    private fun audienceFor(target: PublishTarget, extraFlags: List<String>): AudienceResult {
        val section = target.sectionId?.takeIf { it.isNotBlank() }
        return AudienceResult(
            audience = if (section == null) "class" else "section",
            classId = target.classId,
            sectionId = section,
            flags = extraFlags,
        )
    }

    private fun sectionMention(textLower: String, section: String): Boolean {
        val escaped = Pattern.quote(section.lowercase(Locale.US))
        val before = Regex("""\b(?:section|sec\.?|sec)\s*[-:#]?\s*$escaped\b""")
        val after = Regex("""\b$escaped\s*(?:section|sec\.?)\b""")
        return before.containsMatchIn(textLower) || after.containsMatchIn(textLower)
    }

    private data class TitleResult(
        val title: String,
        val lineIndex: Int?,
        val fromFileName: Boolean,
    )
}

/** A draft prefilled from PDF text, with everything the rep must review. */
data class PdfDraft(
    val title: String,
    val body: String,
    val deadlineIso: String?,
    val audience: String,
    val classId: String,
    val sectionId: String?,
    val reviewFlags: List<String>,
)

/** A notice prefilled for the personal inbox, with local relevance. */
data class PersonalNoticeDraft(
    val title: String,
    val body: String,
    /** Concise, readable summary used as the saved body for imported notices. */
    val summary: String,
    /** Cleaned original extracted text, kept locally under "View original text". */
    val originalText: String,
    val intendedAudience: String,
    val deadlineIso: String?,
    val relevance: NoticeRelevance,
    val reviewFlags: List<String>,
    /** True when critical uncertainty should route the import through review. */
    val requiresReview: Boolean = false,
)
