package app.noticesync.data

import app.noticesync.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class HealthRepository(
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
    private val client: OkHttpClient = OkHttpClient(),
) {

    private val expectedStatus = "ok"
    private val expectedService = "noticesync"

    suspend fun checkHealth(): Boolean = withContext(Dispatchers.Default) {
        val url = apiBaseUrl.trimEndIfSuffix("/") + "/health"
        try {
            val request = Request.Builder().url(url).get().build()
            val response = client.newCall(request).execute()
            if (response.code != 200) {
                false
            } else {
                val body = response.body?.string().orEmpty()
                val status = jsonField(body, "status")
                val service = jsonField(body, "service")
                status == expectedStatus && service == expectedService
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun jsonField(json: String, field: String): String? {
        val pattern = kotlin.text.Regex("\"${kotlin.text.Regex.escape(field)}\"\\s*:\\s*\"([^\"]*)\"")
        return pattern.find(json)?.groupValues?.get(1)
    }
}

private fun String.trimEndIfSuffix(suffix: String): String =
    if (endsWith(suffix)) dropLast(suffix.length) else this
