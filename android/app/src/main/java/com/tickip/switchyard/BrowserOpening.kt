package com.tickip.switchyard

/** Decisions for an external browser: no page-supplied redirect or session is ever forwarded. */
internal object BrowserOpening {
    data class Offer(val root: String, val saved: String?)

    /** Prefer the origin's home page. A path/query/fragment is separate and needs explicit consent. */
    fun offer(site: Site): Offer? {
        if (site.requiresAddressReview) return null
        val parts = Address.parse(site.url) ?: return null
        if (parts.hasUser) return null
        val root = SharedLink.url(parts.base + "/") ?: return null
        return Offer(root, SharedLink.url(site.url)?.takeIf { it != root })
    }

    /**
     * Only actual Google Accounts HTTPS endpoints with recognized sign-in paths.
     * This is not a generic classifier for all identity providers or passkeys.
     */
    fun googleSignIn(url: String): Boolean {
        // Query/fragment contents may be authorization secrets. Do not inspect
        // or preserve them, and don't let odd query syntax disable the notice.
        val endpoint = url.substringBefore('?').substringBefore('#')
        if (endpoint.length > 4096 || endpoint.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
        val parts = Address.parse(endpoint) ?: return false
        if (parts.scheme != "https" || parts.port != 443 || parts.host.removeSuffix(".") != "accounts.google.com") return false
        val prefixes = listOf("/o/oauth2", "/signin", "/v3/signin", "/ServiceLogin", "/AccountChooser", "/gsi")
        return prefixes.any { parts.path == it || parts.path.startsWith(it + "/") }
    }

    fun sameSelection(current: Site?, selected: Site): Boolean =
        current != null && current == selected
}
