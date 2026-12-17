package app.noticesync.data

import android.content.Context
import app.noticesync.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Talks to Supabase Auth directly (REST API, using the public anon key) so the
 * app does not need the Supabase client SDK as a dependency.
 *
 * Endpoints used (all under {SUPABASE_URL}/auth/v1):
 *   POST /signup           — email/password signup
 *   POST /token?grant_type=password   — email/password login
 *   POST /logout           — invalidate the access token
 *
 * `SUPABASE_URL` and `SUPABASE_ANON_KEY` are read from BuildConfig, which is
 * populated from `local.properties` (machine-specific, kept out of Git).
 */
class AuthRepository(
    private val context: Context,
    private val supabaseUrl: String = BuildConfig.SUPABASE_URL,
    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY,
) {

    /** Emits the outcome of the most recent auth operation for the UI. */

    /** Sign up with email and password. */
    suspend fun signup(email: String, password: String): AuthResult =
        withContext(Dispatchers.Default) {
            val result = post("$supabaseUrl/auth/v1/signup", mapOf(
                "email" to email,
                "password" to password,
            ))
            parseAuthResponse(result)
        }

    /** Log in with email and password. */
    suspend fun login(email: String, password: String): AuthResult =
        withContext(Dispatchers.Default) {
            val result = post("$supabaseUrl/auth/v1/token?grant_type=password", mapOf(
                "email" to email,
                "password" to password,
            ))
            parseAuthResponse(result)
        }

    /** Log out (invalidates the access token on Supabase). */
    suspend fun logout(accessToken: String): ApiResult<Unit> =
        withContext(Dispatchers.Default) {
            try {
                val url = URL("$supabaseUrl/auth/v1/logout")
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("apikey", anonKey)
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
                connection.outputStream.use { OutputStream -> }
                val code = connection.responseCode
                connection.disconnect()
                if (code == 200 || code == 204) {
                    ApiResult.Success(Unit)
                } else {
                    ApiResult.Error("logout failed ($code)")
                }
            } catch (e: Exception) {
                ApiResult.Error(e.message ?: "logout failed")
            }
        }

    private suspend fun post(url: String, body: Map<String, Any?>): HttpResult =
        withContext(Dispatchers.Default) {
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.addRequestProperty("apikey", anonKey)
                connection.addRequestProperty("Authorization", "Bearer $anonKey")
                connection.addRequestProperty("Content-Type", "application/json")
                val jsonBody = org.json.JSONObject(body).toString().toByteArray(StandardCharsets.UTF_8)
                connection.outputStream.use { it.write(jsonBody) }
                val code = connection.responseCode
                // Read the error stream for non-2xx responses; the input stream
                // for successful (2xx) responses. Never log the body: it may
                // contain the API key, tokens, or user credentials.
                val bodyBytes = when {
                    code in 200..299 -> connection.inputStream.use { it.readBytes() }
                    else -> connection.errorStream?.use { it.readBytes() }
                }
                val body = bodyBytes?.toString(StandardCharsets.UTF_8) ?: ""
                connection.disconnect()
                HttpResult(code, body)
            } catch (e: Exception) {
                HttpResult(-1, e.message ?: "network error")
            }
        }

    private fun parseAuthResponse(http: HttpResult): AuthResult {
        return when {
            http.code == -1 -> AuthResult.Error("Network error: ${http.body ?: "unable to connect"}")
            http.code in 200..299 -> {
                try {
                    val json = org.json.JSONObject(http.body)
                    val accessToken = json.optString("access_token", null)
                    val refreshToken = json.optString("refresh_token", null)
                    val user = json.optJSONObject("user")
                    val userId = user?.optString("id", null)
                    val userEmail = user?.optString("email", null)
                    val expiresIn = json.optLong("expires_in", 3600)

                    if (accessToken != null && userId != null) {
                        AuthResult.Authenticated(
                            accessToken = accessToken,
                            refreshToken = refreshToken,
                            userId = userId,
                            userEmail = userEmail,
                            expiresInSeconds = expiresIn,
                        )
                    } else {
                        // Email confirmation is disabled by design, so a successful
                        // signup normally issues a session. Guard anyway: invite the
                        // user to sign in rather than claiming an email was sent.
                        AuthResult.SignUpComplete(email = userEmail)
                    }
                } catch (e: Exception) {
                    AuthResult.Error("failed to parse auth response")
                }
            }
            else -> {
                val msg = supabaseErrorMessage(http.body)
                AuthResult.Error("Signup failed (HTTP $http.code): $msg")
            }
        }
    }

    /** Extract a readable Supabase error message, never leaking secrets/tokens. */
    private fun supabaseErrorMessage(body: String): String {
        return try {
            val json = org.json.JSONObject(body)
            val msg = json.optString("error", null)
                ?: json.optString("error_description", null)
                ?: json.optString("msg", null)
                ?: json.optString("message", null)
            if (msg.isNotEmpty()) msg else httpBodySummary(body)
        } catch (_: Exception) {
            httpBodySummary(body)
        }
    }

    /** A short, safe summary of a response body for logging/display. */
    private fun httpBodySummary(body: String): String {
        val trimmed = body.trim()
        return if (trimmed.isNotEmpty()) trimmed.take(200) else "(no body)"
    }

    private data class HttpResult(val code: Int, val body: String)
}

/** Outcome of a signup / login attempt. */
sealed class AuthResult {
    data class Authenticated(
        val accessToken: String,
        val refreshToken: String?,
        val userId: String,
        val userEmail: String?,
        val expiresInSeconds: Long,
    ) : AuthResult()
    /** Signup succeeded but no session was issued — invite the user to sign in. */
    data class SignUpComplete(val email: String?) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

/** Simple wrapper for non-auth API calls. */
sealed class ApiResult<out T> {
    data class Success<out T>(val data: T) : ApiResult<T>()
    data class Error(val message: String) : ApiResult<Nothing>()
}

/** UI-visible event emitted by [AuthRepository]. */
sealed class AuthEvent {
    object Checking : AuthEvent()
    object Authenticated : AuthEvent()
    object Unauthenticated : AuthEvent()
}
