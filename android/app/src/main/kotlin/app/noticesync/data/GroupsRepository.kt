package app.noticesync.data

import android.content.Context
import app.noticesync.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Authenticated calls to the Worker's groups + group-notice delivery routes.
 * All permissions and recipient resolution are enforced on the Worker; this
 * client only sends the admin's intent (including an explicit send_to_all).
 */
class GroupsRepository(
    private val context: Context,
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
) {
    private fun enc(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private suspend fun call(
        method: String,
        path: String,
        token: String,
        body: JSONObject? = null,
    ): GroupsApiResult<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val connection = URL("$apiBaseUrl$path").openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 25_000
            connection.addRequestProperty("Authorization", "Bearer $token")
            connection.addRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.addRequestProperty("Content-Type", "application/json")
                connection.outputStream.use {
                    it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use {
                it.readBytes().toString(StandardCharsets.UTF_8)
            } ?: ""
            connection.disconnect()

            if (code in 200..299) {
                val json = if (text.isBlank()) JSONObject() else JSONObject(text)
                GroupsApiResult.Success(json)
            } else {
                val message = try {
                    JSONObject(text).optString("error", "").takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                }
                GroupsApiResult.Failure(
                    message = when {
                        message != null -> message
                        code == 401 -> "Session expired. Sign in again."
                        else -> "Request failed ($code)"
                    },
                    statusCode = code,
                )
            }
        } catch (e: Exception) {
            GroupsApiResult.Failure(e.message ?: "Network error")
        }
    }

    fun tokenOrNull(sessionStore: SessionStore): String? =
        sessionStore.accessToken?.takeIf { it.isNotBlank() }

    suspend fun getGroups(token: String): GroupsApiResult<List<GroupSummary>> {
        return when (val r = call("GET", "/groups", token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val arr = r.value.optJSONArray("groups") ?: JSONArray()
                val out = mutableListOf<GroupSummary>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { out += parseGroupSummary(it) }
                }
                GroupsApiResult.Success(out)
            }
        }
    }

    suspend fun createGroup(token: String, name: String): GroupsApiResult<GroupDetail> {
        val body = JSONObject().put("name", name)
        return when (val r = call("POST", "/groups", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> parseGroupDetailResponse(r.value)
        }
    }

    suspend fun getGroup(token: String, groupId: String): GroupsApiResult<GroupDetail> {
        return when (val r = call("GET", "/groups/${enc(groupId)}", token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> parseGroupDetailResponse(r.value)
        }
    }

    suspend fun addMember(
        token: String,
        groupId: String,
        identifier: String,
    ): GroupsApiResult<GroupDetail> {
        val body = JSONObject().put("identifier", identifier)
        return when (val r = call("POST", "/groups/${enc(groupId)}/members", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> parseGroupDetailResponse(r.value)
        }
    }

    suspend fun updateMember(
        token: String,
        groupId: String,
        userId: String,
        role: String? = null,
        setAudienceLabel: Boolean = false,
        audienceLabel: String? = null,
    ): GroupsApiResult<GroupMember> {
        val body = JSONObject()
        if (role != null) body.put("role", role)
        if (setAudienceLabel) {
            if (audienceLabel == null) body.put("audience_label", JSONObject.NULL)
            else body.put("audience_label", audienceLabel)
        }
        return when (val r = call(
            "PUT",
            "/groups/${enc(groupId)}/members/${enc(userId)}",
            token,
            body,
        )) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val member = r.value.optJSONObject("member")
                if (member == null) GroupsApiResult.Failure("Member missing from response")
                else GroupsApiResult.Success(parseMember(member))
            }
        }
    }

    suspend fun saveLabel(
        token: String,
        groupId: String,
        label: String,
        aliases: List<String>,
        previousLabel: String? = null,
    ): GroupsApiResult<List<GroupLabel>> {
        val body = JSONObject().put("label", label)
        val arr = JSONArray()
        aliases.forEach { arr.put(it) }
        body.put("aliases", arr)
        if (!previousLabel.isNullOrBlank()) body.put("previous_label", previousLabel)
        return when (val r = call("PUT", "/groups/${enc(groupId)}/labels", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> GroupsApiResult.Success(parseLabels(r.value.optJSONArray("labels")))
        }
    }

    suspend fun deleteLabel(
        token: String,
        groupId: String,
        label: String,
    ): GroupsApiResult<List<GroupLabel>> {
        val path = "/groups/${enc(groupId)}/labels?label=${enc(label)}"
        return when (val r = call("DELETE", path, token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> GroupsApiResult.Success(parseLabels(r.value.optJSONArray("labels")))
        }
    }

    suspend fun sendNotice(
        token: String,
        groupId: String,
        request: GroupNoticeRequest,
    ): GroupsApiResult<GroupNoticeSendResult> {
        val body = JSONObject().apply {
            put("client_key", request.clientKey)
            put("title", request.title)
            put("body", request.body)
            if (request.originalText != null) put("original_text", request.originalText)
            put("intended_audience", request.intendedAudience)
            if (request.audienceLabel != null) put("audience_label", request.audienceLabel)
            if (request.deadline != null) put("deadline", request.deadline)
                else put("deadline", JSONObject.NULL)
            put("reminder_offsets", JSONArray().apply {
                request.reminderOffsets
                    .filter { it > 0 }
                    .distinct()
                    .sorted()
                    .forEach { put(it) }
            })
            put("send_to_all", request.sendToAll)
        }
        return when (val r = call("POST", "/groups/${enc(groupId)}/notices", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val noticeJson = r.value.optJSONObject("notice")
                val notice = noticeJson?.let { parseReceivedNotice(it) }
                val count = r.value.optInt(
                    "recipient_count",
                    noticeJson?.optInt("recipient_count", 0) ?: 0,
                )
                GroupsApiResult.Success(
                    GroupNoticeSendResult(
                        notice = notice,
                        recipientCount = count,
                        idempotent = r.value.optBoolean("idempotent", false),
                    ),
                )
            }
        }
    }

    suspend fun fetchInbox(token: String): GroupsApiResult<List<ReceivedGroupNotice>> {
        return when (val r = call("GET", "/group-notices", token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val arr = r.value.optJSONArray("notices") ?: JSONArray()
                val out = mutableListOf<ReceivedGroupNotice>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { out += parseReceivedNotice(it) }
                }
                GroupsApiResult.Success(out)
            }
        }
    }

    /** Fetches one delivered notice through the authenticated recipient route. */
    suspend fun fetchNotice(token: String, noticeId: String): GroupsApiResult<ReceivedGroupNotice> {
        return when (val r = call("GET", "/group-notices/${enc(noticeId)}", token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val notice = r.value.optJSONObject("notice")
                if (notice == null) GroupsApiResult.Failure("Notice missing from response")
                else GroupsApiResult.Success(parseReceivedNotice(notice))
            }
        }
    }

    suspend fun fetchHistory(
        token: String,
        groupId: String,
    ): GroupsApiResult<List<GroupHistoryEntry>> {
        return when (val r = call("GET", "/groups/${enc(groupId)}/history", token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val arr = r.value.optJSONArray("notices") ?: JSONArray()
                val out = mutableListOf<GroupHistoryEntry>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { out += parseHistoryEntry(it) }
                }
                GroupsApiResult.Success(out)
            }
        }
    }

    suspend fun fetchHistoryDetail(
        token: String,
        groupId: String,
        noticeId: String,
    ): GroupsApiResult<GroupHistoryDetail> {
        return when (val r = call(
            "GET",
            "/groups/${enc(groupId)}/history/${enc(noticeId)}",
            token,
        )) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val notice = r.value.optJSONObject("notice")
                    ?: return GroupsApiResult.Failure("Notice missing from response")
                GroupsApiResult.Success(
                    GroupHistoryDetail(
                        notice = parseReceivedNotice(notice),
                        recipientCount = notice.optInt("recipient_count", 0),
                    ),
                )
            }
        }
    }

    /** Admin-only: fetches (generating on first call) the group's active invite code. */
    suspend fun fetchInvite(token: String, groupId: String): GroupsApiResult<String> =
        inviteCodeResult(call("POST", "/groups/${enc(groupId)}/invite", token))

    /** Admin-only: replaces the active invite code, immediately invalidating the old one. */
    suspend fun regenerateInvite(token: String, groupId: String): GroupsApiResult<String> =
        inviteCodeResult(call("POST", "/groups/${enc(groupId)}/invite/regenerate", token))

    private fun inviteCodeResult(result: GroupsApiResult<JSONObject>): GroupsApiResult<String> {
        return when (result) {
            is GroupsApiResult.Failure -> result
            is GroupsApiResult.Success -> {
                val code = InviteLink.normalizeCode(result.value.optString("code", ""))
                if (code == null) {
                    GroupsApiResult.Failure("Invite code missing from response")
                } else {
                    GroupsApiResult.Success(code)
                }
            }
        }
    }

    suspend fun previewInvite(
        token: String,
        code: String,
    ): GroupsApiResult<GroupInvitePreview> {
        val body = JSONObject().put("code", code)
        return when (val r = call("POST", "/invites/preview", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val json = r.value
                val id = json.optString("id", "")
                val name = json.optString("name", "")
                if (id.isBlank() || name.isBlank()) {
                    GroupsApiResult.Failure("Group missing from invite preview")
                } else {
                    val member = json.optBoolean("member", false)
                    GroupsApiResult.Success(
                        GroupInvitePreview(
                            id = id,
                            name = name,
                            member = member,
                            alreadyMember = json.optBoolean("already_member", member),
                        ),
                    )
                }
            }
        }
    }

    suspend fun joinInvite(token: String, code: String): GroupsApiResult<GroupJoinResult> {
        val body = JSONObject().put("code", code)
        return when (val r = call("POST", "/invites/join", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> {
                val json = r.value
                val id = json.optString("id", "")
                val name = json.optString("name", "")
                if (id.isBlank() || name.isBlank()) {
                    GroupsApiResult.Failure("Group missing from join response")
                } else {
                    GroupsApiResult.Success(
                        GroupJoinResult(
                            id = id,
                            name = name,
                            member = json.optBoolean("member", true),
                            alreadyMember = json.optBoolean("already_member", false),
                        ),
                    )
                }
            }
        }
    }

    suspend fun registerDeviceToken(
        token: String,
        deviceToken: String,
        platform: String = "android",
    ): GroupsApiResult<Unit> {
        val body = JSONObject().put("token", deviceToken).put("platform", platform)
        return when (val r = call("POST", "/device-tokens", token, body)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> GroupsApiResult.Success(Unit)
        }
    }

    suspend fun unregisterDeviceToken(
        token: String,
        deviceToken: String,
    ): GroupsApiResult<Unit> {
        val path = "/device-tokens?token=${enc(deviceToken)}"
        return when (val r = call("DELETE", path, token)) {
            is GroupsApiResult.Failure -> r
            is GroupsApiResult.Success -> GroupsApiResult.Success(Unit)
        }
    }

    private fun parseHistoryEntry(json: JSONObject): GroupHistoryEntry = GroupHistoryEntry(
        id = json.optString("id", ""),
        groupId = json.optString("group_id", ""),
        groupName = json.optString("group_name", ""),
        title = json.optString("title", ""),
        intendedAudience = json.optString("intended_audience", ""),
        audienceLabel = optStringNull(json, "audience_label"),
        deadline = optStringNull(json, "deadline"),
        sendToAll = json.optBoolean("send_to_all", false),
        createdAt = json.optString("created_at", ""),
        recipientCount = json.optInt("recipient_count", 0),
        reminderOffsets = parseReminderOffsets(json),
    )

    private fun parseGroupSummary(json: JSONObject): GroupSummary = GroupSummary(
        id = json.optString("id", ""),
        name = json.optString("name", ""),
        role = json.optString("role", "member"),
        audienceLabel = optStringNull(json, "audience_label"),
        memberCount = json.optInt("member_count", 0),
        labels = parseLabels(json.optJSONArray("labels")),
    )

    private fun parseGroupDetailResponse(root: JSONObject): GroupsApiResult<GroupDetail> {
        val group = root.optJSONObject("group")
            ?: return GroupsApiResult.Failure("Group missing from response")
        return GroupsApiResult.Success(
            GroupDetail(
                id = group.optString("id", ""),
                name = group.optString("name", ""),
                role = group.optString("role", "member"),
                audienceLabel = optStringNull(group, "audience_label"),
                labels = parseLabels(group.optJSONArray("labels")),
                members = parseMembers(group.optJSONArray("members")),
            ),
        )
    }

    private fun parseLabels(arr: JSONArray?): List<GroupLabel> {
        if (arr == null) return emptyList()
        val out = mutableListOf<GroupLabel>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val aliases = mutableListOf<String>()
            item.optJSONArray("aliases")?.let { a ->
                for (j in 0 until a.length()) {
                    val alias = a.optString(j, "").trim()
                    if (alias.isNotEmpty()) aliases += alias
                }
            }
            val label = item.optString("label", "").trim()
            if (label.isNotEmpty()) out += GroupLabel(label, aliases)
        }
        return out
    }

    private fun parseMembers(arr: JSONArray?): List<GroupMember> {
        if (arr == null) return emptyList()
        val out = mutableListOf<GroupMember>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out += parseMember(it) }
        }
        return out
    }

    private fun parseMember(json: JSONObject): GroupMember = GroupMember(
        userId = json.optString("user_id", ""),
        fullName = optStringNull(json, "full_name"),
        username = optStringNull(json, "username"),
        nid = optStringNull(json, "nid"),
        role = json.optString("role", "member"),
        audienceLabel = optStringNull(json, "audience_label"),
    )

    private fun parseReceivedNotice(json: JSONObject): ReceivedGroupNotice = ReceivedGroupNotice(
        id = json.optString("id", ""),
        groupId = json.optString("group_id", ""),
        groupName = json.optString("group_name", ""),
        senderId = json.optString("sender_id", ""),
        senderUsername = optStringNull(json, "sender_username"),
        title = json.optString("title", ""),
        body = json.optString("body", ""),
        originalText = optStringNull(json, "original_text"),
        intendedAudience = json.optString("intended_audience", ""),
        audienceLabel = optStringNull(json, "audience_label"),
        deadline = optStringNull(json, "deadline"),
        sendToAll = json.optBoolean("send_to_all", false),
        createdAt = json.optString("created_at", ""),
        deliveredAt = optStringNull(json, "delivered_at"),
        reminderOffsets = parseReminderOffsets(json),
    )

    private fun parseReminderOffsets(json: JSONObject): List<Long> {
        val arr = json.optJSONArray("reminder_offsets") ?: return emptyList()
        val values = mutableListOf<Long>()
        for (i in 0 until arr.length()) {
            val raw = arr.opt(i)
            if (raw is Number) {
                val minutes = raw.toLong()
                if (minutes > 0) values += minutes
            }
        }
        return normalizeReminderOffsetMinutes(values)
    }

    private fun optStringNull(json: JSONObject, name: String): String? {
        if (!json.has(name) || json.isNull(name)) return null
        return json.optString(name, "").takeIf { it.isNotBlank() }
    }
}
