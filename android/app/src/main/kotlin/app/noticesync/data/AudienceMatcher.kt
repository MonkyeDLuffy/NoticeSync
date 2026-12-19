package app.noticesync.data

import java.util.Locale

/**
 * Extracts a human-readable intended audience from notice text and compares it
 * with the signed-in user's saved class profile.
 *
 * Sections and academic groups are kept separate:
 *   - "Group B" is an alphabetic group and only matches profile GroupType.ALPHABET "B"
 *   - "Group 2" is a numeric group and only matches profile GroupType.NUMBER "2"
 *   - "Group B/2" is a combined label and is treated as ambiguous (B ≠ 2)
 *
 * The result is deliberately conservative:
 *   - For you       — the audience clearly includes the user
 *   - Not yours     — the audience explicitly names another section/class/year/group
 *   - Needs review  — no audience, a combined/ambiguous group, or incomplete profile
 */
object AudienceMatcher {

    data class Result(
        val relevance: NoticeRelevance,
        val flags: List<String> = emptyList(),
    )

    data class GroupRef(val type: GroupType, val value: String)

    data class Extraction(
        val label: String,
        val sections: Set<String>,
        val years: Set<Int>,
        val courseCodes: Set<String>,
        val allStudents: Boolean,
        val mentionsProfileCourse: Boolean,
        val hasAudienceHint: Boolean,
        val groups: Set<GroupRef> = emptySet(),
        /** Combined labels such as "B/2" that must not be guessed as B or 2. */
        val ambiguousGroups: Set<String> = emptySet(),
    )

    private val sectionPatterns = listOf(
        Regex("""(?i)\b(?:section|sec\.?)\s*[-:#]?\s*([a-z0-9][a-z0-9.\-]*)"""),
        Regex("""(?i)\b([a-z0-9][a-z0-9.\-]*)\s+(?:section|sec\.?)\b"""),
    )
    private val combinedGroupPatterns = listOf(
        Regex("""(?i)\b(?:group|grp\.?)\s*[-:#]?\s*([a-z]{1,4})\s*/\s*(\d{1,4})\b"""),
        Regex("""(?i)(?<![a-z0-9])([a-z]{1,2})\s*/\s*(\d{1,3})\b"""),
    )
    private val referenceLine = Regex(
        """(?i)^\s*(?:ref(?:erence)?\.?\s*(?:no\.?|number)?|file\s*no\.?|circular\s*no\.?|notice\s*no\.?|our\s+ref\.?|your\s+ref\.?)\s*[:\-.#/]""",
    )
    private val alphabetGroupPatterns = listOf(
        Regex("""(?i)\b(?:group|grp\.?)\s*[-:#]?\s*([a-z]{1,4})\b(?!\s*/)"""),
        Regex("""(?i)\b(?:alphabet(?:ic)?)\s+group\s*[-:#]?\s*([a-z]{1,4})\b"""),
    )
    private val numberGroupPatterns = listOf(
        Regex("""(?i)\b(?:group|grp\.?)\s*[-:#]?\s*(\d{1,4})\b"""),
        Regex("""(?i)\b(?:number|numeric)\s+group\s*[-:#]?\s*(\d{1,4})\b"""),
    )
    private val classCodeYear = Regex("""\b([A-Za-z]{2,10})\s*[-–—/ ]\s*(20\d{2})\b""")
    private val yearPatterns = listOf(
        Regex("""(?i)\b(?:batch|year)\s*(?:of\s*)?(20\d{2})\b"""),
        Regex("""(?i)\b(20\d{2})\s*(?:batch|year)\b"""),
    )
    private val acronymCourse = Regex(
        """(?i)\b([A-Z]{2,10})\s+(?:students|student|department|dept\.?|branch|course)\b""",
    )
    private val departmentCourse = Regex(
        """(?i)\b(?:department|dept\.?|branch|course)\s+(?:of\s+)?([A-Za-z][A-Za-z0-9&.\-]{1,})\b""",
    )
    private val allStudents = Regex(
        """(?i)\b(?:all|every|entire|whole)\s+(?:students?|sections?|classes?|batches?|class)\b""",
    )
    private val genericAudience = Regex(
        """(?i)\b(?:students?|class|section|batch|semester|department|branch|course|group)\b""",
    )

    private val stopWords = setOf(
        "about", "after", "all", "and", "are", "batch", "before", "class",
        "course", "date", "deadline", "department", "dept", "for", "from",
        "has", "have", "is", "may", "must", "notice", "of", "on", "only",
        "or", "section", "sem", "semester", "should", "students", "the",
        "this", "to", "will", "with", "year",
        // Month names are dates, not class codes.
        "january", "february", "march", "april", "may", "june", "july",
        "august", "september", "october", "november", "december",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept",
        "oct", "nov", "dec",
    )

    private val groupStopWords = setOf(
        "an", "the", "all", "and", "or", "for", "from", "of", "to", "in",
        "on", "at", "by", "is", "are", "will", "has", "have", "may", "must",
        "no", "not", "member", "members", "student", "students", "notice",
        "exam", "exams", "test", "tests", "assignment", "project", "work",
        "activity", "discussion", "meeting", "class", "classes", "section",
        "batch", "date", "time", "venue", "room", "hall", "only", "each",
        "every", "any", "both", "two", "one", "three", "four", "five", "name",
        "id", "ids", "admin", "admins", "chat", "whatsapp", "message", "info",
        "please", "kindly", "here", "there", "this", "that", "these", "those",
        "with", "without", "under", "over", "per", "via", "into", "onto",
        "your", "their", "our", "its", "be", "been", "being", "was", "were",
        "do", "does", "did", "can", "could", "should", "would", "as", "if",
        "so", "than", "then", "too", "very", "just", "also", "but", "about",
    )

    /** Extracts the audience label from notice text, or an empty string. */
    fun extractLabel(text: String, profile: AudienceProfile?): String {
        return extract(text, profile).label
    }

    /** Compares the intended audience with the user's saved class profile. */
    fun evaluate(text: String, profile: AudienceProfile?): Result {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return Result(
                relevance = NoticeRelevance.NEEDS_REVIEW,
                flags = listOf("Audience is missing. Add who this notice is for."),
            )
        }

        val extraction = extract(trimmed, profile)
        if (profile == null ||
            profile.courseBranch.isBlank() ||
            profile.batchYear <= 0 ||
            profile.section.isBlank()
        ) {
            return Result(
                relevance = NoticeRelevance.NEEDS_REVIEW,
                flags = listOf("Your class profile is incomplete, so relevance needs review."),
            )
        }

        val userSection = AcademicGroup.normalizeSection(profile.section) ?: profile.section.trim()
        val sectionMatch = extraction.sections.any {
            it.equals(userSection, ignoreCase = true)
        }
        val sectionMismatch = extraction.sections.isNotEmpty() && !sectionMatch

        val yearMatch = extraction.years.contains(profile.batchYear)
        val yearMismatch = extraction.years.isNotEmpty() && !yearMatch

        val profileCodes = courseAliases(profile.courseBranch)
        val courseMatch = extraction.courseCodes.any { it.lowercase(Locale.US) in profileCodes }
        val courseMismatch = extraction.courseCodes.isNotEmpty() && !courseMatch

        val profileGroupValue = AcademicGroup.normalizeValue(profile.groupType, profile.groupValue)
        val profileHasGroup = profile.groupType != GroupType.NONE && profileGroupValue != null
        val groupMatch = profileHasGroup && extraction.groups.any {
            it.type == profile.groupType && it.value == profileGroupValue
        }
        val groupMismatch = extraction.groups.isNotEmpty() && !groupMatch
        val combinedUnresolved = extraction.ambiguousGroups.isNotEmpty() && !groupMatch

        val hardMismatch = sectionMismatch || yearMismatch || courseMismatch
        val explicitMatch = sectionMatch || yearMatch || courseMatch || groupMatch ||
            extraction.allStudents || extraction.mentionsProfileCourse

        return when {
            hardMismatch -> Result(
                relevance = NoticeRelevance.NOT_YOURS,
                flags = listOf("This notice names a different class, batch, or section than your profile."),
            )
            combinedUnresolved -> Result(
                relevance = NoticeRelevance.NEEDS_REVIEW,
                flags = listOf(
                    "This notice uses a combined group label (e.g. B/2), so group matching is " +
                        "ambiguous. Confirm whether it includes your group.",
                ),
            )
            groupMismatch -> Result(
                relevance = NoticeRelevance.NOT_YOURS,
                flags = listOf("This notice names a different group than your profile."),
            )
            explicitMatch -> Result(relevance = NoticeRelevance.FOR_YOU)
            extraction.hasAudienceHint || genericAudience.containsMatchIn(trimmed) -> Result(
                relevance = NoticeRelevance.NEEDS_REVIEW,
                flags = listOf("The audience is unclear. Confirm who this notice is for."),
            )
            else -> Result(
                relevance = NoticeRelevance.NEEDS_REVIEW,
                flags = listOf("No audience was found. Add who this notice is for."),
            )
        }
    }

    /** Shared extraction used by both import and relevance recalculation. */
    fun extract(text: String, profile: AudienceProfile?): Extraction {
        // Reference/circular header lines (e.g. "Ref: GEC/ACAD/2026/118") are
        // not audience information and must not look like a class code or group.
        val cleaned = text.lines()
            .filterNot { referenceLine.containsMatchIn(it) }
            .joinToString("\n")
        val sections = extractSections(cleaned)
        val groupExtraction = extractGroups(cleaned)
        val classMatches = classCodeYear.findAll(cleaned).toList()
        val classCodes = linkedSetOf<String>()
        val years = linkedSetOf<Int>()

        classMatches.forEach { match ->
            val code = match.groupValues[1]
            if (code.lowercase(Locale.US) !in stopWords) {
                classCodes += code.uppercase(Locale.US)
                match.groupValues[2].toIntOrNull()?.let { years += it }
            }
        }
        yearPatterns.forEach { pattern ->
            pattern.findAll(cleaned).forEach { match ->
                match.groupValues[1].toIntOrNull()?.let { years += it }
            }
        }

        val otherCodes = linkedSetOf<String>()
        acronymCourse.findAll(cleaned).forEach { match ->
            val code = match.groupValues[1]
            if (code.lowercase(Locale.US) !in stopWords) otherCodes += code.uppercase(Locale.US)
        }
        classCodes += otherCodes

        val profileCodes = profile?.let { courseAliases(it.courseBranch) } ?: emptySet()
        val mentionsProfileCourse = profileCodes.isNotEmpty() &&
            profileCodes.any { code -> Regex("""(?i)\b${Regex.escape(code)}\b""").containsMatchIn(cleaned) }

        val departmentMention = departmentCourse.find(cleaned)?.groupValues?.getOrNull(1)
        if (classCodes.isEmpty() && departmentMention != null &&
            departmentMention.lowercase(Locale.US) !in stopWords
        ) {
            // Keep the department phrase as a label, but do not treat it as a
            // precise class code (it may be a full branch name).
            classCodes += departmentMention.uppercase(Locale.US)
        }

        val all = allStudents.containsMatchIn(cleaned)
        val hasHint = sections.isNotEmpty() || classCodes.isNotEmpty() || years.isNotEmpty() ||
            all || groupExtraction.groups.isNotEmpty() ||
            groupExtraction.ambiguous.isNotEmpty() || genericAudience.containsMatchIn(cleaned)

        val label = buildLabel(
            sections,
            classCodes,
            years,
            all,
            profile,
            mentionsProfileCourse,
            groupExtraction.groups,
            groupExtraction.ambiguous,
        )

        return Extraction(
            label = label,
            sections = sections,
            years = years,
            courseCodes = classCodes,
            allStudents = all,
            mentionsProfileCourse = mentionsProfileCourse,
            hasAudienceHint = hasHint,
            groups = groupExtraction.groups,
            ambiguousGroups = groupExtraction.ambiguous,
        )
    }

    private data class GroupExtraction(
        val groups: Set<GroupRef>,
        val ambiguous: Set<String>,
    )

    private fun extractGroups(text: String): GroupExtraction {
        val groups = linkedSetOf<GroupRef>()
        val ambiguous = linkedSetOf<String>()

        // Combined labels like "Group B/2" or "B/2" are recorded as ambiguous.
        combinedGroupPatterns.forEachIndexed { index, pattern ->
            for (match in pattern.findAll(text)) {
                val alpha = match.groupValues[1].uppercase(Locale.US)
                val number = match.groupValues[2].trimStart('0').ifEmpty { "0" }
                if (alpha.lowercase(Locale.US) in groupStopWords) continue
                // The bare shorthand pattern should not match a prefixed token
                // that the first pattern already handled.
                if (index == 1 && match.range.first > 0) {
                    val before = text[match.range.first - 1]
                    if (before.isLetterOrDigit()) continue
                }
                ambiguous += "$alpha/$number"
            }
        }

        for (pattern in alphabetGroupPatterns) {
            for (match in pattern.findAll(text)) {
                val raw = match.groupValues[1]
                if (raw.lowercase(Locale.US) in groupStopWords) continue
                val value = AcademicGroup.normalizeValue(GroupType.ALPHABET, raw) ?: continue
                groups += GroupRef(GroupType.ALPHABET, value)
            }
        }
        for (pattern in numberGroupPatterns) {
            for (match in pattern.findAll(text)) {
                val value = AcademicGroup.normalizeValue(GroupType.NUMBER, match.groupValues[1])
                    ?: continue
                groups += GroupRef(GroupType.NUMBER, value)
            }
        }

        // A bare "B/2" shorthand may appear without "Group"; keep ambiguous.
        return GroupExtraction(groups = groups, ambiguous = ambiguous)
    }

    private fun extractSections(text: String): Set<String> {
        val sections = linkedSetOf<String>()
        sectionPatterns.forEach { pattern ->
            pattern.findAll(text).forEach { match ->
                val value = match.groupValues[1]
                    .trimEnd('.', ',', ';', ':', ')', ']')
                    .trim()
                if (value.isNotEmpty() &&
                    value.lowercase(Locale.US) !in stopWords
                ) {
                    // Numeric sections (e.g. "Section 5") are valid and must
                    // not be dropped just because they contain no letters.
                    AcademicGroup.normalizeSection(value)?.let { sections += it }
                }
            }
        }
        return sections
    }

    private fun buildLabel(
        sections: Set<String>,
        classCodes: Set<String>,
        years: Set<Int>,
        all: Boolean,
        profile: AudienceProfile?,
        mentionsProfileCourse: Boolean,
        groups: Set<GroupRef>,
        ambiguousGroups: Set<String>,
    ): String {
        if (all && sections.isEmpty() && classCodes.isEmpty() && years.isEmpty() &&
            groups.isEmpty() && ambiguousGroups.isEmpty()
        ) {
            return "All students"
        }

        val parts = mutableListOf<String>()
        if (classCodes.isNotEmpty()) {
            val code = classCodes.first()
            parts += if (years.isNotEmpty()) "$code-${years.first()}" else code
        } else if (years.isNotEmpty()) {
            parts += "Batch ${years.first()}"
        }
        if (sections.isNotEmpty()) {
            parts += "Section ${sections.joinToString(", ")}"
        }
        val groupParts = mutableListOf<String>()
        groups.forEach { group ->
            when (group.type) {
                GroupType.ALPHABET, GroupType.NUMBER -> groupParts += "Group ${group.value}"
                GroupType.NONE -> Unit
            }
        }
        ambiguousGroups.forEach { combined -> groupParts += "Group $combined" }
        if (groupParts.isNotEmpty()) {
            parts += groupParts.distinct().joinToString(", ")
        }
        if (parts.isEmpty() && mentionsProfileCourse && profile != null) {
            parts += profile.courseBranch
        }
        return parts.joinToString(" / ")
    }

    /** Includes common abbreviations so "Computer Science" can match "CSE-2024". */
    private fun courseAliases(courseBranch: String): Set<String> {
        val normalized = courseBranch.lowercase(Locale.US)
        val aliases = linkedSetOf<String>()
        Regex("""[a-z][a-z0-9&.\-]{1,}""").findAll(normalized).forEach { match ->
            val token = match.value.trim('.', '&', '-')
            if (token.length >= 2 && token !in stopWords) aliases += token
        }
        when {
            normalized.contains("computer science") -> aliases += "cse"
            normalized.contains("information technology") -> aliases += "it"
            normalized.contains("electronics") && normalized.contains("communication") -> aliases += "ece"
            normalized.contains("electrical") -> aliases += "eee"
            normalized.contains("mechanical") -> aliases += "me"
            normalized.contains("civil") -> aliases += "ce"
            normalized.contains("artificial intelligence") -> aliases += "ai"
            normalized.contains("data science") -> aliases += "ds"
        }
        return aliases
    }
}
