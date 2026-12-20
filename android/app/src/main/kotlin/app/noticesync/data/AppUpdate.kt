package app.noticesync.data

import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/** Automatic checks on app open/resume run at most this often. */
const val AUTO_UPDATE_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

const val UPDATE_CHECK_ERROR_MESSAGE =
    "Couldn't check for updates. Check your connection and try again."

private const val OFFICIAL_RELEASE_PATH_PREFIX = "/MonkyeDLuffy/NoticeSync/releases/"

data class AppReleaseInfo(
    val latestVersionCode: Int,
    val versionName: String,
    val releaseNotes: List<String>,
    val releaseUrl: String,
    val assetUrl: String? = null,
) {
    /** Official APK asset when available, otherwise the official release page. */
    fun officialDownloadUrl(): String? {
        assetUrl?.takeIf(::isOfficialNoticeSyncReleaseUrl)?.let { return it }
        return releaseUrl.takeIf(::isOfficialNoticeSyncReleaseUrl)
    }
}

sealed interface ReleaseFetchResult {
    data class Success(val info: AppReleaseInfo) : ReleaseFetchResult
    data class Failure(
        val message: String = UPDATE_CHECK_ERROR_MESSAGE,
    ) : ReleaseFetchResult
}

sealed interface UpdateCheckOutcome {
    data object UpToDate : UpdateCheckOutcome
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckOutcome
    data class Failed(val message: String) : UpdateCheckOutcome
}

data class AppUpdateState(
    val isChecking: Boolean = false,
    val availableRelease: AppReleaseInfo? = null,
    val showUpdateDialog: Boolean = false,
    val lastOutcome: UpdateCheckOutcome? = null,
)

data class UpdateStatusText(
    val text: String,
    val isError: Boolean = false,
)

interface UpdateCheckStore {
    fun lastAttemptAtMillis(): Long
    fun setLastAttemptAtMillis(value: Long)
}

/** Simple in-memory store for tests and previews. */
class InMemoryUpdateCheckStore(private var value: Long = 0L) : UpdateCheckStore {
    override fun lastAttemptAtMillis(): Long = value
    override fun setLastAttemptAtMillis(value: Long) {
        this.value = value
    }
}

/** True only when the published version code is strictly newer than installed. */
fun isUpdateAvailable(installedVersionCode: Int, latestVersionCode: Int): Boolean =
    latestVersionCode > installedVersionCode

/**
 * Only official NoticeSync GitHub release URLs are accepted so update downloads
 * can never be redirected to an unofficial host.
 */
fun isOfficialNoticeSyncReleaseUrl(url: String): Boolean {
    if (url.isEmpty() || url != url.trim()) return false
    val uri = try {
        URI(url)
    } catch (_: Exception) {
        return false
    }
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host ?: return false
    if (!host.equals("github.com", ignoreCase = true)) return false
    if (uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val path = uri.path ?: return false
    if (!path.startsWith(OFFICIAL_RELEASE_PATH_PREFIX)) return false
    if (path.split('/').any { it == ".." || it == "." }) return false
    if (path.contains('\\')) return false
    return true
}

/** Parses and validates the public `GET /app-version` response body. */
fun parseAppReleaseInfo(json: String): AppReleaseInfo? {
    val root = try {
        JsonReader(json).readDocument() as? Map<*, *>
    } catch (_: Exception) {
        null
    } ?: return null

    val versionCode = (root["latestVersionCode"] as? Long) ?: return null
    if (versionCode <= 0L || versionCode > Int.MAX_VALUE) return null

    val versionName = (root["versionName"] as? String)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null

    val rawNotes = root["releaseNotes"] as? List<*> ?: return null
    if (rawNotes.isEmpty()) return null
    val releaseNotes = ArrayList<String>(rawNotes.size)
    for (item in rawNotes) {
        val note = (item as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        releaseNotes += note
    }

    val releaseUrl = (root["releaseUrl"] as? String)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null
    if (!isOfficialNoticeSyncReleaseUrl(releaseUrl)) return null

    val assetUrl = when (val rawAsset = root["assetUrl"]) {
        null -> null
        is String -> rawAsset.trim().takeIf { it.isNotEmpty() } ?: return null
        else -> return null
    }
    if (assetUrl != null && !isOfficialNoticeSyncReleaseUrl(assetUrl)) return null

    return AppReleaseInfo(
        latestVersionCode = versionCode.toInt(),
        versionName = versionName,
        releaseNotes = releaseNotes,
        releaseUrl = releaseUrl,
        assetUrl = assetUrl,
    )
}

/** Status line shown in Settings → Check for updates. */
fun updateSettingsStatus(state: AppUpdateState): UpdateStatusText {
    if (state.isChecking) return UpdateStatusText("Checking for updates…")
    when (val outcome = state.lastOutcome) {
        is UpdateCheckOutcome.Failed -> return UpdateStatusText(outcome.message, isError = true)
        is UpdateCheckOutcome.UpToDate -> return UpdateStatusText("You're up to date.")
        is UpdateCheckOutcome.UpdateAvailable -> {
            val versionName = state.availableRelease?.versionName ?: outcome.release.versionName
            return UpdateStatusText("Update available: $versionName")
        }
        null -> Unit
    }
    state.availableRelease?.let { return UpdateStatusText("Update available: ${it.versionName}") }
    return UpdateStatusText("Check for a newer NoticeSync release.")
}

/**
 * Coordinates throttled automatic checks, explicit manual checks, and dialog
 * visibility. Fetching is injected so behavior is testable without Android.
 */
class AppUpdateManager(
    private val installedVersionCode: Int,
    private val fetchRelease: suspend () -> ReleaseFetchResult,
    private val store: UpdateCheckStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private val checkMutex = Mutex()

    /** App open/resume check. Skips when a check is running or within the throttle. */
    suspend fun checkAutomatically() {
        if (!checkMutex.tryLock()) return
        try {
            val now = clock()
            val lastAttempt = store.lastAttemptAtMillis()
            if (lastAttempt > 0L &&
                now >= lastAttempt &&
                now - lastAttempt < AUTO_UPDATE_CHECK_INTERVAL_MS
            ) {
                return
            }
            runCheck(manual = false, now = now)
        } finally {
            checkMutex.unlock()
        }
    }

    /** Manual Settings check. Always bypasses the throttle. */
    suspend fun checkManually() {
        if (!checkMutex.tryLock()) return
        try {
            runCheck(manual = true, now = clock())
        } finally {
            checkMutex.unlock()
        }
    }

    /** "Later": hide the dialog but keep the known update for Settings. */
    fun dismissUpdateDialog() {
        _state.update { if (it.showUpdateDialog) it.copy(showUpdateDialog = false) else it }
    }

    private suspend fun runCheck(manual: Boolean, now: Long) {
        _state.update { it.copy(isChecking = true) }
        store.setLastAttemptAtMillis(now)
        val result = try {
            fetchRelease()
        } catch (e: CancellationException) {
            _state.update { it.copy(isChecking = false) }
            throw e
        } catch (_: Exception) {
            ReleaseFetchResult.Failure()
        }

        when (result) {
            is ReleaseFetchResult.Success -> {
                val release = result.info
                if (isUpdateAvailable(installedVersionCode, release.latestVersionCode)) {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableRelease = release,
                            showUpdateDialog = true,
                            lastOutcome = UpdateCheckOutcome.UpdateAvailable(release),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableRelease = null,
                            showUpdateDialog = false,
                            lastOutcome = UpdateCheckOutcome.UpToDate,
                        )
                    }
                }
            }
            is ReleaseFetchResult.Failure -> {
                val message = result.message.ifBlank { UPDATE_CHECK_ERROR_MESSAGE }
                _state.update {
                    if (manual) {
                        it.copy(
                            isChecking = false,
                            showUpdateDialog = false,
                            lastOutcome = UpdateCheckOutcome.Failed(message),
                        )
                    } else {
                        // Automatic failures stay silent and never interrupt the app.
                        it.copy(isChecking = false)
                    }
                }
            }
        }
    }
}

/** Small dependency-free JSON reader so parsing works in plain JVM unit tests. */
private class JsonReader(private val text: String) {
    private var index = 0

    fun readDocument(): Any? {
        val value = readValue(depth = 0)
        skipWhitespace()
        if (index != text.length) fail()
        return value
    }

    private fun readValue(depth: Int): Any? {
        if (depth > MAX_DEPTH) fail()
        skipWhitespace()
        val c = current()
        return when {
            c == '{' -> readObject(depth + 1)
            c == '[' -> readArray(depth + 1)
            c == '"' -> readString()
            c == 't' -> readLiteral("true", true)
            c == 'f' -> readLiteral("false", false)
            c == 'n' -> readLiteral("null", null)
            c == '-' || c in '0'..'9' -> readNumber()
            else -> fail()
        }
    }

    private fun readObject(depth: Int): Map<String, Any?> {
        index++ // '{'
        skipWhitespace()
        val result = LinkedHashMap<String, Any?>()
        if (current() == '}') {
            index++
            return result
        }
        while (true) {
            skipWhitespace()
            if (current() != '"') fail()
            val key = readString()
            skipWhitespace()
            if (current() != ':') fail()
            index++
            result[key] = readValue(depth)
            skipWhitespace()
            when (current()) {
                ',' -> index++
                '}' -> {
                    index++
                    return result
                }
                else -> fail()
            }
        }
    }

    private fun readArray(depth: Int): List<Any?> {
        index++ // '['
        skipWhitespace()
        val result = ArrayList<Any?>()
        if (current() == ']') {
            index++
            return result
        }
        while (true) {
            result += readValue(depth)
            skipWhitespace()
            when (current()) {
                ',' -> index++
                ']' -> {
                    index++
                    return result
                }
                else -> fail()
            }
        }
    }

    private fun readString(): String {
        if (current() != '"') fail()
        index++
        val out = StringBuilder()
        while (index < text.length) {
            val c = text[index++]
            when (c) {
                '"' -> return out.toString()
                '\\' -> {
                    if (index >= text.length) fail()
                    when (val escaped = text[index++]) {
                        '"', '\\', '/' -> out.append(escaped)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (index + 4 > text.length) fail()
                            val code = text.substring(index, index + 4).toIntOrNull(16) ?: fail()
                            out.append(code.toChar())
                            index += 4
                        }
                        else -> fail()
                    }
                }
                else -> {
                    if (c < ' ') fail()
                    out.append(c)
                }
            }
        }
        fail()
    }

    private fun readNumber(): Any {
        val start = index
        if (current() == '-') index++
        val first = current()
        when {
            first == '0' -> index++
            first in '1'..'9' -> {
                index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            else -> fail()
        }
        var floating = false
        if (index < text.length && text[index] == '.') {
            floating = true
            index++
            if (index >= text.length || text[index] !in '0'..'9') fail()
            while (index < text.length && text[index] in '0'..'9') index++
        }
        if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
            floating = true
            index++
            if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
            if (index >= text.length || text[index] !in '0'..'9') fail()
            while (index < text.length && text[index] in '0'..'9') index++
        }
        val raw = text.substring(start, index)
        return if (floating) {
            raw.toDoubleOrNull() ?: fail()
        } else {
            raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: fail()
        }
    }

    private fun readLiteral(literal: String, value: Any?): Any? {
        if (!text.startsWith(literal, index)) fail()
        index += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (index < text.length) {
            when (text[index]) {
                ' ', '\t', '\n', '\r' -> index++
                else -> return
            }
        }
    }

    private fun current(): Char = if (index < text.length) text[index] else fail()

    private fun fail(): Nothing = throw IllegalArgumentException("invalid JSON")

    private companion object {
        const val MAX_DEPTH = 32
    }
}
