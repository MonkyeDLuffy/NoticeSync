package app.noticesync

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.noticesync.data.NoticePdfParser
import app.noticesync.data.NoticeRelevance
import app.noticesync.data.NoticeSyncDatabase
import app.noticesync.data.PersonalNotice
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.PersonalNoticeSource
import app.noticesync.data.ReminderRepository
import app.noticesync.data.ReviewDecision
import app.noticesync.data.SessionStore
import app.noticesync.data.WHATSAPP_PACKAGES
import app.noticesync.data.WhatsAppNotificationParser
import app.noticesync.data.WhatsAppRepository
import app.noticesync.data.WhatsAppRules
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Debug-only marker extra used by the debug test notifier; ignored in release builds. */
internal const val DEBUG_WHATSAPP_TEST_EXTRA = "app.noticesync.debug.test_whatsapp"

/**
 * True when Android has granted this app's notification listener access.
 * Reads the system enabled-listeners setting directly so the UI and service
 * reflect revocation immediately.
 */
fun isWhatsAppNotificationAccessGranted(context: Context): Boolean {
    val enabled = try {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
    } catch (_: Exception) {
        null
    } ?: return false
    val expected = ComponentName(context, WhatsAppNotificationListener::class.java)
    if (enabled.isBlank()) return false
    return enabled.split(':').any { entry ->
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return@any false
        if (trimmed.equals(expected.flattenToString(), ignoreCase = true)) return@any true
        val component = ComponentName.unflattenFromString(trimmed)
        component != null &&
            component.packageName.equals(expected.packageName, ignoreCase = true) &&
            component.className.equals(expected.className, ignoreCase = true)
    }
}

/** Maps a debug self-test notification to the WhatsApp package for the listener path. */
internal fun effectiveNotificationPackage(
    context: Context,
    packageName: String,
    notification: Notification,
): String {
    if (BuildConfig.DEBUG &&
        packageName == context.packageName &&
        notification.extras?.getBoolean(DEBUG_WHATSAPP_TEST_EXTRA, false) == true
    ) {
        return "com.whatsapp"
    }
    return packageName
}

/**
 * System-bound notification listener. It only reads WhatsApp conversation
 * notifications while the signed-in account has Auto-import enabled and only
 * imports from chats individually switched ON. All processing is local.
 */
class WhatsAppNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (!isWhatsAppNotificationAccessGranted(this)) return
        val active = try {
            activeNotifications
        } catch (_: Exception) {
            null
        }
        active?.forEach { sbn ->
            dispatch(sbn)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        dispatch(notification)
    }

    private fun dispatch(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        val effectivePackage = effectiveNotificationPackage(this, sbn.packageName, notification)
        if (effectivePackage !in WHATSAPP_PACKAGES) return
        if (!isWhatsAppNotificationAccessGranted(this)) return
        WhatsAppImportEngine.onNotification(
            context = applicationContext,
            packageName = effectivePackage,
            tag = sbn.tag,
            notification = notification,
            postTime = sbn.postTime,
        )
    }
}

/**
 * Serialized local processor for incoming WhatsApp notifications. Detection is
 * metadata-only until a chat is explicitly enabled; message bodies are never
 * saved for disabled chats, and dedup only stores hashes.
 */
object WhatsAppImportEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    fun onNotification(
        context: Context,
        packageName: String,
        tag: String?,
        notification: Notification,
        postTime: Long = System.currentTimeMillis(),
    ) {
        val appContext = context.applicationContext
        scope.launch {
            try {
                processNow(appContext, packageName, tag, notification, postTime)
            } catch (_: Exception) {
                // Never crash the listener service on a malformed notification.
            }
        }
    }

    suspend fun processNow(
        context: Context,
        packageName: String,
        tag: String?,
        notification: Notification,
        postTime: Long = System.currentTimeMillis(),
    ) {
        mutex.withLock {
            processLocked(context, packageName, tag, notification, postTime)
        }
    }

    private suspend fun processLocked(
        context: Context,
        packageName: String,
        tag: String?,
        notification: Notification,
        postTime: Long,
    ) {
        if (!isWhatsAppNotificationAccessGranted(context)) return
        val userId = SessionStore(context).userId?.takeIf { it.isNotBlank() } ?: return
        val database = NoticeSyncDatabase.get(context)
        val whatsAppRepository = WhatsAppRepository(database.whatsAppDao())

        // Master toggle off: do not process (detect or import) anything.
        if (!whatsAppRepository.isAutoImportEnabled(userId)) return

        val parsed = WhatsAppNotificationParser.parse(
            packageName = packageName,
            tag = tag,
            notification = notification,
        ) ?: return

        val now = System.currentTimeMillis()
        val chat = whatsAppRepository.recordDetectedChat(
            userId = userId,
            chatKey = parsed.chatKey,
            stableId = parsed.stableId,
            label = parsed.label,
            type = parsed.type,
            now = now,
        )

        // New chats are OFF by default; ambiguous same-name chats are skipped.
        if (!chat.enabled || chat.ambiguous) return

        val personalNoticeRepository = PersonalNoticeRepository(database.personalNoticeDao())
        val reminderRepository = ReminderRepository(
            context = context,
            dao = database.reminderDao(),
            personalNoticeRepository = personalNoticeRepository,
        )
        val profile = whatsAppRepository.getProfileContext(userId)
        val sourceName = "${chat.type.label} · ${chat.label}"

        for (message in parsed.messages) {
            val text = message.text.trim()
            if (text.isEmpty()) continue
            if (parsed.summaryText != null && text.equals(parsed.summaryText, ignoreCase = true)) {
                continue
            }
            if (!WhatsAppRules.isReadableText(text)) continue

            // Re-check opt-ins immediately before processing each message so
            // turning a chat or the master switch OFF stops future imports.
            if (!whatsAppRepository.isAutoImportEnabled(userId)) return
            if (!whatsAppRepository.isChatEnabled(userId, chat.chatKey)) return

            val messageKey = WhatsAppRules.messageKey(
                chatKey = chat.chatKey,
                timestamp = message.timestamp,
                text = text,
            )
            if (!whatsAppRepository.markMessageSeenIfNew(userId, messageKey, now)) continue
            if (!WhatsAppRules.isNoticeLike(text)) continue

            val draft = NoticePdfParser.parsePersonal(
                text = text,
                fileName = null,
                profile = profile,
            )
            val summary = draft.summary.trim()
            if (summary.isBlank()) continue

            val createdAt = message.timestamp
                ?.takeIf { it in MIN_VALID_MESSAGE_TIME..(now + 5 * 60 * 1000L) }
                ?: now
            val notice = PersonalNotice(
                id = UUID.randomUUID().toString(),
                userId = userId,
                title = draft.title.trim().ifBlank { "WhatsApp notice" },
                body = summary,
                originalText = draft.originalText.trim().takeIf { it.isNotBlank() } ?: text,
                intendedAudience = draft.intendedAudience.trim(),
                deadlineIso = draft.deadlineIso,
                relevance = if (summary.isBlank()) NoticeRelevance.NEEDS_REVIEW else draft.relevance,
                reviewDecision = ReviewDecision.NONE,
                source = PersonalNoticeSource.WHATSAPP,
                sourceName = sourceName,
                createdAt = createdAt,
                updatedAt = now,
            )

            // Final guard right before saving (user may toggle while parsing).
            if (!whatsAppRepository.isAutoImportEnabled(userId)) return
            if (!whatsAppRepository.isChatEnabled(userId, chat.chatKey)) return

            personalNoticeRepository.save(notice)
            reminderRepository.scheduleNoticeReminders(notice)
        }
    }

    private const val MIN_VALID_MESSAGE_TIME = 946_684_800_000L // 2000-01-01T00:00:00Z
}
