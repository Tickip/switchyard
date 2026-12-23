package com.tickip.switchyard

import java.security.MessageDigest
import java.util.Base64

data class Login(val user: String, val password: String)

/** Exactly what a pop-up login belongs to. A login is only ever used for an equal scope. */
data class LoginScope(val host: String, val port: Int, val realm: String) {
    /** A storage key; the realm is the site's own text, so it is encoded. */
    fun encode(): String = "$host|$port|" + Base64.getUrlEncoder().withoutPadding().encodeToString(realm.toByteArray())

    /** True for a site on this host and port. */
    fun isFor(siteUrl: String): Boolean = Address.parse(siteUrl).let { it != null && it.host == host && it.port == port }

    companion object {
        fun decode(key: String): LoginScope? {
            val parts = key.split('|')
            val port = parts.getOrNull(1)?.toIntOrNull()
            if (parts.size != 3 || port == null) return null
            val realm = try { String(Base64.getUrlDecoder().decode(parts[2])) } catch (_: IllegalArgumentException) { return null }
            return LoginScope(parts[0], port, realm)
        }
    }
}

object PopupRule {
    enum class Action { USE_SAVED, ASK, REFUSE }

    /**
     * [firstTry] is Android's word that nothing was refused for this request yet, and [ready]
     * that there is a login which may go out without asking ([LoginsInUse.maySend]).
     * [cancelled]: the user said no on this page, so don't keep asking.
     */
    fun decide(firstTry: Boolean, ready: Boolean, cancelled: Boolean): Action = when {
        firstTry && ready -> Action.USE_SAVED
        cancelled -> Action.REFUSE
        else -> Action.ASK
    }
}

/** What happened with pop-up logins since the app started; gone when it is closed. Any thread. */
class LoginsInUse {
    private val logins = mutableMapOf<LoginScope, Login>()
    private val approved = mutableSetOf<LoginScope>()
    private val refused = mutableSetOf<LoginScope>()

    @Synchronized fun login(scope: LoginScope): Login? = logins[scope]

    /** The user tapped "Log in" with [login]. [secure]: the site is on https. */
    @Synchronized
    fun use(scope: LoginScope, login: Login, secure: Boolean) {
        logins[scope] = login
        refused -= scope
        if (secure) approved -= scope else approved += scope
    }

    /** The site turned the login down: it isn't sent again until the user logs in anew. */
    @Synchronized fun refuse(scope: LoginScope) { refused += scope }

    @Synchronized fun wasRefused(scope: LoginScope) = scope in refused

    /**
     * Whether a login may go out without a box. Nothing proves who answers at an http address,
     * nor can the app see in what form Android would send the login, so there the user has to
     * have said yes since the app started.
     */
    @Synchronized fun maySend(scope: LoginScope, secure: Boolean) = scope !in refused && (secure || scope in approved)

    @Synchronized fun any(which: (LoginScope) -> Boolean) = logins.keys.any(which)

    @Synchronized
    fun forget(which: (LoginScope) -> Boolean) {
        logins.keys.removeAll { which(it) }
        approved.removeAll { which(it) }
        refused.removeAll { which(it) }
    }
}

/** What one username and password box is for: a host, and the exact scope when the port is certain. */
data class LoginKey(val host: String, val scope: LoginScope?)

/**
 * The requests of one site that wait for a username and password. A page often sends several
 * at once; those with the same key share one box and one answer. After "Cancel" the key stays
 * refused until a new page starts, so a page that keeps asking doesn't bring the box back.
 */
class LoginQueue<T> {
    private class Waiting<T>(val key: LoginKey, val wasWrong: Boolean, val item: T)

    private val waiting = mutableListOf<Waiting<T>>()
    private val cancelled = mutableSetOf<LoginKey>()

    fun add(key: LoginKey, wasWrong: Boolean, item: T) { waiting += Waiting(key, wasWrong, item) }

    /** The next box to show, and whether an earlier login was turned down; null when nobody waits. */
    fun next(): Pair<LoginKey, Boolean>? = waiting.firstOrNull()?.let { first ->
        first.key to waiting.any { it.key == first.key && it.wasWrong }
    }

    /** Takes out everyone waiting for [key], for one answer to all. */
    fun answer(key: LoginKey): List<T> =
        waiting.filter { it.key == key }.also { waiting.removeAll(it) }.map { it.item }

    fun cancel(key: LoginKey): List<T> {
        cancelled += key
        return answer(key)
    }

    fun isCancelled(key: LoginKey) = key in cancelled

    /** A new page may ask again. */
    fun newPage() = cancelled.clear()

    /** Takes out everyone. */
    fun clear(): List<T> = waiting.map { it.item }.also { waiting.clear() }
}

/** Basic and Digest logins for the app's own downloads (pages themselves are handled by Android). */
object HttpAuth {
    data class Challenge(val scheme: String, val params: Map<String, String>) {
        val realm: String get() = params["realm"].orEmpty()
    }

    private val token = Regex("""[A-Za-z0-9!#$%&'*+.^_`|~-]+""")

    /** Reads WWW-Authenticate headers; one header may hold several challenges. */
    fun parse(headers: List<String>): List<Challenge> = headers.flatMap { parseOne(it) }

    private fun parseOne(header: String): List<Challenge> {
        val found = mutableListOf<Pair<String, MutableMap<String, String>>>()
        var i = 0
        while (i < header.length) {
            if (header[i] == ',' || header[i].isWhitespace()) { i++; continue }
            val word = token.matchAt(header, i)?.value ?: break
            i += word.length
            var next = i
            while (next < header.length && header[next].isWhitespace()) next++
            if (next < header.length && header[next] == '=' && found.isNotEmpty()) {
                i = next + 1
                while (i < header.length && header[i].isWhitespace()) i++
                val value = StringBuilder()
                if (i < header.length && header[i] == '"') {
                    i++
                    while (i < header.length && header[i] != '"') {
                        if (header[i] == '\\' && i + 1 < header.length) i++
                        value.append(header[i++])
                    }
                    i++
                } else {
                    while (i < header.length && header[i] != ',' && !header[i].isWhitespace()) value.append(header[i++])
                }
                found.last().second.putIfAbsent(word.lowercase(), value.toString())
            } else {
                found += word.lowercase() to mutableMapOf()
            }
        }
        return found.map { Challenge(it.first, it.second) }
    }

    /** The strongest challenge the app can answer: Digest, then Basic. */
    fun pick(challenges: List<Challenge>): Challenge? =
        challenges.firstOrNull { it.scheme == "digest" && digestName(it) != null && qopOk(it) }
            ?: challenges.firstOrNull { it.scheme == "basic" }

    /** Whether a 401 answer is one Android shows a pop-up login for. */
    fun offersPopup(headers: Map<String, String>?): Boolean =
        parse(headers.orEmpty().filterKeys { it.equals("WWW-Authenticate", true) }.values.toList())
            .any { it.scheme == "basic" || it.scheme == "digest" }

    /** The Authorization header answering [challenge]. [uri] is the path and query being asked for. */
    fun answer(challenge: Challenge, login: Login, method: String, uri: String, cnonce: String): String {
        if (challenge.scheme == "basic") {
            return "Basic " + Base64.getEncoder().encodeToString("${login.user}:${login.password}".toByteArray())
        }
        val p = challenge.params
        val name = digestName(challenge)!!
        fun h(s: String) = MessageDigest.getInstance(name).digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        val nonce = p["nonce"].orEmpty()
        var ha1 = h("${login.user}:${challenge.realm}:${login.password}")
        if (p["algorithm"].orEmpty().endsWith("-sess", true)) ha1 = h("$ha1:$nonce:$cnonce")
        val ha2 = h("$method:$uri")
        val nc = "00000001"
        val withQop = p["qop"] != null
        val response = if (withQop) h("$ha1:$nonce:$nc:$cnonce:auth:$ha2") else h("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=${quote(login.user)}, realm=${quote(challenge.realm)}, nonce=${quote(nonce)}")
            append(", uri=${quote(uri)}, response=\"$response\"")
            p["algorithm"]?.let { append(", algorithm=$it") }
            p["opaque"]?.let { append(", opaque=${quote(it)}") }
            if (withQop) append(", qop=auth, nc=$nc")
            if (withQop || p["algorithm"].orEmpty().endsWith("-sess", true)) append(", cnonce=${quote(cnonce)}")
        }
    }

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun digestName(c: Challenge): String? = when (c.params["algorithm"].orEmpty().uppercase()) {
        "", "MD5", "MD5-SESS" -> "MD5"
        "SHA-256", "SHA-256-SESS" -> "SHA-256"
        else -> null
    }

    private fun qopOk(c: Challenge) = c.params["qop"]?.split(',')?.any { it.trim().equals("auth", true) } ?: true
}
