package app.noticesync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.noticesync.data.AudienceProfile
import app.noticesync.data.GroupInboxStateEntity
import app.noticesync.data.GroupsRepository
import app.noticesync.data.NoticeRelevance
import app.noticesync.data.NoticeSyncDatabase
import app.noticesync.data.PersonalNotice
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.PersonalNoticeSource
import app.noticesync.data.ReceivedGroupNotice
import app.noticesync.data.ReminderRepository
import app.noticesync.data.ReviewDecision
import app.noticesync.data.SessionStore
import app.noticesync.data.normalizeReminderOffsetMinutes
import app.noticesync.data.scopedNotificationId
import app.noticesync.data.scopedRequestCode
import app.noticesync.data.sessionMatches
import app.noticesync.data.toModel
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Maps a server-delivered group notice into the local personal-inbox model. */
object GroupNoticeMapper {

    fun toPersonalNotice(
        notice: ReceivedGroupNotice,
        userId: String,
        now: Long = System.currentTimeMillis(),
    ): PersonalNotice {
        val groupName = notice.groupName.trim().ifBlank { "Group" }
        val fallbackAudience = if (notice.sendToAll) {
            "All group members"
        } else {
            notice.audienceLabel.orEmpty()
        }
        val createdMillis = NoticeDateHelper.parseIsoUtc(notice.createdAt)?.time ?: now
        return PersonalNotice(
            id = notice.id,
            userId = userId,
            title = notice.title.trim().ifBlank { "Group notice" },
            body = notice.body.trim().ifBlank { notice.title.trim() },
            originalText = notice.originalText?.trim()?.takeIf { it.isNotBlank() },
            intendedAudience = notice.intendedAudience.trim().ifBlank { fallbackAudience },
            deadlineIso = notice.deadline?.let { NoticeDateHelper.normalizeToIsoUtc(it) },
            // Delivered notices are already resolved by the Worker from trusted
            // group membership; they always land as "For you" and stay that way
            // across later class-profile edits.
            relevance = NoticeRelevance.FOR_YOU,
            reviewDecision = ReviewDecision.FOR_ME,
            source = PersonalNoticeSource.GROUP,
            sourceName = groupName,
            createdAt = createdMillis,
            updatedAt = now,
            adminReminderOffsets = normalizeReminderOffsetMinutes(notice.reminderOffsets),
        )
    }
}

/** Notification channel for newly received group notices. */
object GroupNoticeChannel {
    const val CHANNEL_ID = "app.noticesync.group_notices"
    const val CHANNEL_NAME = "Group notices"

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "New notices sent by admins of your groups"
            enableLights(true)
            enableVibration(true)
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }
}

/** Posts a phone alert for one newly delivered group notice. */
object GroupNoticeNotifier {
    const val NOTIFICATION_ID_BASE = 20000

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun notify(context: Context, notice: PersonalNotice) {
        val appContext = context.applicationContext
        if (!canPostNotifications(appContext)) return
        GroupNoticeChannel.ensure(appContext)
        val manager = NotificationManagerCompat.from(appContext)

        val contentIntent = PendingIntent.getActivity(
            appContext,
            scopedRequestCode(notice.userId, "open-notice:${notice.id}"),
            Intent(appContext, MainActivity::class.java).apply {
                action = "app.noticesync.action.OPEN_NOTICE"
                putExtra("noticeId", notice.id)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val groupName = notice.sourceName?.takeIf { it.isNotBlank() } ?: "Group"
        val notification = NotificationCompat.Builder(appContext, GroupNoticeChannel.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(notice.title)
            .setContentText(notice.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.body))
            .setSubText("New notice · $groupName")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .build()

        val notificationId = scopedNotificationId(
            NOTIFICATION_ID_BASE,
            notice.userId,
            "group-notice:${notice.id}",
        )
        manager.notify(notificationId, notification)
    }
}

/** Result of one recipient-only inbox sync. */
data class GroupNoticeSyncOutcome(
    val newCount: Int = 0,
    val totalReceived: Int = 0,
    val error: String? = null,
    val skipped: Boolean = false,
)

/**
 * Pulls notices delivered to the signed-in account and saves each one into
 * Room exactly once. The group_inbox_state insert and the notice row are
 * committed in one Room transaction, so concurrent syncs / replays cannot
 * duplicate notices or alerts. Received notices are also scheduled for
 * deadline reminders using the existing reminder rules.
 */
class GroupNoticeSyncer(
    context: Context,
    private val database: NoticeSyncDatabase,
    private val groupsRepository: GroupsRepository,
    private val personalNoticeRepository: PersonalNoticeRepository,
    private val reminderRepository: ReminderRepository,
    private val sessionStore: SessionStore,
) {
    private val appContext = context.applicationContext

    suspend fun sync(): GroupNoticeSyncOutcome = syncMutex.withLock {
        val userId = sessionStore.userId?.takeIf { it.isNotBlank() }
        val token = sessionStore.accessToken?.takeIf { it.isNotBlank() }
        if (userId == null || token == null) {
            return@withLock GroupNoticeSyncOutcome(skipped = true, error = "Sign in to sync notices.")
        }
        val fetched = groupsRepository.fetchInbox(token)
        val notices = when (fetched) {
            is app.noticesync.data.GroupsApiResult.Failure -> {
                return@withLock GroupNoticeSyncOutcome(error = fetched.message)
            }
            is app.noticesync.data.GroupsApiResult.Success -> fetched.value
        }
        // Drop the response if the signed-in account changed while fetching.
        if (!sessionMatches(userId, token, sessionStore.userId, sessionStore.accessToken)) {
            return@withLock GroupNoticeSyncOutcome(skipped = true)
        }

        var newCount = 0
        var sessionChanged = false
        // Process oldest first so the newest notification is posted last.
        for (serverNotice in notices.asReversed()) {
            if (!sessionMatches(userId, token, sessionStore.userId, sessionStore.accessToken)) {
                sessionChanged = true
                break
            }
            if (serverNotice.id.isBlank()) continue
            val now = System.currentTimeMillis()
            val local = GroupNoticeMapper.toPersonalNotice(serverNotice, userId, now)
            var inserted = false
            database.withTransaction {
                val rowId = database.groupInboxDao().insertIfNew(
                    GroupInboxStateEntity(
                        userId = userId,
                        serverNoticeId = serverNotice.id,
                        syncedAt = now,
                    ),
                )
                if (rowId != -1L) {
                    personalNoticeRepository.save(local)
                    inserted = true
                } else {
                    // Refresh admin reminder offsets on an already-synced notice
                    // without duplicating the notice, immediate alert, or inbox entry.
                    val existing = database.personalNoticeDao().getById(serverNotice.id, userId)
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
            // Never post alerts or schedule reminders for a stale account.
            if (!sessionMatches(userId, token, sessionStore.userId, sessionStore.accessToken)) {
                sessionChanged = true
                break
            }
            if (inserted) {
                newCount += 1
                try {
                    reminderRepository.addInboxEntry(local, now)
                } catch (e: Exception) {
                    // The notice itself is saved; an inbox-entry failure must not duplicate it.
                    Log.w(TAG, "Could not add inbox entry for ${local.id}", e)
                }
                try {
                    GroupNoticeNotifier.notify(appContext, local)
                } catch (_: Exception) {
                    // Notification permission/channel issue must not break inbox sync.
                }
            }
        }
        if (sessionChanged) {
            return@withLock GroupNoticeSyncOutcome(newCount = newCount, skipped = true)
        }
        // Reconcile after every successful sync (including replays) so merged
        // personal + admin offsets stay deduplicated and match current settings.
        if (notices.isNotEmpty()) {
            try {
                reminderRepository.reconcile(userId)
            } catch (e: Exception) {
                Log.w(TAG, "Could not reconcile reminders after sync", e)
            }
        }
        GroupNoticeSyncOutcome(newCount = newCount, totalReceived = notices.size)
    }

    fun statusMessage(outcome: GroupNoticeSyncOutcome): String = when {
        outcome.skipped -> "Sign in to sync notices."
        outcome.error != null -> "Could not sync group notices: ${outcome.error}"
        outcome.newCount > 0 -> "Synced ${outcome.newCount} new group notice" +
            (if (outcome.newCount == 1) "" else "s")
        else -> "No new group notices"
    }

    companion object {
        private const val TAG = "GroupNoticeSync"

        /** Serializes foreground + background syncs across process-local instances. */
        private val syncMutex = Mutex()

        fun create(context: Context): GroupNoticeSyncer {
            val appContext = context.applicationContext
            val database = NoticeSyncDatabase.get(appContext)
            return GroupNoticeSyncer(
                context = appContext,
                database = database,
                groupsRepository = GroupsRepository(appContext),
                personalNoticeRepository = PersonalNoticeRepository(database.personalNoticeDao()),
                reminderRepository = ReminderRepository(
                    appContext,
                    database.reminderDao(),
                    PersonalNoticeRepository(database.personalNoticeDao()),
                ),
                sessionStore = SessionStore(appContext),
            )
        }
    }
}

/**
 * Background inbox sync (WorkManager periodic, minimum 15 minutes). This is a
 * pull fallback; instant push while the app is force-stopped/not running
 * requires an FCM provider configured for the app and Worker.
 */
class GroupNoticeSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val sessionStore = SessionStore(context)
        if (sessionStore.userId.isNullOrBlank() || sessionStore.accessToken.isNullOrBlank()) {
            return Result.success()
        }
        val outcome = GroupNoticeSyncer.create(context).sync()
        return if (outcome.error != null && !outcome.skipped) Result.retry() else Result.success()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "noticesync-group-notice-periodic"
        const val ONE_TIME_WORK_NAME = "noticesync-group-notice-now"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<GroupNoticeSyncWorker>(
                15,
                TimeUnit.MINUTES,
            )
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun enqueueOneTime(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<GroupNoticeSyncWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context) {
            val manager = WorkManager.getInstance(context.applicationContext)
            manager.cancelUniqueWork(PERIODIC_WORK_NAME)
            manager.cancelUniqueWork(ONE_TIME_WORK_NAME)
        }
    }
}
