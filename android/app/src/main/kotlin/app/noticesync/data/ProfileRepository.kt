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
 * Calls the NoticeSync Worker's authenticated profile endpoints:
 *   GET  /me   — fetch the caller's profile (or onboarding-required flag)
 *   PUT  /me   — create / update the caller's profile
 *
 * Requests carry `Authorization: Bearer <access_token>`; the Worker verifies
 * the Supabase JWT and maps `sub` to the profile row. `API_BASE_URL` is read
 * from BuildConfig (populated from `local.properties`, kept out of Git).
 */
class ProfileRepository(
    private val context: Context,
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
) {

    /** The caller's profile, or null if no profile exists yet (onboarding needed). */
    suspend fun getProfile(accessToken: String): ProfileResult = withContext(Dispatchers.Default) {
        try {
            val url = URL("$apiBaseUrl/me")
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
                    val profileJson = json.optJSONObject("profile")
                    val onboardingRequired = json.optBoolean("onboardingRequired", true)
                    ProfileResult.Found(
                        profile = profileJson?.let { profileJsonToProfile(it) },
                        onboardingRequired = onboardingRequired || profileJson == null,
                    )
                }
                code == 401 -> ProfileResult.Unauthorized
                else -> ProfileResult.Error("profile fetch failed ($code)")
            }
        } catch (e: Exception) {
            ProfileResult.Error(e.message ?: "network error")
        }
    }

    /** Create or update the caller's profile. */
    suspend fun saveProfile(accessToken: String, profile: ProfileRequest): ProfileResult = withContext(Dispatchers.Default) {
        try {
            val body = org.json.JSONObject().apply {
                put("full_name", profile.fullName)
                put("username", profile.username)
                put("college", profile.college)
                put("course_branch", profile.courseBranch)
                put("batch_year", profile.batchYear)
                put("semester", profile.semester)
                put("section", profile.section)
                val groupValue = AcademicGroup.normalizeValue(profile.groupType, profile.groupValue)
                put("group_type", profile.groupType.name)
                if (groupValue != null) put("group_value", groupValue) else put("group_value", org.json.JSONObject.NULL)
                val labGroup = when (profile.groupType) {
                    GroupType.NONE -> profile.labGroup?.trim()?.takeIf { it.isNotBlank() }
                    else -> AcademicGroup.canonicalLabGroup(profile.groupType, groupValue)
                }
                if (labGroup != null) put("lab_group", labGroup) else put("lab_group", org.json.JSONObject.NULL)
                if (profile.rollNumber != null) put("roll_number", profile.rollNumber)
                if (profile.erpNumber != null) put("erp_number", profile.erpNumber)
                // role is intentionally omitted: it is server-assigned.
            }
            val url = URL("$apiBaseUrl/me")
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
                    val profileJson = json.optJSONObject("profile")
                    ProfileResult.Saved(
                        profile = profileJson?.let { profileJsonToProfile(it) },
                    )
                }
                code == 400 -> ProfileResult.Error(respBody.ifBlank { "Invalid request" })
                code == 401 -> ProfileResult.Unauthorized
                code == 409 -> ProfileResult.Conflict("Username already taken")
                else -> ProfileResult.Error("save failed ($code)")
            }
        } catch (e: Exception) {
            ProfileResult.Error(e.message ?: "network error")
        }
    }

    private fun profileJsonToProfile(json: org.json.JSONObject): Profile {
        val legacyLabGroup = optStringNull(json, "lab_group")
        val hasTypedGroup = json.has("group_type") && !json.isNull("group_type")
        val storedGroup = AcademicGroup.resolveStoredGroup(
            hasTypedGroup = hasTypedGroup,
            storedType = if (hasTypedGroup) json.optString("group_type", "NONE") else null,
            storedValue = if (hasTypedGroup) optStringNull(json, "group_value") else null,
            legacyLabGroup = legacyLabGroup,
        )
        return Profile(
            id = json.optString("id", ""),
            fullName = json.optString("full_name", ""),
            username = json.optString("username", ""),
            college = json.optString("college", ""),
            courseBranch = json.optString("course_branch", ""),
            batchYear = json.optInt("batch_year", 0),
            semester = json.optInt("semester", 0),
            section = json.optString("section", ""),
            labGroup = legacyLabGroup,
            rollNumber = optStringNull(json, "roll_number"),
            erpNumber = optStringNull(json, "erp_number"),
            role = json.optString("role", "student"),
            nid = json.optString("nid", ""),
            canPublish = json.optBoolean("can_publish", false),
            publishTargets = optPublishTargets(json),
            groupType = storedGroup.type,
            groupValue = storedGroup.value,
        )
    }

    private fun optPublishTargets(json: org.json.JSONObject): List<PublishTarget> {
        val arr = json.optJSONArray("publish_targets")
        if (arr == null) return emptyList()
        val targets = mutableListOf<PublishTarget>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            targets.add(
                PublishTarget(
                    classId = item.optString("class_id", ""),
                    sectionId = optStringNull(item, "section_id"),
                ),
            )
        }
        return targets.toList()
    }

    private fun optStringNull(json: org.json.JSONObject, name: String): String? {
        return if (json.isNull(name) || !json.has(name)) null else json.optString(name, "")
    }
}

/** The caller's profile. */
data class Profile(
    val id: String,
    val fullName: String,
    val username: String,
    val college: String,
    val courseBranch: String,
    val batchYear: Int,
    val semester: Int,
    val section: String,
    val labGroup: String?,
    val rollNumber: String?,
    val erpNumber: String?,
    val role: String,
    /** Permanent public Notice ID generated on the server. */
    val nid: String,
    /** Whether the caller is a class rep permitted to publish notices. */
    val canPublish: Boolean,
    /** Class/section targets the caller may publish to (server-managed). */
    val publishTargets: List<PublishTarget>,
    /** Typed optional academic group, kept separate from [section]. */
    val groupType: GroupType = GroupType.NONE,
    val groupValue: String? = null,
)

/** A class/section the caller is permitted to publish notices to. */
data class PublishTarget(val classId: String, val sectionId: String?)

/** Input for creating / updating a profile. */
data class ProfileRequest(
    val fullName: String,
    val username: String,
    val college: String,
    val courseBranch: String,
    val batchYear: Int,
    val semester: Int,
    val section: String,
    val labGroup: String? = null,
    val rollNumber: String? = null,
    val erpNumber: String? = null,
    val groupType: GroupType = GroupType.NONE,
    val groupValue: String? = null,
)

/** Outcome of profile fetch / save. */
sealed class ProfileResult {
    object Unauthorized : ProfileResult()
    data class Found(val profile: Profile?, val onboardingRequired: Boolean) : ProfileResult()
    data class Saved(val profile: Profile?) : ProfileResult()
    data class Conflict(val message: String) : ProfileResult()
    data class Error(val message: String) : ProfileResult()
}
