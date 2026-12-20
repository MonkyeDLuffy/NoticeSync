package app.noticesync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.noticesync.data.GroupInboxStateEntity
import app.noticesync.data.GroupsApiResult
import app.noticesync.data.GroupsRepository
import app.noticesync.data.NoticeSyncDatabase
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.PushEventStateEntity
import app.noticesync.data.ReminderRepository
import app.noticesync.data.SessionStore
import app.noticesync.data.scopedNotificationId
import app.noticesync.data.scopedRequestCode
import app.noticesync.data.sessionMatches
import app.noticesync.data.toModel
import java.util.concurrent.TimeUnit

/**
 * Processes one FCM data event in the background.
 *
 * - Stable event ids are persisted in Room before any alert is posted.
 * - Group notices are fetched through the authenticated API, saved with the
 *   same group_inbox_state idempotency as WorkManager sync, then scheduled for
 *   local reminders and posted once as a phone alert.
 * - In-app inbox entries are recorded even when notification permission is
 *   denied because [GroupNoticeNotifier] only gates the phone alert itself.
 */
class PushEventWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val eventId = inputData.getString("event_id")?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        val type = inputData.getString("type")?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        val groupId = inputData.getString("group_id").orEmpty()
        val noticeId = inputData.getString("notice_id").orEmpty()

        val appContext = applicationContext
        val sessionStore = SessionStore(appContext)
        val userId = sessionStore.userId?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        val accessToken = sessionStore.accessToken?.takeIf { it.isNotBlank() }
            ?: return Result.success()

        val database = NoticeSyncDatabase.get(appContext)
        val groupsRepository = GroupsRepository(appContext)
        val personalNoticeRepository = PersonalNoticeRepository(database.personalNoticeDao())
        val reminderRepository = ReminderRepository(
            appContext,
            database.reminderDao(),
            personalNoticeRepository,
        )
        val now = System.currentTimeMillis()
        fun sessionStillActive(): Boolean = sessionMatches(
            userId,
            accessToken,
            sessionStore.userId,
            sessionStore.accessToken,
        )

        when (type) {
            "group_added" -> {
                if (groupId.isBlank()) return Result.success()
                // Verify current membership and authoritative group name over
                // the authenticated API; never trust payload text or a stale
                // event after an account switch.
                val group = when (val fetched = groupsRepository.getGroup(accessToken, groupId)) {
                    is GroupsApiResult.Failure -> {
                        // Lost access, expired session, or deleted group: stay
                        // silent. Network/server errors retry.
                        return if (
                            fetched.statusCode == 401 ||
                            fetched.statusCode == 403 ||
                            fetched.statusCode == 404
                        ) {
                            Result.success()
                        } else {
                            Result.retry()
                        }
                    }
                    is GroupsApiResult.Success -> fetched.value
                }
                if (!sessionStillActive()) return Result.success()
                var inserted = false
                database.withTransaction {
                    inserted = database.groupInboxDao().insertPushEventIfNew(
                        PushEventStateEntity(
                            userId = userId,
                            eventId = eventId,
                            type = type,
                            groupId = groupId,
                            noticeId = null,
                            receivedAt = now,
                        ),
                    ) != -1L
                }
                if (inserted && sessionStillActive()) {
                    try {
                        GroupEventNotifier.notifyGroupAdded(
                            appContext,
                            userId,
                            groupId,
                            group.name,
                            eventId,
                        )
                    } catch (_: Exception) {
                        // Notification permission/channel issue must not fail work.
                    }
                }
                return Result.success()
            }

            "group_notice" -> {
                if (noticeId.isBlank()) return Result.success()
                val fetched = groupsRepository.fetchNotice(accessToken, noticeId)
                val serverNotice = when (fetched) {
                    is GroupsApiResult.Failure -> {
                        // Missing access, expired session, or deleted content:
                        // stay silent and stop. Network/server errors retry.
                        return if (
                            fetched.statusCode == 401 ||
                            fetched.statusCode == 403 ||
                            fetched.statusCode == 404
                        ) {
                            Result.success()
                        } else {
                            Result.retry()
                        }
                    }
                    is GroupsApiResult.Success -> fetched.value
                }
                if (!sessionStillActive()) return Result.success()
                val local = GroupNoticeMapper.toPersonalNotice(
                    notice = serverNotice,
                    userId = userId,
                    now = System.currentTimeMillis(),
                )
                var insertedNotice = false
                database.withTransaction {
                    val eventRow = database.groupInboxDao().insertPushEventIfNew(
                        PushEventStateEntity(
                            userId = userId,
                            eventId = eventId,
                            type = type,
                            groupId = groupId.ifBlank { serverNotice.groupId },
                            noticeId = noticeId,
                            receivedAt = now,
                        ),
                    )
                    if (eventRow == -1L) {
                        return@withTransaction
                    }
                    val inboxRow = database.groupInboxDao().insertIfNew(
                        GroupInboxStateEntity(
                            userId = userId,
                            serverNoticeId = serverNotice.id,
                            syncedAt = now,
                        ),
                    )
                    if (inboxRow != -1L) {
                        personalNoticeRepository.save(local)
                        insertedNotice = true
                    } else {
                        val existing = database.personalNoticeDao()
                            .getById(serverNotice.id, userId)
                        if (existing != null &&
                            existing.toModel().adminReminderOffsets != local.adminReminderOffsets
                        ) {
                            personalNoticeRepository.save(
                                existing.toModel().copy(
                                    adminReminderOffsets = local.adminReminderOffsets,
                                ),
                            )
                        }
                    }
                }
                // A sign-out/account switch during the fetch or transaction
                // must not post this account's notice or reminders.
                if (!sessionStillActive()) return Result.success()
                if (insertedNotice) {
                    try {
                        reminderRepository.addInboxEntry(local, now)
                    } catch (_: Exception) {
                        // Notice itself is saved; inbox entry failure must not duplicate it.
                    }
                    try {
                        GroupNoticeNotifier.notify(appContext, local)
                    } catch (_: Exception) {
                        // Notification permission/channel issue must not break inbox sync.
                    }
                }
                try {
                    // Reconcile merged personal + admin offsets without duplicating
                    // alarms or touching the immediate new-notice alert.
                    reminderRepository.reconcile(userId)
                } catch (_: Exception) {
                    // Reminder scheduling is best-effort after durable inbox save.
                }
                return Result.success()
            }

            else -> return Result.success()
        }
    }

    companion object {
        const val UNIQUE_PREFIX = "noticesync-push-"

        fun enqueue(context: Context, data: Map<String, String>) {
            val eventId = data["event_id"]?.takeIf { it.isNotBlank() } ?: return
            val builder = Data.Builder()
            data.forEach { (key, value) -> builder.putString(key, value) }
            val request = OneTimeWorkRequestBuilder<PushEventWorker>()
                .setInputData(builder.build())
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_PREFIX + eventId,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}

/** Registers a rotated FCM token in the background. */
class PushTokenRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val token = inputData.getString("token")?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        PushTokenManager(applicationContext).onNewToken(token)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "noticesync-push-token-refresh"

        fun enqueue(context: Context, token: String) {
            val data = Data.Builder().putString("token", token).build()
            val request = OneTimeWorkRequestBuilder<PushTokenRefreshWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}

/** Local phone alert for "Added to a group"; tapping opens that group. */
object GroupEventNotifier {
    const val GROUP_NOTIFICATION_ID_BASE = 21000

    fun notifyGroupAdded(
        context: Context,
        userId: String,
        groupId: String,
        groupName: String,
        eventId: String,
    ) {
        val appContext = context.applicationContext
        if (!GroupNoticeNotifier.canPostNotifications(appContext)) return
        GroupNoticeChannel.ensure(appContext)
        val title = "Added to a group"
        val body = if (groupName.isNotBlank()) {
            "You were added to $groupName."
        } else {
            "Open NoticeSync to view your groups."
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            scopedRequestCode(userId, "open-group:$groupId"),
            Intent(appContext, MainActivity::class.java).apply {
                action = "app.noticesync.action.OPEN_GROUP"
                putExtra("groupId", groupId)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, GroupNoticeChannel.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .build()
        val notificationId = scopedNotificationId(
            GROUP_NOTIFICATION_ID_BASE,
            userId,
            "group-added:$eventId",
        )
        NotificationManagerCompat.from(appContext).notify(notificationId, notification)
    }
}
