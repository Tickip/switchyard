package com.tickip.switchyard

import java.net.IDN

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
    private val nameOrNumber = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)*\.?""")
    private val ipv6 = Regex("""\[[0-9a-f:.]+]""")

    private fun defaultPort(scheme: String) = if (scheme == "https") 443 else 80

    /** Null when [url] is not a well-formed http or https address. */
    fun parse(url: String?): Parts? {
        val m = shape.find(url ?: return null) ?: return null
        val scheme = m.groupValues[1].lowercase()
        val authority = m.groupValues[2]
        val hostPort = authority.substringAfterLast('@')
        val hostEnd = if (hostPort.startsWith("[")) hostPort.indexOf(']') + 1 else hostPort.indexOf(':').let { if (it < 0) hostPort.length else it }
        val host = hostPort.substring(0, hostEnd).lowercase()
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
    fun normalize(input: String): String? {
        var s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        // Most home devices offer nothing but http; on the internet it has to be asked for.
        if (!s.contains("://")) s = (if (PrivateHost.isIn("http://$s")) "http://" else "https://") + s
        val p = parse(s) ?: return null
        if (p.hasUser) return null
        val host = when {
            p.host.startsWith("[") -> p.host.takeIf { ipv6.matches(it) }
            else -> try { IDN.toASCII(p.host).lowercase() } catch (_: Exception) { null }?.takeIf { nameOrNumber.matches(it) }
        } ?: return null
        return p.copy(host = host).base + p.path +
            (p.query?.let { "?$it" } ?: "") + (p.fragment?.let { "#$it" } ?: "")
    }

    /** The optional login page: blank is none, "/login" is on the site itself, and it must be on the same origin. */
    fun loginPage(input: String, siteUrl: String): LoginPage {
        val s = input.trim()
        if (s.isEmpty()) return LoginPage.Ok(null)
        val site = parse(siteUrl) ?: return LoginPage.Invalid
        val full = if (s.startsWith("/")) site.base + s else if ("://" in s) s else site.scheme + "://" + s
        val url = normalize(full) ?: return LoginPage.Invalid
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
