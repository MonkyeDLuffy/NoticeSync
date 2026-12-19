package app.noticesync.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local-only persistence for WhatsApp Auto-import. Every query is scoped by
 * the signed-in user id. No message bodies are persisted for detected chats.
 */
class WhatsAppRepository(private val dao: WhatsAppDao) {

    suspend fun getSettings(userId: String): WhatsAppSettings =
        WhatsAppSettings(
            userId = userId,
            autoImportEnabled = dao.getSettings(userId)?.autoImportEnabled ?: false,
        )

    fun observeSettings(userId: String): Flow<WhatsAppSettings> =
        dao.observeSettings(userId).map { entity ->
            WhatsAppSettings(
                userId = userId,
                autoImportEnabled = entity?.autoImportEnabled ?: false,
            )
        }

    suspend fun setAutoImportEnabled(userId: String, enabled: Boolean) {
        dao.upsertSettings(
            WhatsAppSettingsEntity(
                userId = userId,
                autoImportEnabled = enabled,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun isAutoImportEnabled(userId: String): Boolean =
        dao.isAutoImportEnabled(userId) ?: false

    fun observeChats(userId: String): Flow<List<WhatsAppChat>> =
        dao.observeChats(userId).map { entities -> toModels(entities) }

    suspend fun getChats(userId: String): List<WhatsAppChat> =
        toModels(dao.getChats(userId))

    suspend fun getChat(userId: String, chatKey: String): WhatsAppChat? {
        val entities = dao.getChats(userId)
        val ambiguous = ambiguousKeys(entities)
        return entities.firstOrNull { it.chatKey == chatKey }?.toModel(chatKey in ambiguous)
    }

    /**
     * Records a detected chat. New chats always start disabled (OFF) and keep
     * their existing enabled choice on later notifications.
     */
    suspend fun recordDetectedChat(
        userId: String,
        chatKey: String,
        stableId: String?,
        label: String,
        type: WhatsAppChatType,
        now: Long,
    ): WhatsAppChat {
        val cleanLabel = label.trim().replace(Regex("""\s+"""), " ").take(120)
        val existing = dao.getChat(userId, chatKey)
        val entity = WhatsAppChatEntity(
            userId = userId,
            chatKey = chatKey,
            stableId = stableId ?: existing?.stableId,
            label = cleanLabel.ifBlank { existing?.label ?: "WhatsApp chat" },
            chatType = type.name,
            enabled = existing?.enabled ?: false,
            firstDetectedAt = existing?.firstDetectedAt ?: now,
            lastSeenAt = now,
        )
        dao.upsertChat(entity)
        return getChat(userId, chatKey) ?: entity.toModel(ambiguous = false)
    }

    suspend fun setChatEnabled(userId: String, chatKey: String, enabled: Boolean) {
        if (enabled) {
            // Refuse to enable an ambiguous chat (same name as another chat).
            val chat = getChat(userId, chatKey)
            if (chat == null || chat.ambiguous) return
        }
        dao.setChatEnabled(userId, chatKey, enabled)
    }

    suspend fun isChatEnabled(userId: String, chatKey: String): Boolean =
        dao.isChatEnabled(userId, chatKey) == true

    /** Returns true only the first time this message key is seen for the account. */
    suspend fun markMessageSeenIfNew(userId: String, messageKey: String, now: Long): Boolean {
        val rowId = dao.insertSeen(
            WhatsAppSeenMessageEntity(userId = userId, messageKey = messageKey, seenAt = now),
        )
        return rowId != -1L
    }

    suspend fun saveProfileContext(userId: String, profile: AudienceProfile) {
        dao.upsertProfileContext(profile.toContextEntity(userId, System.currentTimeMillis()))
    }

    suspend fun getProfileContext(userId: String): AudienceProfile? {
        val entity = dao.getProfileContext(userId) ?: return null
        return entity.toAudienceProfile()
    }

    private fun ambiguousKeys(entities: List<WhatsAppChatEntity>): Set<String> =
        WhatsAppRules.findAmbiguousChatKeys(
            entities.map {
                WhatsAppChatIdentity(
                    chatKey = it.chatKey,
                    label = it.label,
                    type = WhatsAppChatType.fromStorage(it.chatType),
                )
            },
        )

    private fun toModels(entities: List<WhatsAppChatEntity>): List<WhatsAppChat> {
        val ambiguous = ambiguousKeys(entities)
        return entities.map { it.toModel(it.chatKey in ambiguous) }
    }
}

/** Pure mapping helpers so profile group fields round-trip through Room. */
fun AudienceProfile.toContextEntity(userId: String, updatedAt: Long): ProfileContextEntity {
    val normalized = AcademicGroup.normalizeValue(groupType, groupValue)
    return ProfileContextEntity(
        userId = userId,
        courseBranch = courseBranch,
        batchYear = batchYear,
        section = section,
        updatedAt = updatedAt,
        groupType = if (normalized == null) GroupType.NONE.name else groupType.name,
        groupValue = normalized,
    )
}

fun ProfileContextEntity.toAudienceProfile(): AudienceProfile? {
    if (courseBranch.isBlank() || batchYear <= 0 || section.isBlank()) return null
    val type = GroupType.fromStorage(groupType)
    return AudienceProfile(
        courseBranch = courseBranch,
        batchYear = batchYear,
        section = section,
        groupType = type,
        groupValue = AcademicGroup.normalizeValue(type, groupValue),
    )
}

private fun WhatsAppChatEntity.toModel(ambiguous: Boolean): WhatsAppChat = WhatsAppChat(
    userId = userId,
    chatKey = chatKey,
    stableId = stableId,
    label = label,
    type = WhatsAppChatType.fromStorage(chatType),
    enabled = enabled,
    ambiguous = ambiguous,
    firstDetectedAt = firstDetectedAt,
    lastSeenAt = lastSeenAt,
)
