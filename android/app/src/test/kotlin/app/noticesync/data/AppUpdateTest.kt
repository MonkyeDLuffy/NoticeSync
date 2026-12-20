package app.noticesync.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {

    private val releaseUrl =
        "https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.5"
    private val assetUrl =
        "https://github.com/MonkyeDLuffy/NoticeSync/releases/download/v0.5.0-beta.5/NoticeSync-0.5.0-beta.5.apk"

    private val release = AppReleaseInfo(
        latestVersionCode = 10,
        versionName = "0.5.0-beta.5",
        releaseNotes = listOf("First note", "Second note"),
        releaseUrl = releaseUrl,
        assetUrl = assetUrl,
    )

    private fun releaseJson(
        code: String = "10",
        name: String = "\"0.5.0-beta.5\"",
        notes: String = "[\"First note\", \"Second note\"]",
        release: String = "\"$releaseUrl\"",
        asset: String = "\"$assetUrl\"",
    ): String = """
        {
          "latestVersionCode": $code,
          "versionName": $name,
          "releaseNotes": $notes,
          "releaseUrl": $release,
          "assetUrl": $asset
        }
    """.trimIndent()

    private fun manager(
        installedVersionCode: Int = 9,
        store: UpdateCheckStore = InMemoryUpdateCheckStore(),
        clock: () -> Long = { 1_000_000L },
        fetchRelease: suspend () -> ReleaseFetchResult,
    ): AppUpdateManager = AppUpdateManager(
        installedVersionCode = installedVersionCode,
        fetchRelease = fetchRelease,
        store = store,
        clock = clock,
    )

    // ---- version comparison ----

    @Test
    fun `older installed version offers an update`() {
        assertTrue(isUpdateAvailable(installedVersionCode = 9, latestVersionCode = 10))
    }

    @Test
    fun `equal installed version is up to date`() {
        assertFalse(isUpdateAvailable(installedVersionCode = 10, latestVersionCode = 10))
    }

    @Test
    fun `newer installed version is not offered a downgrade`() {
        assertFalse(isUpdateAvailable(installedVersionCode = 11, latestVersionCode = 10))
    }

    // ---- metadata parsing and URL validation ----

    @Test
    fun `parseAppReleaseInfo parses valid metadata`() {
        val parsed = parseAppReleaseInfo(releaseJson())
        assertEquals(release, parsed)
        assertEquals(assetUrl, parsed?.officialDownloadUrl())
    }

    @Test
    fun `parseAppReleaseInfo decodes JSON string escapes`() {
        val parsed = parseAppReleaseInfo(
            releaseJson(notes = "[\"Line \\\"one\\\"\\nLine two\"]"),
        )
        assertEquals(listOf("Line \"one\"\nLine two"), parsed?.releaseNotes)
    }

    @Test
    fun `parseAppReleaseInfo allows missing assetUrl and falls back to releaseUrl`() {
        val parsed = parseAppReleaseInfo(
            """
            {
              "latestVersionCode": 10,
              "versionName": "0.5.0-beta.5",
              "releaseNotes": ["Note"],
              "releaseUrl": "$releaseUrl"
            }
            """.trimIndent(),
        )
        assertTrue(parsed != null)
        assertNull(parsed?.assetUrl)
        assertEquals(releaseUrl, parsed?.officialDownloadUrl())
    }

    @Test
    fun `parseAppReleaseInfo rejects malformed or unsafe metadata`() {
        val invalidBodies = listOf(
            "",
            "not json",
            "{}",
            "[]",
            releaseJson(code = "0"),
            releaseJson(code = "-1"),
            releaseJson(code = "10.5"),
            releaseJson(code = "\"10\""),
            releaseJson(name = "\"  \""),
            releaseJson(name = "10"),
            releaseJson(notes = "[]"),
            releaseJson(notes = "[\"ok\", 3]"),
            releaseJson(notes = "\"one note\""),
            releaseJson(asset = "true"),
            releaseJson(release = "\"https://evil.example/MonkyeDLuffy/NoticeSync/releases/tag/v1\""),
            releaseJson(
                asset = "\"http://github.com/MonkyeDLuffy/NoticeSync/releases/download/v1/Other.apk\"",
            ),
            releaseJson() + " trailing",
        )
        invalidBodies.forEach { body ->
            assertNull(body, parseAppReleaseInfo(body))
        }
    }

    @Test
    fun `official download url requires validated official URLs`() {
        val noAsset = release.copy(assetUrl = null)
        assertEquals(releaseUrl, noAsset.officialDownloadUrl())

        val unsafeAsset = release.copy(assetUrl = "https://evil.example/NoticeSync.apk")
        assertEquals(releaseUrl, unsafeAsset.officialDownloadUrl())

        val unsafeBoth = release.copy(
            releaseUrl = "https://evil.example/release",
            assetUrl = "https://evil.example/NoticeSync.apk",
        )
        assertNull(unsafeBoth.officialDownloadUrl())
    }

    @Test
    fun `official release URLs require the NoticeSync GitHub release prefix`() {
        assertTrue(isOfficialNoticeSyncReleaseUrl(releaseUrl))
        assertTrue(isOfficialNoticeSyncReleaseUrl(assetUrl))
        assertTrue(
            isOfficialNoticeSyncReleaseUrl(
                "https://github.com:443/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.4",
            ),
        )
        val invalid = listOf(
            "",
            "http://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.5",
            "https://github.com.evil.example/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.5",
            "https://evil.example/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.5",
            "https://github.com@evil.example/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.5",
            "https://github.com/MonkyeDLuffy/OtherRepo/releases/tag/v0.5.0-beta.5",
            "https://github.com/MonkyeDLuffy/NoticeSync/releases/../OtherRepo/tag/v1",
            "https://github.com/MonkyeDLuffy/NoticeSync/releases/%2e%2e/OtherRepo/tag/v1",
            "https://github.com:8443/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.5",
            "https://github.com/MonkyeDLuffy/NoticeSync/releases",
            " $releaseUrl",
            "$releaseUrl ",
        )
        invalid.forEach { url ->
            assertFalse(url, isOfficialNoticeSyncReleaseUrl(url))
        }
    }

    // ---- automatic checks ----

    @Test
    fun `automatic check shows dialog when metadata is newer`() = runBlocking {
        var calls = 0
        val manager = manager(fetchRelease = {
            calls++
            ReleaseFetchResult.Success(release)
        })

        manager.checkAutomatically()

        val state = manager.state.value
        assertFalse(state.isChecking)
        assertTrue(state.showUpdateDialog)
        assertEquals(release, state.availableRelease)
        assertEquals(UpdateCheckOutcome.UpdateAvailable(release), state.lastOutcome)
        assertEquals(1, calls)
    }

    @Test
    fun `automatic check stays silent when installed version is equal`() = runBlocking {
        val manager = manager(installedVersionCode = 10, fetchRelease = {
            ReleaseFetchResult.Success(release)
        })

        manager.checkAutomatically()

        val state = manager.state.value
        assertFalse(state.isChecking)
        assertFalse(state.showUpdateDialog)
        assertNull(state.availableRelease)
        assertEquals(UpdateCheckOutcome.UpToDate, state.lastOutcome)
        assertEquals("You're up to date.", updateSettingsStatus(state).text)
    }

    @Test
    fun `installed build newer than metadata is treated as up to date`() = runBlocking {
        val manager = manager(installedVersionCode = 11, fetchRelease = {
            ReleaseFetchResult.Success(release)
        })

        manager.checkAutomatically()

        val state = manager.state.value
        assertFalse(state.showUpdateDialog)
        assertNull(state.availableRelease)
        assertEquals(UpdateCheckOutcome.UpToDate, state.lastOutcome)
    }

    @Test
    fun `automatic checks are throttled for six hours`() = runBlocking {
        var now = 1_000_000L
        var calls = 0
        val manager = manager(clock = { now }, fetchRelease = {
            calls++
            ReleaseFetchResult.Success(release)
        })

        manager.checkAutomatically()
        assertEquals(1, calls)

        now = 1_000_000L + AUTO_UPDATE_CHECK_INTERVAL_MS - 1
        manager.checkAutomatically()
        assertEquals(1, calls)

        now = 1_000_000L + AUTO_UPDATE_CHECK_INTERVAL_MS
        manager.checkAutomatically()
        assertEquals(2, calls)
    }

    @Test
    fun `failed automatic check is silent and throttled`() = runBlocking {
        var now = 5_000_000L
        var calls = 0
        val manager = manager(clock = { now }, fetchRelease = {
            calls++
            ReleaseFetchResult.Failure()
        })

        manager.checkAutomatically()

        val state = manager.state.value
        assertFalse(state.isChecking)
        assertFalse(state.showUpdateDialog)
        assertNull(state.availableRelease)
        assertNull(state.lastOutcome)
        assertEquals(1, calls)

        now += 60_000L
        manager.checkAutomatically()
        assertEquals(1, calls)
    }

    @Test
    fun `throttle timestamp persists across manager instances`() = runBlocking {
        val store = InMemoryUpdateCheckStore()
        var now = 9_000_000L
        var calls = 0
        val first = manager(store = store, clock = { now }, fetchRelease = {
            calls++
            ReleaseFetchResult.Success(release)
        })
        first.checkAutomatically()

        val second = manager(store = store, clock = { now }, fetchRelease = {
            calls++
            ReleaseFetchResult.Success(release)
        })
        second.checkAutomatically()

        assertEquals(1, calls)
    }

    // ---- Later and manual rechecks ----

    @Test
    fun `Later hides dialog and manual recheck bypasses throttle and shows it again`() = runBlocking {
        var now = 2_000_000L
        var calls = 0
        val manager = manager(clock = { now }, fetchRelease = {
            calls++
            ReleaseFetchResult.Success(release)
        })

        manager.checkAutomatically()
        assertTrue(manager.state.value.showUpdateDialog)
        assertEquals(1, calls)

        manager.dismissUpdateDialog()
        val afterLater = manager.state.value
        assertFalse(afterLater.showUpdateDialog)
        assertEquals(release, afterLater.availableRelease)
        assertEquals(UpdateCheckOutcome.UpdateAvailable(release), afterLater.lastOutcome)
        val status = updateSettingsStatus(afterLater)
        assertTrue(status.text.contains("Update available"))
        assertFalse(status.isError)

        // Automatic check inside the throttle window neither fetches nor re-opens.
        now += 60_000L
        manager.checkAutomatically()
        assertEquals(1, calls)
        assertFalse(manager.state.value.showUpdateDialog)

        // Manual check always runs and re-shows the dialog.
        manager.checkManually()
        assertEquals(2, calls)
        assertTrue(manager.state.value.showUpdateDialog)
        assertEquals(release, manager.state.value.availableRelease)
    }

    @Test
    fun `manual network failure shows friendly error`() = runBlocking {
        val manager = manager(fetchRelease = { ReleaseFetchResult.Failure() })

        manager.checkManually()

        val state = manager.state.value
        assertFalse(state.isChecking)
        assertFalse(state.showUpdateDialog)
        assertNull(state.availableRelease)
        val outcome = state.lastOutcome
        assertTrue(outcome is UpdateCheckOutcome.Failed)
        assertEquals(UPDATE_CHECK_ERROR_MESSAGE, (outcome as UpdateCheckOutcome.Failed).message)
        val status = updateSettingsStatus(state)
        assertEquals(UPDATE_CHECK_ERROR_MESSAGE, status.text)
        assertTrue(status.isError)
    }

    @Test
    fun `manual check handles thrown fetch exception gracefully`() = runBlocking {
        val manager = manager(fetchRelease = {
            throw java.io.IOException("offline")
        })

        manager.checkManually()

        val outcome = manager.state.value.lastOutcome
        assertTrue(outcome is UpdateCheckOutcome.Failed)
        assertEquals(UPDATE_CHECK_ERROR_MESSAGE, (outcome as UpdateCheckOutcome.Failed).message)
    }

    @Test
    fun `manual check clears a stale update when metadata is no longer newer`() = runBlocking {
        var latestCode = 10
        val manager = manager(installedVersionCode = 9, fetchRelease = {
            ReleaseFetchResult.Success(release.copy(latestVersionCode = latestCode))
        })

        manager.checkManually()
        assertTrue(manager.state.value.showUpdateDialog)
        assertTrue(manager.state.value.availableRelease != null)

        latestCode = 9
        manager.checkManually()

        val state = manager.state.value
        assertFalse(state.showUpdateDialog)
        assertNull(state.availableRelease)
        assertEquals(UpdateCheckOutcome.UpToDate, state.lastOutcome)
    }

    @Test
    fun `checking state guards against overlapping checks`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val manager = manager(fetchRelease = {
            calls++
            gate.await()
            ReleaseFetchResult.Success(release)
        })

        val job = launch { manager.checkManually() }
        while (!manager.state.value.isChecking) yield()

        assertTrue(manager.state.value.isChecking)
        assertEquals("Checking for updates…", updateSettingsStatus(manager.state.value).text)

        // Checks requested while one is in flight are ignored.
        manager.checkManually()
        manager.checkAutomatically()
        assertEquals(1, calls)

        gate.complete(Unit)
        job.join()

        assertEquals(1, calls)
        assertFalse(manager.state.value.isChecking)
        assertTrue(manager.state.value.showUpdateDialog)
    }

    @Test
    fun `settings status reflects idle and initial state`() {
        val idle = updateSettingsStatus(AppUpdateState())
        assertTrue(idle.text.contains("Check"))
        assertFalse(idle.isError)
    }
}
