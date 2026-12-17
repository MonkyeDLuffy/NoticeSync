package app.noticesync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle

/**
 * Debug-only test notifier. It posts notifications into Android's notification
 * shade as this debug app; the production listener maps them to the WhatsApp
 * package only when [DEBUG_WHATSAPP_TEST_EXTRA] is present and BuildConfig.DEBUG
 * is true. This lets the real NotificationListenerService binding/permission
 * path be exercised on a device where the real WhatsApp package cannot be
 * driven by adb.
 */
class DebugWhatsAppTestReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "debug_wa_test"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "WhatsApp debug test",
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }

        if (intent.getBooleanExtra("summary", false)) {
            val summary = Notification.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("WhatsApp")
                .setContentText("2 new messages from 2 chats")
                .setGroup("debug_wa_group")
                .setGroupSummary(true)
                .addExtras(Bundle().apply { putBoolean(DEBUG_WHATSAPP_TEST_EXTRA, true) })
                .build()
            manager.notify(999, summary)
            return
        }

        val tag = intent.getStringExtra("tag")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "120363000000000001@g.us"
        val title = intent.getStringExtra("title")?.trim()?.takeIf { it.isNotEmpty() } ?: "Test Group"
        val isGroup = if (intent.hasExtra("group")) {
            intent.getBooleanExtra("group", false)
        } else {
            tag.lowercase().endsWith("@g.us")
        }
        val baseTime = intent.getLongExtra("time", System.currentTimeMillis())

        val messageInputs = mutableListOf<Triple<Long, String, String>>()
        fun addMessage(index: Int) {
            val suffix = if (index == 1) "" else index.toString()
            val text = intent.getStringExtra("text$suffix")?.takeIf { it.isNotBlank() } ?: return
            val sender = intent.getStringExtra("sender$suffix")?.takeIf { it.isNotBlank() }
                ?: if (isGroup) "Alice" else title
            val time = intent.getLongExtra("time$suffix", baseTime + (index - 1))
            messageInputs += Triple(time, text, sender)
        }
        addMessage(1)
        addMessage(2)
        addMessage(3)
        if (messageInputs.isEmpty()) return

        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setAutoCancel(true)
            .setGroup("debug_wa_group")
            .addExtras(
                Bundle().apply {
                    putBoolean(DEBUG_WHATSAPP_TEST_EXTRA, true)
                    intent.getStringExtra("summaryText")?.let {
                        putCharSequence(Notification.EXTRA_SUMMARY_TEXT, it)
                    }
                    if (intent.hasExtra("summaryText")) {
                        putBoolean("debug_has_summary", true)
                    }
                },
            )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val user = Person.Builder().setName("You").build()
            val style = Notification.MessagingStyle(user)
            if (isGroup) style.conversationTitle = title
            style.setGroupConversation(isGroup)
            for ((time, text, sender) in messageInputs) {
                val person = Person.Builder().setName(sender).build()
                style.addMessage(Notification.MessagingStyle.Message(text, time, person))
            }
            builder.setStyle(style)
        } else {
            @Suppress("DEPRECATION")
            val style = Notification.MessagingStyle("You")
            if (isGroup) style.conversationTitle = title
            style.setGroupConversation(isGroup)
            for ((time, text, sender) in messageInputs) {
                @Suppress("DEPRECATION")
                style.addMessage(text, time, sender)
            }
            builder.setStyle(style)
        }

        val notification = builder.build()
        val id = intent.getIntExtra("id", 100)
        manager.notify(tag, id, notification)
    }
}
