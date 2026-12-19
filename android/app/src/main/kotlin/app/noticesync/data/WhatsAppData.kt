package app.noticesync.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Per-account master switch for WhatsApp Auto-import. Default off. */
@Entity(tableName = "whatsapp_settings")
data class WhatsAppSettingsEntity(
    @PrimaryKey val userId: String,
    val autoImportEnabled: Boolean,
    val updatedAt: Long,
)

/** Minimal metadata needed to list a detected chat. Never stores message bodies. */
@Entity(
    tableName = "whatsapp_chats",
    primaryKeys = ["userId", "chatKey"],
    indices = [
        Index(value = ["userId"]),
        Index(value = ["userId", "enabled"]),
    ],
)
data class WhatsAppChatEntity(
    val userId: String,
    val chatKey: String,
    /** Stable conversation identifier (e.g. WhatsApp JID or shortcut id), if available. */
    val stableId: String?,
    /** Display label (group name or contact name). */
    val label: String,
    /** GROUP / DIRECT / UNKNOWN. */
    val chatType: String,
    /** Individual chat opt-in. Always starts false. */
    val enabled: Boolean,
    val firstDetectedAt: Long,
    val lastSeenAt: Long,
)

/** Persistent dedup keys (hashes only, no message bodies) for accepted messages. */
@Entity(
    tableName = "whatsapp_seen_messages",
    primaryKeys = ["userId", "messageKey"],
    indices = [
        Index(value = ["userId"]),
        Index(value = ["seenAt"]),
    ],
)
data class WhatsAppSeenMessageEntity(
    val userId: String,
    val messageKey: String,
    val seenAt: Long,
)

/** Locally cached class context used for on-device audience badges during auto-import. */
@Entity(tableName = "profile_context")
data class ProfileContextEntity(
    @PrimaryKey val userId: String,
    val courseBranch: String,
    val batchYear: Int,
    val section: String,
    val updatedAt: Long,
    /** NONE / ALPHABET / NUMBER; separate from section. */
    val groupType: String = "NONE",
    val groupValue: String? = null,
)

data class WhatsAppSettings(
    val userId: String,
    val autoImportEnabled: Boolean,
)

data class WhatsAppChat(
    val userId: String,
    val chatKey: String,
    val stableId: String?,
    val label: String,
    val type: WhatsAppChatType,
    val enabled: Boolean,
    val ambiguous: Boolean,
    val firstDetectedAt: Long,
    val lastSeenAt: Long,
) {
    /** Clear group/DM label for the settings list. */
    val displayLabel: String get() = "${type.label} · $label"
}

@Dao
interface WhatsAppDao {

    @Query("SELECT * FROM whatsapp_settings WHERE userId = :userId LIMIT 1")
    suspend fun getSettings(userId: String): WhatsAppSettingsEntity?

    @Query("SELECT * FROM whatsapp_settings WHERE userId = :userId LIMIT 1")
    fun observeSettings(userId: String): Flow<WhatsAppSettingsEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: WhatsAppSettingsEntity)

    @Query(
        "SELECT * FROM whatsapp_chats WHERE userId = :userId " +
            "ORDER BY label COLLATE NOCASE ASC, chatKey ASC",
    )
    suspend fun getChats(userId: String): List<WhatsAppChatEntity>

    @Query(
        "SELECT * FROM whatsapp_chats WHERE userId = :userId " +
            "ORDER BY label COLLATE NOCASE ASC, chatKey ASC",
    )
    fun observeChats(userId: String): Flow<List<WhatsAppChatEntity>>

    @Query("SELECT * FROM whatsapp_chats WHERE userId = :userId AND chatKey = :chatKey LIMIT 1")
    suspend fun getChat(userId: String, chatKey: String): WhatsAppChatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChat(chat: WhatsAppChatEntity)

    @Query(
        "UPDATE whatsapp_chats SET enabled = :enabled " +
            "WHERE userId = :userId AND chatKey = :chatKey",
    )
    suspend fun setChatEnabled(userId: String, chatKey: String, enabled: Boolean)

    @Query(
        "SELECT enabled FROM whatsapp_chats WHERE userId = :userId AND chatKey = :chatKey LIMIT 1",
    )
    suspend fun isChatEnabled(userId: String, chatKey: String): Boolean?

    @Query("SELECT autoImportEnabled FROM whatsapp_settings WHERE userId = :userId LIMIT 1")
    suspend fun isAutoImportEnabled(userId: String): Boolean?

    /**
     * Inserts a dedup key only if it has not been seen. Returns the row id, or
     * -1 when the message was already seen.
     */
    @Query("SELECT EXISTS(SELECT 1 FROM whatsapp_seen_messages WHERE userId = :userId AND messageKey = :key)")
    suspend fun hasSeen(userId: String, key: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSeen(entity: WhatsAppSeenMessageEntity): Long

    @Query("SELECT * FROM profile_context WHERE userId = :userId LIMIT 1")
    suspend fun getProfileContext(userId: String): ProfileContextEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfileContext(entity: ProfileContextEntity)
}
