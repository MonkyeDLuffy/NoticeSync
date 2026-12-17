package app.noticesync.data

import android.content.Context
import app.noticesync.BuildConfig
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Calls the NoticeSync Worker's notice endpoints:
 *   GET    /notices   — list notices the caller is eligible to read
 *   GET    /notices/:id — read a single notice (audience-filtered)
 *   POST   /notices   — publish a notice (class rep only)
 *   PUT    /notices/:id — edit a notice (class rep only)
 *
 * Requests carry `Authorization: Bearer <access_token>`. The Worker verifies
 * the Supabase JWT and enforces class-rep / audience rules server-side.
 * `API_BASE_URL` is read from BuildConfig (populated from local.properties).
 */
class NoticeRepository(
    private val context: Context,
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
) {

    /** The caller's eligible notices. */
    suspend fun getNotices(accessToken: String): NoticeResult = withContext(Dispatchers.Default) {
        try {
            val url = URL("$apiBaseUrl/notices")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.addRequestProperty("Authorization", "Bearer $accessToken")
            val code = connection.responseCode
            val body = when (code) {
                200 -> connection.inputStream.use { it.readBytes() }.toString(StandardCharsets.UTF_8)
                else -> connection.errorStream.use { it?.readBytes()?.toString(StandardCharsets.UTF_8) ?: "" }
            }
            connection.disconnect()

            when {
                code == 200 -> {
                    val json = org.json.JSONObject(body)
                    val noticesJson = json.optJSONArray("notices")
                    val notices = mutableListOf<Notice>()
                    if (noticesJson != null) {
                        for (i in 0 until noticesJson.length()) {
                            noticesJson.optJSONObject(i)?.let { notices.add(noticeJsonToNotice(it)) }
                        }
                    }
                    NoticeResult.Found(notices = notices.toList())
                }
                code == 401 -> NoticeResult.Unauthorized
                else -> NoticeResult.Error("notice feed failed ($code)")
            }
        } catch (e: Exception) {
            NoticeResult.Error(e.message ?: "network error")
        }
    }

    /** Read a single notice by ID (audience-filtered). */
    suspend fun getNotice(accessToken: String, noticeId: String): NoticeResult = withContext(Dispatchers.Default) {
        try {
            val url = URL("$apiBaseUrl/notices/$noticeId")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.addRequestProperty("Authorization", "Bearer $accessToken")
            val code = connection.responseCode
            val body = when (code) {
                200 -> connection.inputStream.use { it.readBytes() }.toString(StandardCharsets.UTF_8)
                else -> connection.errorStream.use { it?.readBytes()?.toString(StandardCharsets.UTF_8) ?: "" }
            }
            connection.disconnect()

            when {
                code == 200 -> {
                    val json = org.json.JSONObject(body)
                    val noticeJson = json.optJSONObject("notice")
                    NoticeResult.FoundNotice(
                        notice = noticeJson?.let { noticeJsonToNotice(it) },
                    )
                }
                code == 401 -> NoticeResult.Unauthorized
                code == 404 -> NoticeResult.NotFound
                else -> NoticeResult.Error("notice read failed ($code)")
            }
        } catch (e: Exception) {
            NoticeResult.Error(e.message ?: "network error")
        }
    }

    /** Publish a new notice. */
    suspend fun publishNotice(
        accessToken: String,
        request: NoticeRequest,
    ): NoticeResult = withContext(Dispatchers.Default) {
        try {
            val body = org.json.JSONObject().apply {
                put("title", request.title)
                put("body", request.body)
                put("class_id", request.classId)
                if (request.audience != null) put("audience", request.audience)
                if (request.sectionId != null) put("section_id", request.sectionId)
                if (request.deadline != null) put("deadline", request.deadline)
            }
            val url = URL("$apiBaseUrl/notices")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.addRequestProperty("Authorization", "Bearer $accessToken")
            connection.addRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code == 200) connection.inputStream else connection.errorStream
            val respBody = stream.use { it?.readBytes()?.toString(StandardCharsets.UTF_8) ?: "" }
            connection.disconnect()

            when {
                code == 200 -> {
                    val json = org.json.JSONObject(respBody)
                    val noticeJson = json.optJSONObject("notice")
                    NoticeResult.Published(
                        notice = noticeJson?.let { noticeJsonToNotice(it) },
                    )
                }
                code == 401 -> NoticeResult.Unauthorized
                code == 403 -> NoticeResult.Forbidden
                code == 400 -> NoticeResult.Error(respBody.ifBlank { "Invalid request" })
                else -> NoticeResult.Error("publish failed ($code)")
            }
        } catch (e: Exception) {
            NoticeResult.Error(e.message ?: "network error")
        }
    }

    /** Edit an existing notice (e.g. deadline correction). */
    suspend fun editNotice(
        accessToken: String,
        noticeId: String,
        request: NoticeRequest,
    ): NoticeResult = withContext(Dispatchers.Default) {
        try {
            val body = org.json.JSONObject().apply {
                put("title", request.title)
                put("body", request.body)
                put("class_id", request.classId)
                if (request.audience != null) put("audience", request.audience)
                if (request.sectionId != null) put("section_id", request.sectionId)
                if (request.deadline != null) put("deadline", request.deadline)
            }
            val url = URL("$apiBaseUrl/notices/$noticeId")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.addRequestProperty("Authorization", "Bearer $accessToken")
            connection.addRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code == 200) connection.inputStream else connection.errorStream
            val respBody = stream.use { it?.readBytes()?.toString(StandardCharsets.UTF_8) ?: "" }
            connection.disconnect()

            when {
                code == 200 -> {
                    val json = org.json.JSONObject(respBody)
                    val noticeJson = json.optJSONObject("notice")
                    NoticeResult.Updated(
                        notice = noticeJson?.let { noticeJsonToNotice(it) },
                    )
                }
                code == 401 -> NoticeResult.Unauthorized
                code == 403 -> NoticeResult.Forbidden
                code == 404 -> NoticeResult.NotFound
                code == 400 -> NoticeResult.Error(respBody.ifBlank { "Invalid request" })
                else -> NoticeResult.Error("edit failed ($code)")
            }
        } catch (e: Exception) {
            NoticeResult.Error(e.message ?: "network error")
        }
    }

    private fun noticeJsonToNotice(json: org.json.JSONObject): Notice {
        return Notice(
            id = json.optString("id", ""),
            title = json.optString("title", ""),
            body = json.optString("body", ""),
            deadline = optStringNull(json, "deadline"),
            publisherId = json.optString("publisher_id", ""),
            audience = json.optString("audience", "class"),
            classId = json.optString("class_id", ""),
            sectionId = optStringNull(json, "section_id"),
            createdAt = json.optString("created_at", ""),
            updatedAt = json.optString("updated_at", ""),
            updated = json.optBoolean("updated", false),
        )
    }

    private fun optStringNull(json: org.json.JSONObject, name: String): String? {
        return if (json.isNull(name) || !json.has(name)) null else json.optString(name, null)
    }
}

/** A notice. Deadlines are ISO-8601 strings from the server. */
data class Notice(
    val id: String,
    val title: String,
    val body: String,
    val deadline: String?,
    val publisherId: String,
    val audience: String,
    val classId: String,
    val sectionId: String?,
    val createdAt: String,
    val updatedAt: String,
    val updated: Boolean,
)

/** Request to publish or edit a notice. */
data class NoticeRequest(
    val title: String,
    val body: String,
    val classId: String,
    val audience: String? = "class",
    val sectionId: String? = null,
    val deadline: String? = null,
)

/** Outcome of notice feed / read / publish / edit. */
sealed class NoticeResult {
    object Unauthorized : NoticeResult()
    object Forbidden : NoticeResult()
    object NotFound : NoticeResult()
    data class Found(val notices: List<Notice>) : NoticeResult()
    data class FoundNotice(val notice: Notice?) : NoticeResult()
    data class Published(val notice: Notice?) : NoticeResult()
    data class Updated(val notice: Notice?) : NoticeResult()
    data class Error(val message: String) : NoticeResult()
}
