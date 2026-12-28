package com.tickip.switchyard


/**
 * Reading and tidying web addresses. Plain functions, tested on the JVM.
 *
 * java.net.URI is not used: it refuses addresses that browsers accept (a "|" in
 * a query, a "_" in a host name), and those would then look like foreign links.
 */
object Address {
    /** An http or https address, taken apart. [query] and [fragment] are without their "?" and "#". */
    data class Parts(
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String,
        val query: String?,
        val fragment: String?,
        val hasUser: Boolean,
    ) {
        val origin: String get() = "$scheme://$host:$port"

        /** The address as people write it: the port only when it is not the usual one. */
        val base: String get() = "$scheme://$host" + if (port == defaultPort(scheme)) "" else ":$port"
    }

    /** What the "Login page address" field turned into. */
    sealed class LoginPage {
        data class Ok(val url: String?) : LoginPage()
        object Invalid : LoginPage()
        object OtherSite : LoginPage()
    }

    // Browsers read "\" as "/", so it ends the host part too.
    private val shape = Regex("""^(https?)://([^/?#\\]*)([^?#]*)(?:\?([^#]*))?(?:#(.*))?$""", RegexOption.IGNORE_CASE)
    private val ipv6 = Regex("""\[[0-9a-f:.]+]""")

    private fun defaultPort(scheme: String) = if (scheme == "https") 443 else 80

    /** Null when [url] is not a well-formed http or https address. */
    fun parse(url: String?): Parts? = parseWritten(url)?.let { it.copy(host = it.host.lowercase()) }

    // Keep the spelling until IDNA; legacy origin keys intentionally retain their old spelling.
    private fun parseWritten(url: String?): Parts? {
        val m = shape.find(url ?: return null) ?: return null
        val scheme = m.groupValues[1].lowercase()
        val authority = m.groupValues[2]
        val hostPort = authority.substringAfterLast('@')
        val hostEnd = if (hostPort.startsWith("[")) hostPort.indexOf(']') + 1 else hostPort.indexOf(':').let { if (it < 0) hostPort.length else it }
        val host = hostPort.substring(0, hostEnd)
        if (host.isEmpty()) return null
        val rest = hostPort.substring(hostEnd)
        val port = when {
            rest.isEmpty() || rest == ":" -> defaultPort(scheme)
            !rest.startsWith(":") -> return null
            else -> rest.drop(1).takeIf { p -> p.all { it in '0'..'9' } }?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        }
        return Parts(
            scheme, host, port,
            path = m.groupValues[3].ifEmpty { "/" },
            query = m.groups[4]?.value,
            fragment = m.groups[5]?.value,
            hasUser = '@' in authority,
        )
    }

    /** scheme://host:port, which decides what belongs to a site. */
    fun origin(url: String?): String? = parse(url)?.origin

    fun sameOrigin(a: String?, b: String?): Boolean = origin(a).let { it != null && it == origin(b) }

    fun isHttps(url: String?): Boolean = parse(url)?.scheme == "https"

    /**
     * What was typed, as an address the app can open: "nas:8080" becomes "http://nas:8080/", and
     * "example.com" becomes "https://example.com/". Null when it cannot be one. A name and password
     * inside the address are refused, so they can never end up in an exported list.
     */
    fun normalize(input: String): String? = normalize(input, stored = false)

    /** Preserve the old on-disk identities, including aliases and invalid old literals, for review. */
    internal fun normalizeStored(input: String): String? = normalize(input, stored = true)

    private fun strictHost(host: String, guardAliases: Boolean = false): String? {
        if (host.startsWith("[")) return NumericHost.ipv6Canonical(host)
        val ascii = DomainName.ascii(host) ?: return null
        if (!NumericHost.endsInNumber(ascii)) return ascii
        val canonical = NumericHost.ipv4Canonical(ascii) ?: return null
        return canonical.takeIf { guardAliases || it == ascii }
    }

    /**
     * Strict network addresses must already have a browser-canonical authority.
     * Keep [origin] as the historical profile/credential key: don't silently
     * rekey saved entries when this check fails. Canonicalization only on new input.
     */
    fun safeNetworkUrl(url: String?): Boolean {
        if (url == null || url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
        val p = parseWritten(url) ?: return false
        return !p.hasUser && p.host.all { it.code < 128 } && strictHost(p.host) == p.host.lowercase()
    }

    /** Also protect the actual endpoint of a quarantined numeric/IPv6 alias. */
    internal fun protectedOrigins(url: String): Set<String> {
        val p = parse(url) ?: return emptySet()
        val canonical = strictHost(p.host, guardAliases = true)?.let { p.copy(host = it).origin }
        return listOfNotNull(p.origin, canonical).toSet()
    }

    private fun normalize(input: String, stored: Boolean): String? {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        if (stored) {
            // Exact pre-upgrade normalization used when the file was written.
            val legacy = if (s.contains("://")) s else (if (PrivateHost.isIn("http://$s")) "http://" else "https://") + s
            val p = parse(legacy) ?: return null
            if (p.hasUser) return null
            val host = if (p.host.startsWith("[")) p.host.takeIf { ipv6.matches(it) }
                else DomainName.legacyAscii(p.host)
            return host?.let { serialize(p.copy(host = it)) }
        }
        val explicit = s.contains("://")
        val written = parseWritten(if (explicit) s else "http://$s") ?: return null
        if (written.hasUser) return null
        val host = strictHost(written.host) ?: return null
        // Choose the default scheme only after the accepted host is established.
        val p = if (explicit || PrivateHost.isPrivate(host)) written
            else parseWritten("https://$s") ?: return null
        return serialize(p.copy(host = host))
    }

    private fun serialize(p: Parts) = p.base + p.path +
        (p.query?.let { "?$it" } ?: "") + (p.fragment?.let { "#$it" } ?: "")

    /** The optional login page: blank is none, "/login" is on the site itself, and it must be on the same origin. */
    fun loginPage(input: String, siteUrl: String): LoginPage = loginPage(input, siteUrl, stored = false)

    internal fun storedLoginPage(input: String, siteUrl: String): LoginPage = loginPage(input, siteUrl, stored = true)

    private fun loginPage(input: String, siteUrl: String, stored: Boolean): LoginPage {
        val s = input.trim()
        if (s.isEmpty()) return LoginPage.Ok(null)
        val site = parse(siteUrl) ?: return LoginPage.Invalid
        val full = if (s.startsWith("/")) site.base + s else if ("://" in s) s else site.scheme + "://" + s
        val url = (if (stored) normalizeStored(full) else normalize(full)) ?: return LoginPage.Invalid
        return if (sameOrigin(url, siteUrl)) LoginPage.Ok(url) else LoginPage.OtherSite
    }

    /** The short form for lists: no lone "/" at the end, and no "http://" where that is usual, at home. */
    fun display(url: String): String {
        val p = parse(url) ?: return url
        val scheme = if (p.scheme == "http" && PrivateHost.isIn(url)) "" else p.scheme + "://"
        val path = if (p.path == "/" && p.query == null && p.fragment == null) "" else url.substringAfter("://").let { it.substring(it.indexOf('/').coerceAtLeast(0)) }
        return scheme + p.base.substringAfter("://") + path
    }

    /** [url], with the "#" part of the first of [others] that is the same page and has one. Android leaves it out of errors. */
    fun withFragment(url: String, vararg others: String?): String =
        if ('#' in url) url else others.firstOrNull { it != null && '#' in it && samePage(it, url) } ?: url

    /** The same page, ignoring what follows "#". */
    fun samePage(a: String?, b: String?): Boolean =
        a != null && b != null && a.substringBefore('#') == b.substringBefore('#')
}
