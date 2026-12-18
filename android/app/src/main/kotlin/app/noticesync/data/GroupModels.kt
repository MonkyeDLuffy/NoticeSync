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
)

data class GroupNoticeSendResult(
    val notice: ReceivedGroupNotice?,
    val recipientCount: Int,
    val idempotent: Boolean,
)

sealed class GroupsApiResult<out T> {
    data class Success<T>(val value: T) : GroupsApiResult<T>()
    data class Failure(val message: String) : GroupsApiResult<Nothing>()
}
