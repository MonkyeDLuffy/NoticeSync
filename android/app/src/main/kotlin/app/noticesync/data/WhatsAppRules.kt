package app.noticesync.data

import java.security.MessageDigest
import java.util.Locale

/** Whether a detected WhatsApp chat is a group, a one-to-one chat, or unclassified. */
enum class WhatsAppChatType(val label: String) {
    GROUP("Group"),
    DIRECT("Direct"),
    UNKNOWN("Chat");

    companion object {
        fun fromStorage(value: String): WhatsAppChatType =
            entries.firstOrNull { it.name == value } ?: UNKNOWN
    }
}

/** Minimal identity used to detect duplicate (same-name) chats. */
data class WhatsAppChatIdentity(
    val chatKey: String,
    val label: String,
    val type: WhatsAppChatType,
)

/**
 * Pure, local-only rules for WhatsApp notification processing.
 *
 * No Android framework types and no persistence live here so these rules are
 * unit-testable and easy to audit. Nothing in this file sends data off-device
 * or stores message bodies.
 */
object WhatsAppRules {

    private val whitespace = Regex("""\s+""")

    private val summaryPatterns = listOf(
        Regex("""^\d+\s+new\s+messages?\s*(from\s+.*)?$"""),
        Regex("""^\d+\s+messages?\s+from\s+.*$"""),
        Regex("""^\d+\s+(chats?|conversations?)$"""),
        Regex("""^(you have|there are)\s+new\s+messages?.*$"""),
        Regex("""^new\s+messages?\s*(from\s+.*)?$"""),
        Regex("""^summary\s*:.*$"""),
    )

    private val placeholderPatterns = listOf(
        Regex("""^(photo|video|document|audio|voice message|voice note|sticker|gif|image|picture|contact|location|live location|poll|media|media omitted|attachment|file)(\s*[x×]?\s*\d+)?$"""),
        Regex("""^(photo|video|document|audio|voice message|sticker)\s*[-–—]\s*\d+$"""),
        Regex("""^you\s+(sent|received)\s+(a\s+|an\s+)?(photo|video|document|audio|voice message|sticker|gif|image|contact|location|file)$"""),
        Regex("""^(missed\s+)?(voice|video)\s+call(\s*\(?\d+:\d+\)?)?$"""),
        Regex("""^missed\s+(group\s+)?(voice|video)\s+call$"""),
        Regex("""^(this\s+)?message\s+was\s+deleted$"""),
        Regex("""^deleted\s+message$"""),
        Regex("""^document\s*[:\-]\s*.*$"""),
        Regex("""^(\d+\s+)?(photos|videos|documents|files|attachments|images)$"""),
    )

    private val greetingOnly = Regex(
        """^(?:hi+|hello+|hey+|yo|gm|gn|good\s+(?:morning|afternoon|evening|night)|thanks?(?:\s+a\s+lot)?|thank\s+you|ok(?:ay)?|k|yes|no|sure|cool|done|noted|great|nice|fine|hmm+|lol+|haha+)(?:\s+(?:everyone|all|guys|folks|class|team|dear))?[\s!.,?]*$""",
    )

    private val strongNoticeWords = listOf(
        "notice", "circular", "announcement", "reminder", "important", "urgent",
        "deadline", "due", "submit", "submission", "assignment", "homework",
        "exam", "examination", "test", "quiz", "viva", "presentation", "seminar",
        "workshop", "lecture", "tutorial", "practical", "project", "report",
        "attendance", "registration", "register", "fee", "fees", "payment",
        "scholarship", "form", "timetable", "schedule", "reschedule", "postponed",
        "cancelled", "canceled", "holiday", "leave", "marks", "result", "syllabus",
        "upload", "meeting", "event", "competition", "hackathon", "orientation",
        "induction", "consent", "collection", "certificate",
    )

    private val actionWords = listOf(
        "bring", "complete", "fill", "click", "open", "join", "send", "share",
        "read", "check", "visit", "buy", "book", "renew", "update", "pay",
        "collect", "contact", "reply", "confirm", "download", "install", "submit",
    )

    private val strongNoticeRegexes = strongNoticeWords.map { wordRegex(it) }
    private val actionRegexes = actionWords.map { wordRegex(it) }

    private val dateOrTime = Regex(
        """(?i)\b(?:today|tomorrow|tonight|monday|tuesday|wednesday|thursday|friday|saturday|sunday|jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?|\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{1,2}\s*(?:am|pm)|\d{4}[/-]\d{1,2}[/-]\d{1,2}|\d{1,2}[/-]\d{1,2}[/-]\d{2,4})\b""",
    )
    private val linkPattern = Regex("""(?i)\b(?:https?://|www\.)\S+""")
    private val audiencePattern = Regex(
        """(?i)\b(?:section|sec\.?|semester|sem\.?|batch|branch|students?|class|department|dept\.?)\b""",
    )

    fun normalizeLabel(label: String): String =
        label.trim().replace(whitespace, " ").lowercase(Locale.US)

    /** Case-insensitive partial match of a chat/group name against a search query. */
    fun matchesChatLabel(label: String, query: String): Boolean {
        val normalizedQuery = normalizeLabel(query)
        if (normalizedQuery.isEmpty()) return true
        return normalizeLabel(label).contains(normalizedQuery)
    }

    fun chatKeyForStable(stableId: String): String = "id:${stableId.trim()}"

    fun chatKeyForFallback(type: WhatsAppChatType, label: String): String {
        val normalized = normalizeLabel(label)
        return "name:${type.name}:${sha256(normalized).take(16)}"
    }

    /**
     * Returns chat keys that share the same normalized label and type with a
     * different chat. Same-name chats are ambiguous and must not auto-import
     * until they can be identified reliably.
     */
    fun findAmbiguousChatKeys(chats: List<WhatsAppChatIdentity>): Set<String> {
        if (chats.isEmpty()) return emptySet()
        val distinctKeysByLabel = chats.groupBy { chat ->
            chat.type.name to normalizeLabel(chat.label)
        }.mapValues { (_, group) -> group.map { it.chatKey }.distinct().size }
        return chats.filter { chat ->
            (distinctKeysByLabel[chat.type.name to normalizeLabel(chat.label)] ?: 0) > 1
        }.map { it.chatKey }.toSet()
    }

    fun isSummaryText(text: String): Boolean {
        val normalized = text.trim().replace(whitespace, " ").lowercase(Locale.US)
        if (normalized.isEmpty()) return false
        return summaryPatterns.any { it.matches(normalized) }
    }

    fun isAttachmentPlaceholder(text: String): Boolean {
        var cleaned = text.trim()
        // Strip leading emoji/symbols (e.g. WhatsApp's "📷 Photo").
        cleaned = cleaned.replace(Regex("""^[^\p{L}\p{N}]+"""), "").trim()
        if (cleaned.isEmpty()) return false
        cleaned = cleaned.lowercase(Locale.US).replace(whitespace, " ")
        // Drop an optional trailing duration such as "(0:12)".
        val core = cleaned.replace(Regex("""\s*\(\d+:\d+\)\s*$"""), "").trim()
        if (core.isEmpty()) return false
        return placeholderPatterns.any { it.matches(core) }
    }

    fun isReadableText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 2) return false
        if (trimmed.none { it.isLetterOrDigit() }) return false
        if (isSummaryText(trimmed)) return false
        if (isAttachmentPlaceholder(trimmed)) return false
        return true
    }

    fun isNoticeLike(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 8) return false
        if (!trimmed.any { it.isLetter() }) return false
        val lower = trimmed.lowercase(Locale.US)
        if (greetingOnly.matches(lower)) return false
        if (isSummaryText(trimmed) || isAttachmentPlaceholder(trimmed)) return false

        if (strongNoticeRegexes.any { it.containsMatchIn(trimmed) }) return true

        val hasDateOrTime = dateOrTime.containsMatchIn(trimmed)
        val hasLink = linkPattern.containsMatchIn(trimmed)
        val hasAudience = audiencePattern.containsMatchIn(trimmed)
        val hasAction = actionRegexes.any { it.containsMatchIn(trimmed) }
        return (hasAction || hasAudience) && (hasDateOrTime || hasLink)
    }

    /**
     * Stable per-message dedup key. The message body is hashed and never
     * stored; only this key and a timestamp are persisted.
     */
    fun messageKey(
        chatKey: String,
        timestamp: Long?,
        text: String,
    ): String {
        val normalizedText = text.trim().replace(whitespace, " ")
        val payload = listOf(
            chatKey,
            timestamp?.takeIf { it > 0 }?.toString().orEmpty(),
            normalizedText,
        ).joinToString("\u0000")
        return sha256(payload)
    }

    private fun wordRegex(word: String): Regex =
        Regex("""(?i)(?<![a-z0-9])${Regex.escape(word)}(?![a-z0-9])""")

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
