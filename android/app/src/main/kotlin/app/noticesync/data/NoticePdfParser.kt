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
    ): PersonalNoticeDraft {
        val rawLines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        val nonEmpty = rawLines.withIndex().filter { it.value.isNotBlank() }

        val (extractedTitle, titleLineIndex, titleFromFileName) = extractTitle(nonEmpty, fileName)
        // Shared/pasted text has no file name. If the first line mixes a heading
        // with metadata (for example "... Deadline: ..."), use the first
        // sentence as a friendlier title while keeping all text in the body.
        val generatedTextTitle = titleFromFileName && fileName.isNullOrBlank()
        val firstSentence = nonEmpty.firstOrNull()?.value
            ?.split(Regex("""(?<=[.!?])\s+"""), limit = 2)
            ?.firstOrNull()
            ?.trim()
            ?.trimEnd('.', '!', '?', ',', ';', ':')
            ?.trim()
            ?.takeIf { it.length <= 140 && isPlausibleTitle(it) }
        val title = if (generatedTextTitle && firstSentence != null) firstSentence else extractedTitle
        val cleanedBody = buildBody(rawLines, titleLineIndex)
        val originalText = cleanedBody.ifBlank { text.trim() }
        val summary = summarizePersonal(cleanedBody)
        val deadlineFlags = mutableListOf<String>()
        val deadline = findStrictDeadline(nonEmpty.map { it.value }, now, deadlineFlags)
        val audienceLabel = AudienceMatcher.extractLabel(text, profile)
        val audienceResult = AudienceMatcher.evaluate(audienceLabel, profile)

        val flags = mutableListOf<String>()
        if (titleFromFileName) {
            flags += if (fileName.isNullOrBlank()) {
                "No clear heading was found, so a title was generated. Edit it if needed."
            } else {
                "Title was taken from the file name. Edit it if the notice has a clearer heading."
            }
        }
        if (cleanedBody.length < 40) {
            flags += "Very little text was found. Check that the body is complete."
        }
        if (summary.isBlank()) {
            flags += "Body could not be summarized from the source. Please edit it."
        }
        flags += deadlineFlags
        flags += audienceResult.flags

        return PersonalNoticeDraft(
            title = title.ifBlank { "Imported notice" },
            body = summary,
            summary = summary,
            originalText = originalText,
            intendedAudience = audienceLabel,
            deadlineIso = deadline?.isoUtc,
            relevance = audienceResult.relevance,
            reviewFlags = flags.distinct(),
        )
    }

    /**
     * Produces a concise, readable summary of an imported notice body for the
     * personal inbox. The summary is generated entirely on-device:
     *
     * - The main announcement or required action comes first.
     * - Exact dates, times, requirements, exceptions, and links are preserved.
     * - Submission method, venue, and links are kept when explicitly stated.
     * - Repeated headers, footers, greetings, and boilerplate are removed.
     * - Missing details are never guessed.
     * - If the text is too ambiguous to summarize safely, a cleaned excerpt is
     *   returned and the caller should flag it for review.
     */
    /**
     * Produces a short, skimmable body for an imported notice, entirely on-device.
     *
     * The body uses at most three labeled fields, each a single short sentence:
     *   - Topic: what the notice is about
     *   - What to do: the required action, if any
     *   - How to do it: submission method, venue, link, or deadline, if stated
     *
     * Unclear or missing fields are omitted. Announcements without an action
     * reduce to a short topic/announcement. If the text cannot produce a useful
     * short body, returns blank so the caller can flag it for review. The full
     * source is never returned here; it stays under "View original text".
     */
    fun summarizePersonal(body: String): String {
        val sentences = body
            .lines()
            .flatMap { line ->
                line.split(Regex("""(?<=[.!?])\s+"""))
            }
            .map { it.trim() }
            .filter { it.length >= 3 }
            .distinct()
        if (sentences.isEmpty()) return ""

        val actionKeywords = listOf(
            "submit", "submission", "hand in", "deliver", "bring", "pay",
            "register", "sign up", "attend", "complete", "return", "provide",
            "show", "present",
        )
        val howKeywords = listOf(
            "venue", "room", "location", "place", "online", "link", "http",
            "www.", "email", "by", "at", "on", "deadline", "due",
        )

        val topic = sentences.firstOrNull { !isNoticeBoilerplate(it) }
        val action = sentences.firstOrNull { s ->
            !isNoticeBoilerplate(s) && actionKeywords.any { s.lowercase().contains(it) }
        }
        val how = sentences.firstOrNull { s ->
            !isNoticeBoilerplate(s) && howKeywords.any { s.lowercase().contains(it) } &&
                s != topic && s != action
        }

        val parts = mutableListOf<String>()
        if (topic != null) parts += "Topic: $topic"
        if (action != null && action != topic) parts += "What to do: $action"
        if (how != null && how != topic && how != action) parts += "How to do it: $how"

        return parts.joinToString(" ")
    }

    private fun isNoticeBoilerplate(line: String): Boolean {
        val l = line.lowercase()
        return l.contains("dear ") ||
            l.contains("thank you") ||
            l.contains("regards") ||
            l.contains("sincerely") ||
            l.contains("for your information") ||
            l.contains("circulated by") ||
            l.contains("issued by") ||
            l.contains("dear students") ||
            l.length < 3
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
    )

    private data class DeadlineResult(
        val isoUtc: String,
        val fromKeywordLine: Boolean,
        val ambiguousDayMonth: Boolean,
        val timeAssumed: Boolean,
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
     * Only returns a deadline when the text is explicit enough: a deadline
     * keyword plus an unambiguous date, year, and time. Anything less stays
     * unset in the personal inbox so the user can fill it in.
     */
    private fun findStrictDeadline(
        lines: List<String>,
        now: Date,
        flags: MutableList<String>,
    ): DeadlineResult? {
        val keywordIndices = lines.indices.filter { deadlineKeyword.containsMatchIn(lines[it]) }
        if (keywordIndices.isEmpty()) {
            flags += "No deadline was found. Add one if this notice has a deadline."
            return null
        }

        val uncertainFlags = mutableListOf<String>()
        for (index in keywordIndices) {
            val combined = listOfNotNull(
                lines[index],
                lines.getOrNull(index + 1),
            ).joinToString(" ")
            val parsed = parseLine(combined, now) ?: continue
            val result = parsed.copy(fromKeywordLine = true)
            when {
                result.ambiguousDayMonth -> uncertainFlags +=
                    "A deadline date was ambiguous, so the deadline was left unset."
                result.yearAssumed -> uncertainFlags +=
                    "A deadline date had no year, so the deadline was left unset."
                result.timeAssumed -> uncertainFlags +=
                    "A deadline date had no clear time, so the deadline was left unset."
                else -> return result
            }
        }

        flags += uncertainFlags
        if (uncertainFlags.isEmpty()) {
            flags += "No clear deadline was found. Add one if this notice has a deadline."
        }
        return null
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
                return ParsedDate(year, month, day, match.range.last + 1, false, false)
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
                return ParsedDate(year, month, day, match.range.last + 1, ambiguous, false)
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
)
