package app.noticesync.data

import java.util.Locale

/**
 * Extracts a human-readable intended audience from notice text and compares it
 * with the signed-in user's saved class profile.
 *
 * The result is deliberately conservative:
 *   - For you       — the audience clearly includes the user
 *   - Not yours     — the audience explicitly names another section/class/year
 *   - Needs review  — no audience, or an audience that cannot be matched safely
 */
object AudienceMatcher {

    data class Result(
        val relevance: NoticeRelevance,
        val flags: List<String> = emptyList(),
    )

    data class Extraction(
        val label: String,
        val sections: Set<String>,
        val years: Set<Int>,
        val courseCodes: Set<String>,
        val allStudents: Boolean,
        val mentionsProfileCourse: Boolean,
        val hasAudienceHint: Boolean,
    )

    private val sectionPatterns = listOf(
        Regex("""(?i)\b(?:section|sec\.?)\s*[-:#]?\s*([a-z0-9][a-z0-9.\-]*)"""),
        Regex("""(?i)\b([a-z0-9][a-z0-9.\-]*)\s+(?:section|sec\.?)\b"""),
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
        """(?i)\b(?:students?|class|section|batch|semester|department|branch|course)\b""",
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

        val userSection = profile.section.trim()
        val sectionMatch = extraction.sections.any { it.equals(userSection, ignoreCase = true) }
        val sectionMismatch = extraction.sections.isNotEmpty() && !sectionMatch

        val yearMatch = extraction.years.contains(profile.batchYear)
        val yearMismatch = extraction.years.isNotEmpty() && !yearMatch

        val profileCodes = courseAliases(profile.courseBranch)
        val courseMatch = extraction.courseCodes.any { it.lowercase(Locale.US) in profileCodes }
        val courseMismatch = extraction.courseCodes.isNotEmpty() && !courseMatch

        val explicitMismatch = sectionMismatch || yearMismatch || courseMismatch
        val explicitMatch = sectionMatch || yearMatch || courseMatch || extraction.allStudents ||
            extraction.mentionsProfileCourse

        return when {
            explicitMismatch -> Result(
                relevance = NoticeRelevance.NOT_YOURS,
                flags = listOf("This notice names a different class, batch, or section than your profile."),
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
        val sections = extractSections(text)
        val classMatches = classCodeYear.findAll(text).toList()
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
            pattern.findAll(text).forEach { match ->
                match.groupValues[1].toIntOrNull()?.let { years += it }
            }
        }

        val otherCodes = linkedSetOf<String>()
        acronymCourse.findAll(text).forEach { match ->
            val code = match.groupValues[1]
            if (code.lowercase(Locale.US) !in stopWords) otherCodes += code.uppercase(Locale.US)
        }
        classCodes += otherCodes

        val profileCodes = profile?.let { courseAliases(it.courseBranch) } ?: emptySet()
        val mentionsProfileCourse = profileCodes.isNotEmpty() &&
            profileCodes.any { code -> Regex("""(?i)\b${Regex.escape(code)}\b""").containsMatchIn(text) }

        val departmentMention = departmentCourse.find(text)?.groupValues?.getOrNull(1)
        if (classCodes.isEmpty() && departmentMention != null &&
            departmentMention.lowercase(Locale.US) !in stopWords
        ) {
            // Keep the department phrase as a label, but do not treat it as a
            // precise class code (it may be a full branch name).
            classCodes += departmentMention.uppercase(Locale.US)
        }

        val all = allStudents.containsMatchIn(text)
        val hasHint = sections.isNotEmpty() || classCodes.isNotEmpty() || years.isNotEmpty() ||
            all || genericAudience.containsMatchIn(text)

        val label = buildLabel(sections, classCodes, years, all, profile, mentionsProfileCourse)

        return Extraction(
            label = label,
            sections = sections,
            years = years,
            courseCodes = classCodes,
            allStudents = all,
            mentionsProfileCourse = mentionsProfileCourse,
            hasAudienceHint = hasHint,
        )
    }

    private fun extractSections(text: String): Set<String> {
        val sections = linkedSetOf<String>()
        sectionPatterns.forEach { pattern ->
            pattern.findAll(text).forEach { match ->
                val value = match.groupValues[1]
                    .trimEnd('.', ',', ';', ':', ')', ']')
                    .trim()
                if (value.isNotEmpty() &&
                    value.lowercase(Locale.US) !in stopWords &&
                    value.any { it.isLetter() }
                ) {
                    sections += value.uppercase(Locale.US)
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
    ): String {
        if (all) return "All students"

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
