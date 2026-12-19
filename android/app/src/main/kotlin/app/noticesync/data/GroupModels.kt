package app.noticesync.data

/** A configured audience label in a group, with optional matching aliases. */
data class GroupLabel(
    val label: String,
    val aliases: List<String> = emptyList(),
)

data class GroupMember(
    val userId: String,
    val fullName: String?,
    val username: String?,
    val nid: String?,
    val role: String,
    val audienceLabel: String?,
)

data class GroupSummary(
    val id: String,
    val name: String,
    val role: String,
    val audienceLabel: String?,
    val memberCount: Int,
    val labels: List<GroupLabel>,
)

data class GroupDetail(
    val id: String,
    val name: String,
    val role: String,
    val audienceLabel: String?,
    val labels: List<GroupLabel>,
    val members: List<GroupMember>,
) {
    val isAdmin: Boolean get() = role.equals("admin", ignoreCase = true)
}

data class ReceivedGroupNotice(
    val id: String,
    val groupId: String,
    val groupName: String,
    val senderId: String,
    val senderUsername: String?,
    val title: String,
    val body: String,
    val originalText: String?,
    val intendedAudience: String,
    val audienceLabel: String?,
    val deadline: String?,
    val sendToAll: Boolean,
    val createdAt: String,
    val deliveredAt: String?,
    /** Admin-set reminder offsets in minutes before the deadline. */
    val reminderOffsets: List<Long> = emptyList(),
)

data class GroupNoticeRequest(
    val clientKey: String,
    val title: String,
    val body: String,
    val originalText: String?,
    val intendedAudience: String,
    val audienceLabel: String?,
    val deadline: String?,
    val sendToAll: Boolean,
    /** Admin-set reminder offsets in minutes before the deadline. */
    val reminderOffsets: List<Long> = emptyList(),
)

data class GroupNoticeSendResult(
    val notice: ReceivedGroupNotice?,
    val recipientCount: Int,
    val idempotent: Boolean,
)

/**
 * One notice sent by the current admin in one group. [recipientCount] is the
 * count recorded by the Worker at send time (not a delivery/read metric).
 */
data class GroupHistoryEntry(
    val id: String,
    val groupId: String,
    val groupName: String,
    val title: String,
    val intendedAudience: String,
    val audienceLabel: String?,
    val deadline: String?,
    val sendToAll: Boolean,
    val createdAt: String,
    val recipientCount: Int,
    /** Admin-set reminder offsets in minutes before the deadline. */
    val reminderOffsets: List<Long> = emptyList(),
) {
    val audienceDisplay: String
        get() = when {
            sendToAll -> "Send to all"
            !audienceLabel.isNullOrBlank() -> audienceLabel
            intendedAudience.isNotBlank() -> intendedAudience
            else -> "Targeted"
        }
}

data class GroupHistoryDetail(
    val notice: ReceivedGroupNotice,
    val recipientCount: Int,
)

/** Group info resolved from an active invite before explicit Join. */
data class GroupInvitePreview(
    val id: String,
    val name: String,
    val member: Boolean,
    val alreadyMember: Boolean,
)

/** Result of joining through an active invite (regular member only). */
data class GroupJoinResult(
    val id: String,
    val name: String,
    val member: Boolean,
    val alreadyMember: Boolean,
)

sealed class GroupsApiResult<out T> {
    data class Success<T>(val value: T) : GroupsApiResult<T>()
    data class Failure(
        val message: String,
        val statusCode: Int? = null,
    ) : GroupsApiResult<Nothing>()
}
