package app.noticesync.data

import java.util.Locale

/**
 * Matches notice text / an extracted audience label against one group's own
 * configured labels and aliases. It never guesses and never widens delivery:
 * an unmatched or ambiguous result returns `label = null` so the admin must
 * explicitly choose an audience.
 */
object GroupAudienceResolver {

    data class Resolution(
        val label: String?,
        val matchedLabels: List<String> = emptyList(),
        val ambiguous: Boolean = false,
        val needsSelection: Boolean = true,
        val reason: String? = null,
    )

    private data class Candidate(val canonical: String, val tokens: List<String>)

    private data class Match(
        val canonical: String,
        val start: Int,
        val end: Int, // inclusive token index
    ) {
        val length: Int get() = end - start + 1
    }

    private fun tokens(value: String): List<String> =
        Regex("[a-z0-9]+")
            .findAll(value.lowercase(Locale.US))
            .map { it.value }
            .toList()

    private fun candidates(labels: List<GroupLabel>): List<Candidate> {
        val out = mutableListOf<Candidate>()
        for (label in labels) {
            val seen = mutableSetOf<String>()
            val phrases = listOf(label.label) + label.aliases
            for (phrase in phrases) {
                val toks = tokens(phrase)
                if (toks.isEmpty()) continue
                val key = toks.joinToString(" ")
                if (seen.add(key)) out += Candidate(label.label, toks)
            }
        }
        return out
    }

    private fun findMatches(textTokens: List<String>, candidate: Candidate): List<Match> {
        val needle = candidate.tokens
        if (needle.isEmpty() || textTokens.size < needle.size) return emptyList()
        val matches = mutableListOf<Match>()
        for (start in 0..(textTokens.size - needle.size)) {
            var same = true
            for (offset in needle.indices) {
                if (textTokens[start + offset] != needle[offset]) {
                    same = false
                    break
                }
            }
            if (same) {
                matches += Match(candidate.canonical, start, start + needle.size - 1)
            }
        }
        return matches
    }

    /**
     * @param sourceText full notice text or the manual audience field
     * @param extractedLabel label returned by [AudienceMatcher], if any
     * @param labels the group's configured labels and aliases
     */
    fun resolve(
        sourceText: String,
        extractedLabel: String,
        labels: List<GroupLabel>,
    ): Resolution {
        if (labels.isEmpty()) {
            return Resolution(
                label = null,
                needsSelection = true,
                reason = "This group has no audience labels configured.",
            )
        }
        val textTokens = tokens(sourceText)
        val cands = candidates(labels)
        val allMatches = cands.flatMap { findMatches(textTokens, it) }

        // A shorter phrase contained inside a longer matched phrase of another
        // label (e.g. "Group B" inside "Group B/2") is not a separate mention.
        val effective = allMatches.filter { match ->
            allMatches.none { other ->
                other.canonical != match.canonical &&
                    other.start <= match.start &&
                    other.end >= match.end &&
                    other.length > match.length
            }
        }

        val matched = linkedSetOf<String>()
        effective.forEach { matched += it.canonical }

        // Also match the extracted audience label exactly against labels/aliases.
        val extractedTokens = tokens(extractedLabel)
        if (extractedTokens.isNotEmpty()) {
            val key = extractedTokens.joinToString(" ")
            cands.filter { it.tokens.joinToString(" ") == key }.forEach { matched += it.canonical }
        }

        val matchedList = matched.toList()
        return when (matchedList.size) {
            1 -> Resolution(
                label = matchedList.first(),
                matchedLabels = matchedList,
                ambiguous = false,
                needsSelection = false,
            )
            0 -> Resolution(
                label = null,
                matchedLabels = emptyList(),
                ambiguous = false,
                needsSelection = true,
                reason = "No configured audience label matched. Select the audience.",
            )
            else -> Resolution(
                label = null,
                matchedLabels = matchedList,
                ambiguous = true,
                needsSelection = true,
                reason = "Audience is ambiguous (matches ${matchedList.joinToString(", ")}). Select one.",
            )
        }
    }

    /** Recipients for a targeted label or an explicit Send to all. */
    fun recipientCount(members: List<GroupMember>, label: String?, sendToAll: Boolean): Int {
        if (sendToAll) return members.size
        if (label.isNullOrBlank()) return 0
        return members.count { it.audienceLabel?.equals(label, ignoreCase = true) == true }
    }
}
