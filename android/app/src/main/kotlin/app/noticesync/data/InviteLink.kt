package app.noticesync.data

import java.net.URI
import java.util.Locale

/**
 * A NoticeSync group invite code. Links are shareable HTTPS URLs whose code
 * travels in the fragment (`https://<host>/join#<code>`), so embedded browsers
 * and scanners can open the landing page without putting the capability in
 * HTTP request logs. The custom `noticesync://join/<code>` fallback is accepted
 * for the landing page's explicit app handoff and for adb/debug testing.
 */
data class InviteLink(val code: String) {

    fun url(baseUrl: String = DEFAULT_BASE_URL): String? = buildUrl(baseUrl, code)

    companion object {
        const val DEFAULT_BASE_URL = "https://noticesync.animetoonsekai.workers.dev"

        private val CODE_PATTERN = Regex("^[a-f0-9]{32}$")

        /** Canonical lowercase 32-hex invite code, or null when malformed. */
        fun normalizeCode(raw: String?): String? {
            val clean = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return clean.takeIf { CODE_PATTERN.matches(it) }
        }

        /**
         * Builds the canonical HTTPS invite URL. Refuses non-HTTPS or malformed
         * base URLs so a QR code can never silently encode an insecure link.
         */
        fun buildUrl(baseUrl: String, rawCode: String?): String? {
            val code = normalizeCode(rawCode) ?: return null
            val base = baseUrl.trim().trimEnd('/')
            if (base.isEmpty()) return null
            val uri = runCatching { URI(base) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            if (uri.host.isNullOrBlank()) return null
            if (uri.rawUserInfo != null) return null
            if (!uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) return null
            val path = uri.rawPath.orEmpty()
            if (path.isNotEmpty() && path != "/") return null
            return "$base/join#$code"
        }

        /**
         * Parses an HTTPS invite URL or the custom-scheme fallback. When
         * [expectedHost] is supplied, HTTPS links on other hosts are rejected.
         */
        fun parse(raw: String?, expectedHost: String? = null): InviteLink? {
            val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            return when (uri.scheme?.lowercase(Locale.ROOT)) {
                "https" -> {
                    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
                    if (expectedHost != null && !host.equals(expectedHost, ignoreCase = true)) {
                        return null
                    }
                    if (uri.rawUserInfo != null || !uri.rawQuery.isNullOrEmpty()) return null
                    val path = uri.rawPath.orEmpty()
                    if (path != "/join" && path != "/join/") return null
                    normalizeCode(uri.rawFragment)?.let { InviteLink(it) }
                }
                "noticesync" -> {
                    if (!uri.host.equals("join", ignoreCase = true)) return null
                    if (uri.rawQuery != null || uri.rawUserInfo != null) return null
                    val path = uri.path.orEmpty().trim('/')
                    val candidate = when {
                        path.contains('/') -> return null
                        path.isNotEmpty() -> path
                        !uri.rawFragment.isNullOrEmpty() -> uri.rawFragment
                        else -> return null
                    }
                    normalizeCode(candidate)?.let { InviteLink(it) }
                }
                else -> null
            }
        }
    }
}
