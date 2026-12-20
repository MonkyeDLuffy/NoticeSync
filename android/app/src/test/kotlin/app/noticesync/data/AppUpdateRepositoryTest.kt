package app.noticesync.data

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateRepositoryTest {

    private val releaseUrl =
        "https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.4"
    private val assetUrl =
        "https://github.com/MonkyeDLuffy/NoticeSync/releases/download/v0.5.0-beta.4/NoticeSync-0.5.0-beta.4.apk"

    private val validBody = """
        {
          "latestVersionCode": 9,
          "versionName": "0.5.0-beta.4",
          "releaseNotes": ["Parsing improved", "Reminders added"],
          "releaseUrl": "$releaseUrl",
          "assetUrl": "$assetUrl"
        }
    """.trimIndent()

    private fun testClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(500, TimeUnit.MILLISECONDS)
        .readTimeout(500, TimeUnit.MILLISECONDS)
        .callTimeout(1, TimeUnit.SECONDS)
        .build()

    /** Minimal one-request-at-a-time HTTP server using only Android/JVM APIs. */
    private class LocalHttpServer(
        private val status: Int,
        private val body: String,
    ) : Closeable {
        private val socket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int = socket.localPort
        private val thread = Thread {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { client ->
                        client.soTimeout = 500
                        val reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val bodyBytes = body.toByteArray(Charsets.UTF_8)
                        val reason = if (status == 200) "OK" else "Error"
                        val headers = "HTTP/1.1 $status $reason\r\n" +
                            "Content-Type: application/json\r\n" +
                            "Content-Length: ${bodyBytes.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        val out = client.getOutputStream()
                        out.write(headers.toByteArray(Charsets.US_ASCII))
                        out.write(bodyBytes)
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // Server closed.
            }
        }

        init {
            thread.isDaemon = true
            thread.start()
        }

        override fun close() {
            socket.close()
        }
    }

    private fun withServer(
        status: Int = 200,
        body: String = validBody,
        block: suspend (baseUrl: String) -> Unit,
    ) = runBlocking {
        LocalHttpServer(status, body).use { server ->
            block("http://127.0.0.1:${server.port}")
        }
    }

    private fun withDroppingServer(block: suspend (port: Int) -> Unit) = runBlocking {
        val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val thread = Thread {
            try {
                socket.accept().use { it.close() }
            } catch (_: Exception) {
                // Test server closed before/after accept.
            }
        }
        thread.isDaemon = true
        thread.start()
        try {
            block(socket.localPort)
        } finally {
            socket.close()
        }
    }

    @Test
    fun `fetch parses public metadata from local server`() = withServer { baseUrl ->
        val repository = AppUpdateRepository(apiBaseUrl = baseUrl, client = testClient())

        val result = repository.fetchLatestRelease()

        assertTrue(result is ReleaseFetchResult.Success)
        val info = (result as ReleaseFetchResult.Success).info
        assertEquals(9, info.latestVersionCode)
        assertEquals("0.5.0-beta.4", info.versionName)
        assertEquals(listOf("Parsing improved", "Reminders added"), info.releaseNotes)
        assertEquals(releaseUrl, info.releaseUrl)
        assertEquals(assetUrl, info.assetUrl)
        assertEquals(assetUrl, info.officialDownloadUrl())
    }

    @Test
    fun `fetch tolerates a trailing slash in the api base url`() = withServer { baseUrl ->
        val repository = AppUpdateRepository(apiBaseUrl = "$baseUrl/", client = testClient())

        assertTrue(repository.fetchLatestRelease() is ReleaseFetchResult.Success)
    }

    @Test
    fun `fetch reports failure on server error`() =
        withServer(status = 500, body = """{"error":"boom"}""") { baseUrl ->
            val repository = AppUpdateRepository(apiBaseUrl = baseUrl, client = testClient())

            assertEquals(ReleaseFetchResult.Failure(), repository.fetchLatestRelease())
        }

    @Test
    fun `fetch reports failure on malformed metadata`() =
        withServer(body = "not json") { baseUrl ->
            val repository = AppUpdateRepository(apiBaseUrl = baseUrl, client = testClient())

            assertEquals(ReleaseFetchResult.Failure(), repository.fetchLatestRelease())
        }

    @Test
    fun `fetch rejects unofficial download urls`() =
        withServer(
            body = validBody.replace(
                assetUrl,
                "https://evil.example/NoticeSync-0.5.0-beta.4.apk",
            ),
        ) { baseUrl ->
            val repository = AppUpdateRepository(apiBaseUrl = baseUrl, client = testClient())

            assertEquals(ReleaseFetchResult.Failure(), repository.fetchLatestRelease())
        }

    @Test
    fun `fetch reports failure when connection drops`() = withDroppingServer { port ->
        val repository = AppUpdateRepository(
            apiBaseUrl = "http://127.0.0.1:$port",
            client = testClient(),
        )

        assertEquals(ReleaseFetchResult.Failure(), repository.fetchLatestRelease())
    }

    @Test
    fun `fetch reports failure when server is unreachable`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val repository = AppUpdateRepository(
            apiBaseUrl = "http://127.0.0.1:$port",
            client = testClient(),
        )

        assertEquals(ReleaseFetchResult.Failure(), repository.fetchLatestRelease())
    }

    @Test
    fun `fetch reports failure when api base url is blank`() = runBlocking {
        val repository = AppUpdateRepository(apiBaseUrl = "  ", client = testClient())

        assertEquals(ReleaseFetchResult.Failure(), repository.fetchLatestRelease())
    }
}
