package app.noticesync.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PersonalNoticeEntity::class,
        ReminderSettingsEntity::class,
        ReminderScheduleEntity::class,
        NotificationInboxEntryEntity::class,
        WhatsAppSettingsEntity::class,
        WhatsAppChatEntity::class,
        WhatsAppSeenMessageEntity::class,
        ProfileContextEntity::class,
        GroupInboxStateEntity::class,
        PushEventStateEntity::class,
    ],
    version = 12,
    exportSchema = false,
)
abstract class NoticeSyncDatabase : RoomDatabase() {

    abstract fun personalNoticeDao(): PersonalNoticeDao
    abstract fun reminderDao(): ReminderDao
    abstract fun whatsAppDao(): WhatsAppDao
    abstract fun groupInboxDao(): GroupInboxDao

    companion object {
        @Volatile
        private var instance: NoticeSyncDatabase? = null

        /** Adds the non-destructive originalText column (version 1 -> 2). */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE personal_notices ADD COLUMN originalText TEXT",
                )
            }
        }

        /** Adds reminder settings, schedules, and notification-inbox tables (version 2 -> 3). */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reminder_settings (
                        userId TEXT NOT NULL,
                        remindersEnabled INTEGER NOT NULL DEFAULT 1,
                        includeNeedsReview INTEGER NOT NULL DEFAULT 0,
                        offsetsJson TEXT NOT NULL DEFAULT '[]',
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY (userId)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_reminder_settings_userId ON reminder_settings(userId)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reminder_schedules (
                        id TEXT NOT NULL,
                        userId TEXT NOT NULL,
                        noticeId TEXT NOT NULL,
                        triggerAt INTEGER NOT NULL,
                        offsetMinutes INTEGER NOT NULL,
                        fired INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY (id)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_reminder_schedules_userId ON reminder_schedules(userId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_reminder_schedules_userId_noticeId ON reminder_schedules(userId, noticeId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_reminder_schedules_triggerAt ON reminder_schedules(triggerAt)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS notification_inbox (
                        id TEXT NOT NULL,
                        userId TEXT NOT NULL,
                        noticeId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        dueIso TEXT,
                        reminderAt INTEGER NOT NULL,
                        read INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY (id)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_notification_inbox_userId ON notification_inbox(userId)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_notification_inbox_userId_read ON notification_inbox(userId, read)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_notification_inbox_userId_createdAt ON notification_inbox(userId, createdAt)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_notification_inbox_noticeId ON notification_inbox(noticeId)",
                )
            }
        }

        /** Fixes index names created by the buggy v3 migration so they match Room's expected names. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS idx_reminder_settings_userId")
                db.execSQL("DROP INDEX IF EXISTS idx_reminder_schedules_userId")
                db.execSQL("DROP INDEX IF EXISTS idx_reminder_schedules_user_notice")
                db.execSQL("DROP INDEX IF EXISTS idx_reminder_schedules_triggerAt")
                db.execSQL("DROP INDEX IF EXISTS idx_notification_inbox_userId")
                db.execSQL("DROP INDEX IF EXISTS idx_notification_inbox_user_read")
                db.execSQL("DROP INDEX IF EXISTS idx_notification_inbox_user_created")
                db.execSQL("DROP INDEX IF EXISTS idx_notification_inbox_noticeId")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reminder_settings_userId ON reminder_settings(userId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reminder_schedules_userId ON reminder_schedules(userId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reminder_schedules_userId_noticeId ON reminder_schedules(userId, noticeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reminder_schedules_triggerAt ON reminder_schedules(triggerAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_inbox_userId ON notification_inbox(userId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_inbox_userId_read ON notification_inbox(userId, read)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notification_inbox_userId_createdAt ON notification_inbox(userId, createdAt)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_notification_inbox_noticeId ON notification_inbox(noticeId)")
            }
        }

        fun get(context: Context): NoticeSyncDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NoticeSyncDatabase::class.java,
                    "noticesync-inbox.db",
                )
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                        MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                        MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
                    )
                    .build().also { instance = it }
            }
        }
    }
}

/** Adds reviewDecision column (version 4 -> 5). */
private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE personal_notices ADD COLUMN reviewDecision TEXT NOT NULL DEFAULT 'NONE'",
        )
    }
}

/** Adds WhatsApp Auto-import metadata, dedup hashes, and local class-context cache (version 5 -> 6). */
private val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `whatsapp_settings` (
                `userId` TEXT NOT NULL,
                `autoImportEnabled` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `whatsapp_chats` (
                `userId` TEXT NOT NULL,
                `chatKey` TEXT NOT NULL,
                `stableId` TEXT,
                `label` TEXT NOT NULL,
                `chatType` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                `firstDetectedAt` INTEGER NOT NULL,
                `lastSeenAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`, `chatKey`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_whatsapp_chats_userId` ON `whatsapp_chats` (`userId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_whatsapp_chats_userId_enabled` ON `whatsapp_chats` (`userId`, `enabled`)",
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `whatsapp_seen_messages` (
                `userId` TEXT NOT NULL,
                `messageKey` TEXT NOT NULL,
                `seenAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`, `messageKey`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_whatsapp_seen_messages_userId` ON `whatsapp_seen_messages` (`userId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_whatsapp_seen_messages_seenAt` ON `whatsapp_seen_messages` (`seenAt`)",
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `profile_context` (
                `userId` TEXT NOT NULL,
                `courseBranch` TEXT NOT NULL,
                `batchYear` INTEGER NOT NULL,
                `section` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`)
            )
            """.trimIndent(),
        )
    }
}

// Require explicit consent to the background disclosure after upgrading.
// Keep saved notices and individual chat choices intact.
private val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE whatsapp_settings SET autoImportEnabled = 0")
    }
}

// Pause WhatsApp Auto-sync permanently and add idempotent group-inbox sync
// tracking. Previously imported notices and all other local data are preserved.
// Adds stable push-event dedupe tracking. Existing notices and sync state are
// preserved; Firebase itself remains optional until configured.
private val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `push_event_state` (
                `userId` TEXT NOT NULL,
                `eventId` TEXT NOT NULL,
                `type` TEXT NOT NULL,
                `groupId` TEXT,
                `noticeId` TEXT,
                `receivedAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`, `eventId`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_push_event_state_userId` ON `push_event_state` (`userId`)",
        )
    }
}

/**
 * Adds import review notes to personal notices and typed profile group fields
 * to the local profile-context cache (version 9 -> 10). Additive and
 * backward-compatible: existing notices and profiles are preserved.
 */
private val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `personal_notices` ADD COLUMN `reviewFlags` TEXT NOT NULL DEFAULT ''",
        )
        db.execSQL(
            "ALTER TABLE `profile_context` ADD COLUMN `groupType` TEXT NOT NULL DEFAULT 'NONE'",
        )
        db.execSQL(
            "ALTER TABLE `profile_context` ADD COLUMN `groupValue` TEXT",
        )
    }
}

/**
 * Adds admin-set reminder offsets to local notices and allows one inbox entry
 * per notice trigger time (while preserving the separate immediate new-notice
 * entry). Additive and backward compatible: existing notices keep an empty
 * admin reminder list and existing inbox entries migrate as the `new` entry.
 */
private val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `personal_notices` ADD COLUMN `adminReminderOffsets` TEXT NOT NULL DEFAULT ''",
        )
        db.execSQL(
            "ALTER TABLE `notification_inbox` ADD COLUMN `triggerKey` TEXT NOT NULL DEFAULT 'new'",
        )
        db.execSQL("DROP INDEX IF EXISTS `index_notification_inbox_noticeId`")
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_notification_inbox_userId_noticeId_triggerKey` " +
                "ON `notification_inbox` (`userId`, `noticeId`, `triggerKey`)",
        )
    }
}

/**
 * Scopes personal notices and reminder schedules per account by moving their
 * primary keys from global `id` to `(userId, id)` (version 11 -> 12).
 *
 * Shared server group-notice ids and per-notice schedule ids can otherwise
 * collide across accounts and overwrite each other via REPLACE upserts.
 * Existing rows are copied unchanged.
 */
private val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `personal_notices_new` (
                `id` TEXT NOT NULL,
                `userId` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `body` TEXT NOT NULL,
                `originalText` TEXT,
                `intendedAudience` TEXT NOT NULL,
                `deadlineIso` TEXT,
                `relevance` TEXT NOT NULL,
                `reviewDecision` TEXT NOT NULL DEFAULT 'NONE',
                `source` TEXT NOT NULL,
                `sourceName` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `reviewFlags` TEXT NOT NULL DEFAULT '',
                `adminReminderOffsets` TEXT NOT NULL DEFAULT '',
                PRIMARY KEY(`userId`, `id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO `personal_notices_new` (
                `id`, `userId`, `title`, `body`, `originalText`, `intendedAudience`,
                `deadlineIso`, `relevance`, `reviewDecision`, `source`, `sourceName`,
                `createdAt`, `updatedAt`, `reviewFlags`, `adminReminderOffsets`
            )
            SELECT
                `id`, `userId`, `title`, `body`, `originalText`, `intendedAudience`,
                `deadlineIso`, `relevance`, `reviewDecision`, `source`, `sourceName`,
                `createdAt`, `updatedAt`, `reviewFlags`, `adminReminderOffsets`
            FROM `personal_notices`
            """.trimIndent(),
        )
        db.execSQL("DROP TABLE `personal_notices`")
        db.execSQL("ALTER TABLE `personal_notices_new` RENAME TO `personal_notices`")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_personal_notices_userId` " +
                "ON `personal_notices` (`userId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_personal_notices_userId_updatedAt` " +
                "ON `personal_notices` (`userId`, `updatedAt`)",
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `reminder_schedules_new` (
                `id` TEXT NOT NULL,
                `userId` TEXT NOT NULL,
                `noticeId` TEXT NOT NULL,
                `triggerAt` INTEGER NOT NULL,
                `offsetMinutes` INTEGER NOT NULL,
                `fired` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`userId`, `id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO `reminder_schedules_new` (
                `id`, `userId`, `noticeId`, `triggerAt`, `offsetMinutes`, `fired`
            )
            SELECT
                `id`, `userId`, `noticeId`, `triggerAt`, `offsetMinutes`, `fired`
            FROM `reminder_schedules`
            """.trimIndent(),
        )
        db.execSQL("DROP TABLE `reminder_schedules`")
        db.execSQL("ALTER TABLE `reminder_schedules_new` RENAME TO `reminder_schedules`")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reminder_schedules_userId` " +
                "ON `reminder_schedules` (`userId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reminder_schedules_userId_noticeId` " +
                "ON `reminder_schedules` (`userId`, `noticeId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reminder_schedules_triggerAt` " +
                "ON `reminder_schedules` (`triggerAt`)",
        )
    }
}

private val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `group_inbox_state` (
                `userId` TEXT NOT NULL,
                `serverNoticeId` TEXT NOT NULL,
                `syncedAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`, `serverNoticeId`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_group_inbox_state_userId` ON `group_inbox_state` (`userId`)",
        )
        db.execSQL("UPDATE whatsapp_settings SET autoImportEnabled = 0")
        db.execSQL("UPDATE whatsapp_chats SET enabled = 0")
    }
}
