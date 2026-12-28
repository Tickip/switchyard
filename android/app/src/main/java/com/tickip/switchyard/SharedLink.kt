package com.tickip.switchyard

import java.net.URI
import java.util.UUID

/** A share is one explicit web URL, not an instruction, a search, or text to extract links from. */
data class SharedLink(val url: String, val site: Site?) {
    /** A confirmation is about the particular site the dialog named, not a changed list. */
    fun stillMatches(sites: List<Site>): Boolean = Route.owner(url, sites) == site

    companion object {
        private const val MAX_LENGTH = 8192
        private val scheme = Regex("^https?://", RegexOption.IGNORE_CASE)
        private val numericEnding = Regex("^(?:[0-9]+|0x[0-9a-f]*)$", RegexOption.IGNORE_CASE)
        private val ipv4 = Regex("^(?:[0-9]+\\.){3}[0-9]+$")
        private val invalidEscape = Regex("%(?![0-9a-fA-F]{2})")

        fun url(text: String?): String? {
            if (text == null || text.length > MAX_LENGTH || text.any {
                    it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
                }) return null
            val raw = text.trim()
            if (!scheme.containsMatchIn(raw) || invalidEscape.containsMatchIn(raw)) return null
            val parts = Address.parse(raw) ?: return null
            // Avoid rewriting a shared Unicode authority to another name (including Java IDN
            // differences with WebView), or accepting browser-only abbreviated/hex/octal IPs.
            if (parts.hasUser || parts.host.any { it.code > 127 }) return null
            // A browser resolves literal and percent-encoded dot steps before routing.
            // Don't let "/admin/../" select a saved /admin site on its unprocessed path.
            if (parts.path.split('/').any { step ->
                    step.replace(Regex("%2e", RegexOption.IGNORE_CASE), ".") in listOf(".", "..")
                }) return null
            if (parts.host.startsWith("[")) {
                if (runCatching { URI(parts.base).host }.getOrNull() == null) return null
            } else if (numericEnding.matches(parts.host.trimEnd('.').substringAfterLast('.'))) {
                if (!ipv4.matches(parts.host) || parts.host.split('.').any { p ->
                        p.toIntOrNull()?.let { it !in 0..255 || it.toString() != p } != false
                    }) return null
            }
            val normalized = Address.normalize(raw) ?: return null
            return normalized.takeIf { Address.origin(it) == parts.origin }
        }

        /** Android can mirror EXTRA_TEXT into one ClipData item; conflicting/multiple data is refused. */
        fun fromPayload(text: String?, clips: List<String?>?, hasOtherData: Boolean, sites: List<Site>): SharedLink? {
            if (hasOtherData || clips != null && (clips.size != 1 || clips.single() != text)) return null
            val url = url(text) ?: return null
            return SharedLink(url, Route.owner(url, sites))
        }
    }
}

/**
 * Bridge from the confirmation screen to the exported MainActivity, in memory only.
 * The confirmation creates a random, single-use token, never an externally supplied address.
 * If the app dies, the approval dies too. A stale approval cannot be replayed.
 */
class ShareApprovals(private val now: () -> Long, private val token: () -> String = { UUID.randomUUID().toString() }) {
    private data class Pending(val token: String, val link: SharedLink, val expires: Long)
    private var pending: Pending? = null

    @Synchronized
    fun approve(link: SharedLink): String? {
        if (link.site == null || SharedLink.url(link.url) != link.url) return null
        val value = token()
        pending = Pending(value, link, now() + 30_000)
        return value
    }

    @Synchronized
    fun take(value: String?, sites: List<Site>): SharedLink? {
        val entry = pending ?: return null
        if (now() >= entry.expires) {
            pending = null
            return null
        }
        if (value != entry.token) return null
        pending = null
        return entry.link.takeIf { it.stillMatches(sites) }
    }
}
