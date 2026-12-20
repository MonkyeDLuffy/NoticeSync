package app.noticesync.data

import app.noticesync.BuildConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private fun defaultUpdateHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5L, TimeUnit.SECONDS)
    .readTimeout(5L, TimeUnit.SECONDS)
    .callTimeout(10L, TimeUnit.SECONDS)
    .build()

/** Fetches the public `GET /app-version` payload without blocking the UI. */
class AppUpdateRepository(
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
    private val client: OkHttpClient = defaultUpdateHttpClient(),
) {
    suspend fun fetchLatestRelease(): ReleaseFetchResult = withContext(Dispatchers.IO) {
        val baseUrl = apiBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext ReleaseFetchResult.Failure()
        }
        val request = try {
            Request.Builder()
                .url("$baseUrl/app-version")
                .header("Accept", "application/json")
                .get()
                .build()
        } catch (_: Exception) {
            return@withContext ReleaseFetchResult.Failure()
        }
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    ReleaseFetchResult.Failure()
                } else {
                    val body = response.body?.string().orEmpty()
                    val info = parseAppReleaseInfo(body)
                    if (info == null) {
                        ReleaseFetchResult.Failure()
                    } else {
                        ReleaseFetchResult.Success(info)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ReleaseFetchResult.Failure()
        }
    }
}
