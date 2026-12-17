package app.noticesync.data

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import java.util.Locale

/** WhatsApp (and WhatsApp Business) are the only packages the listener parses. */
val WHATSAPP_PACKAGES: Set<String> = setOf("com.whatsapp", "com.whatsapp.w4b")

data class ExtractedWhatsAppMessage(
    val sender: String?,
    val text: String,
    val timestamp: Long?,
)

data class ParsedWhatsAppNotification(
    val chatKey: String,
    val stableId: String?,
    val label: String,
    val type: WhatsAppChatType,
    val messages: List<ExtractedWhatsAppMessage>,
    val summaryText: String?,
)

/**
 * Parses a WhatsApp conversation notification into individual messages.
 *
 * Only notification metadata exposed by Android is read here. Summary
 * notifications, status/broadcast chats, and placeholder-only messages are
 * filtered by the caller. No message body is persisted by this parser.
 */
object WhatsAppNotificationParser {

    private val whitespace = Regex("""\s+""")

    fun parse(
        packageName: String,
        tag: String?,
        notification: Notification,
    ): ParsedWhatsAppNotification? {
        if (packageName !in WHATSAPP_PACKAGES) return null
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null

        val extras = notification.extras ?: Bundle.EMPTY
        if (extras.getBoolean("android.isGroupSummary", false)) return null
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)
            ?.toString()
            ?.trim()
            ?.replace(whitespace, " ")
            ?.takeIf { it.isNotEmpty() }

        val rawLabel = extras.getCharSequence("android.conversationTitle")
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: return null
        val label = rawLabel.trim().replace(whitespace, " ").take(120)
        if (label.isBlank()) return null

        val cleanTag = tag?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val tagLower = cleanTag?.lowercase(Locale.US)
        // Status updates and newsletter/channel broadcasts are not chats.
        if (tagLower != null &&
            (tagLower.endsWith("@broadcast") || tagLower.endsWith("@newsletter"))
        ) {
            return null
        }
        val tagIsConversationJid = cleanTag != null &&
            cleanTag.contains("@") &&
            cleanTag.none { it.isWhitespace() }

        val shortcutId = notificationShortcutId(notification)
            ?: extras.getCharSequence("android.shortcutId")?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() }

        val stableId = when {
            tagIsConversationJid -> cleanTag
            !shortcutId.isNullOrBlank() -> "shortcut:$shortcutId"
            else -> null
        }

        // Aggregate notifications titled only with the app name have no chat.
        val labelLower = label.lowercase(Locale.US)
        if (stableId == null && (labelLower == "whatsapp" || labelLower == "whatsapp business")) {
            return null
        }

        val messages = extractMessages(extras)

        val type = when {
            tagLower != null && tagLower.endsWith("@g.us") -> WhatsAppChatType.GROUP
            tagLower != null && (
                tagLower.endsWith("@s.whatsapp.net") ||
                    tagLower.endsWith("@c.us") ||
                    tagLower.endsWith("@lid")
                ) -> WhatsAppChatType.DIRECT
            extras.containsKey("android.isGroupConversation") ->
                if (extras.getBoolean("android.isGroupConversation", false)) {
                    WhatsAppChatType.GROUP
                } else {
                    WhatsAppChatType.DIRECT
                }
            messages.any { m ->
                val sender = m.sender?.trim().orEmpty()
                sender.isNotEmpty() &&
                    !sender.equals("you", ignoreCase = true) &&
                    !sender.equals(label, ignoreCase = true)
            } -> WhatsAppChatType.GROUP
            messages.isNotEmpty() -> WhatsAppChatType.DIRECT
            else -> WhatsAppChatType.UNKNOWN
        }

        val chatKey = if (stableId != null) {
            WhatsAppRules.chatKeyForStable(stableId)
        } else {
            WhatsAppRules.chatKeyForFallback(type, label)
        }

        return ParsedWhatsAppNotification(
            chatKey = chatKey,
            stableId = stableId,
            label = label,
            type = type,
            messages = messages,
            summaryText = summaryText,
        )
    }

    private fun notificationShortcutId(notification: Notification): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return notification.shortcutId?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractMessages(extras: Bundle): List<ExtractedWhatsAppMessage> {
        val fromMessagingStyle = extractMessagingStyleMessages(extras)
        if (fromMessagingStyle.isNotEmpty()) return fromMessagingStyle

        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (bigText != null) {
            return listOf(ExtractedWhatsAppMessage(sender = null, text = bigText, timestamp = null))
        }

        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (text != null) {
            return listOf(ExtractedWhatsAppMessage(sender = null, text = text, timestamp = null))
        }

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (lines != null) {
            return lines.mapNotNull { line ->
                val value = line?.toString()?.trim().orEmpty()
                value.takeIf { it.isNotEmpty() }?.let {
                    ExtractedWhatsAppMessage(sender = null, text = it, timestamp = null)
                }
            }
        }
        return emptyList()
    }

    @Suppress("DEPRECATION")
    private fun extractMessagingStyleMessages(extras: Bundle): List<ExtractedWhatsAppMessage> {
        val raw = try {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val result = mutableListOf<ExtractedWhatsAppMessage>()
        for (item in raw) {
            val bundle = item as? Bundle ?: continue
            val text = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            if (text.isBlank()) continue
            val senderPerson = personExtra(bundle, "sender_person")
            val sender = senderPerson?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: bundle.getCharSequence("sender")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val time = bundle.getLong("time", 0L).takeIf { it > 0L }
            result += ExtractedWhatsAppMessage(sender = sender, text = text, timestamp = time)
        }
        return result
    }

    private fun personExtra(bundle: Bundle, key: String): Person? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                bundle.getParcelable(key, Person::class.java)
            } else {
                @Suppress("DEPRECATION")
                bundle.getParcelable(key) as? Person
            }
        } catch (_: Exception) {
            null
        }
    }
}
