package app.noticesync.data

import java.util.Locale

/**
 * Optional academic group kept separate from the class section.
 *
 * - ALPHABET: e.g. "A", "B", "D" (never assumed to equal a number)
 * - NUMBER:   e.g. "1", "2", "10"
 * - NONE:     no group selected
 */
enum class GroupType(val label: String) {
    NONE("No group"),
    ALPHABET("Alphabet"),
    NUMBER("Number");

    companion object {
        fun fromStorage(value: String?): GroupType =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: NONE
    }
}

/** Pure helpers for normalizing, validating, and displaying profile groups. */
object AcademicGroup {

    const val MAX_VALUE_LENGTH = 10

    /**
     * Normalizes a user-entered group value for [type], or returns null when
     * the value is missing/invalid. Alphabetic values are uppercased; numeric
     * values are canonicalized without leading zeros.
     */
    fun normalizeValue(type: GroupType, raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        return when (type) {
            GroupType.NONE -> null
            GroupType.ALPHABET -> {
                if (!Regex("""^[A-Za-z]{1,$MAX_VALUE_LENGTH}$""").matches(trimmed)) return null
                trimmed.uppercase(Locale.US)
            }
            GroupType.NUMBER -> {
                if (!Regex("""^\d{1,4}$""").matches(trimmed)) return null
                val number = trimmed.toIntOrNull() ?: return null
                if (number !in 1..9999) return null
                number.toString()
            }
        }
    }

    /** User-facing validation message, or null when valid. */
    fun validationError(type: GroupType, raw: String?): String? {
        if (type == GroupType.NONE) return null
        if (raw.isNullOrBlank()) return "Enter a group value"
        return when (type) {
            GroupType.NONE -> null
            GroupType.ALPHABET -> if (normalizeValue(type, raw) == null) {
                "Use letters only (e.g. B or D)"
            } else {
                null
            }
            GroupType.NUMBER -> if (normalizeValue(type, raw) == null) {
                "Enter a number from 1 to 9999 (e.g. 2)"
            } else {
                null
            }
        }
    }

    /** Canonical legacy `lab_group` mirror stored for older clients. */
    fun canonicalLabGroup(type: GroupType, value: String?): String? {
        val normalized = normalizeValue(type, value) ?: return null
        return when (type) {
            GroupType.ALPHABET, GroupType.NUMBER -> "Group $normalized"
            GroupType.NONE -> null
        }
    }

    /**
     * Best-effort classification of legacy free-text `lab_group` values.
     * Combined labels like "B/2" are intentionally NOT guessed and return null
     * so callers can keep them as legacy text requiring explicit review/edit.
     */
    fun parseLegacyLabGroup(raw: String?): Pair<GroupType, String>? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val withoutPrefix = Regex("""^(?:group|grp\.?)\s*[-:#]?\s*(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?: text
        // "Alphabet B" / "Number 2" spellings.
        Regex("""^(?:alphabet(?:ic)?)\s*[-:#]?\s*([A-Za-z]{1,$MAX_VALUE_LENGTH})$""", RegexOption.IGNORE_CASE)
            .find(text)
            ?.let { return GroupType.ALPHABET to it.groupValues[1].uppercase(Locale.US) }
        Regex("""^(?:number|numeric)\s*[-:#]?\s*(\d{1,4})$""", RegexOption.IGNORE_CASE)
            .find(text)
            ?.let { match ->
                val value = normalizeValue(GroupType.NUMBER, match.groupValues[1]) ?: return null
                return GroupType.NUMBER to value
            }
        // Combined shorthand such as "B/2" is ambiguous; do not assume B = 2.
        if (Regex("""^[A-Za-z]{1,$MAX_VALUE_LENGTH}\s*/\s*\d{1,4}$""").matches(withoutPrefix)) return null
        if (Regex("""^\d{1,4}$""").matches(withoutPrefix)) {
            val value = normalizeValue(GroupType.NUMBER, withoutPrefix) ?: return null
            return GroupType.NUMBER to value
        }
        if (Regex("""^[A-Za-z]{1,$MAX_VALUE_LENGTH}$""").matches(withoutPrefix)) {
            return GroupType.ALPHABET to withoutPrefix.uppercase(Locale.US)
        }
        return null
    }

    /** Result of resolving typed profile group fields with legacy fallback. */
    data class StoredGroup(val type: GroupType, val value: String?)

    /**
     * Resolves stored profile group fields. When typed fields are present
     * (including `NONE`, which is how the API represents a cleared group), they
     * are authoritative. Older responses without typed fields fall back to
     * parsing simple legacy `lab_group` values; combined labels like `B/2` stay
     * unresolved legacy text.
     */
    fun resolveStoredGroup(
        hasTypedGroup: Boolean,
        storedType: String?,
        storedValue: String?,
        legacyLabGroup: String?,
    ): StoredGroup {
        if (hasTypedGroup) {
            val type = GroupType.fromStorage(storedType)
            return StoredGroup(type, normalizeValue(type, storedValue))
        }
        val parsed = parseLegacyLabGroup(legacyLabGroup) ?: return StoredGroup(GroupType.NONE, null)
        return StoredGroup(parsed.first, normalizeValue(parsed.first, parsed.second))
    }

    /**
     * Normalizes a saved/entered class section label for matching and display.
     * Numeric sections are canonicalized ("05" -> "5"); other labels are
     * trimmed and uppercased so legacy alphanumeric sections still compare.
     */
    fun normalizeSection(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        normalizeValue(GroupType.NUMBER, trimmed)?.let { return it }
        return trimmed.uppercase(Locale.US)
    }

    /** Infers which selector format matches a saved section label. */
    fun inferSectionType(raw: String?): GroupType {
        val text = raw?.trim().orEmpty()
        return if (text.isNotEmpty() && normalizeValue(GroupType.NUMBER, text) != null) {
            GroupType.NUMBER
        } else {
            GroupType.ALPHABET
        }
    }

    /** User-facing Section validation message for the selected format. */
    fun sectionValidationError(type: GroupType, raw: String?): String? {
        if (raw.isNullOrBlank()) return "Enter Section"
        return when (type) {
            GroupType.NUMBER -> if (normalizeValue(GroupType.NUMBER, raw) == null) {
                "Use numbers only for Section (e.g. 5)"
            } else {
                null
            }
            GroupType.ALPHABET, GroupType.NONE -> if (normalizeValue(GroupType.ALPHABET, raw) == null) {
                "Use letters only for Section (e.g. E)"
            } else {
                null
            }
        }
    }

    /** Profile display for a saved section, keeping unknown legacy text visible. */
    fun sectionDisplayLabel(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "Not set"
        val type = inferSectionType(text)
        val normalized = normalizeValue(type, text) ?: return "$text (legacy)"
        return "${type.label} · $normalized"
    }

    /** Clear display label for Profile / inbox headers. */
    fun displayLabel(type: GroupType, value: String?, legacyLabGroup: String? = null): String {
        val normalized = normalizeValue(type, value)
        if (type != GroupType.NONE && normalized != null) {
            return "${type.label} · $normalized"
        }
        val legacy = legacyLabGroup?.trim().orEmpty()
        if (legacy.isNotEmpty()) return "$legacy (legacy)"
        return type.label
    }

    /** Short header label, e.g. "Number group 2" or "Alphabet group B". */
    fun headerLabel(type: GroupType, value: String?, legacyLabGroup: String? = null): String? {
        val normalized = normalizeValue(type, value)
        if (type != GroupType.NONE && normalized != null) {
            return "${type.label} group $normalized"
        }
        return legacyLabGroup?.trim()?.takeIf { it.isNotEmpty() }
    }
}
