package com.tickip.switchyard

import android.content.Context
import android.webkit.WebViewDatabase
import org.json.JSONException
import org.json.JSONObject

/**
 * Logins typed into pop-up login boxes. Remembered ones are encrypted with a key that
 * never leaves the phone's keystore, and tied to their [LoginScope]: the scope is part of
 * the encryption, so a stored login can't be moved to another address. Callers only ask for
 * scopes on the site's own host and port ([LoginOwner]), so no site gets another one's
 * login. Main thread, except [find], [toSend] and [findRemembered].
 */
class LoginStore(context: Context) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("logins", Context.MODE_PRIVATE)

    /** The login for [scope]: the one used since the app started, else the remembered one. */
    fun find(scope: LoginScope): Login? = inUse.login(scope) ?: remembered(scope)

    /** The same, when it may go out without asking; see [LoginsInUse.maySend]. */
    fun toSend(scope: LoginScope, secure: Boolean): Login? = if (inUse.maySend(scope, secure)) find(scope) else null

    /** For checks in the background: only what was remembered on purpose, never what was typed for now. */
    fun findRemembered(scope: LoginScope): SavedLogin? =
        remembered(scope)?.let { SavedLogin(it, sp.getString(scope.encode(), "").orEmpty().takeLast(24), wasRefused(scope)) }

    fun hasRemembered(siteUrl: String) = sp.all.keys.any { k -> LoginScope.decode(k)?.isFor(siteUrl) == true }

    fun isRemembered(scope: LoginScope) = sp.contains(scope.encode())

    /** Keeps [login] while the app runs, and on the phone when [remember]; otherwise an older remembered one goes. */
    fun save(scope: LoginScope, login: Login, remember: Boolean, secure: Boolean): Boolean {
        inUse.use(scope, login, secure)
        val key = scope.encode()
        if (!remember) {
            sp.edit().remove(key).apply()
            return true
        }
        val text = JSONObject().put("u", login.user).put("p", login.password).toString()
        val sealed = Vault.seal(key, text)
        sp.edit().apply { if (sealed != null) putString(key, sealed) else remove(key) }.apply()
        return sealed != null
    }

    /** The user lets [login], as it was saved, go to an http site. What is stored stays as it is. */
    fun approve(scope: LoginScope, login: Login) = inUse.use(scope, login, secure = false)

    fun markRefused(scope: LoginScope) = inUse.refuse(scope)

    fun wasRefused(scope: LoginScope) = inUse.wasRefused(scope)

    fun hasAny(which: (LoginScope) -> Boolean = { true }) =
        sp.all.keys.any { k -> LoginScope.decode(k)?.let(which) == true } || inUse.any(which)

    fun forget(which: (LoginScope) -> Boolean = { true }) {
        val edit = sp.edit()
        sp.all.keys.filter { k -> LoginScope.decode(k).let { it == null || which(it) } }.forEach { edit.remove(it) }
        edit.apply()
        inUse.forget(which)
        WebViewDatabase.getInstance(app).clearHttpAuthUsernamePassword()
    }

    /** Destination has no other saved host/port owner; erase only its exact app-owned credentials. */
    internal fun prepareDestinationCorrection(destination: Address.Parts): CorrectionErase? =
        PrefsCorrectionErase.prepare(sp, { CorrectionCredentials.loginMatches(it, destination) }) {
            inUse.forget { CorrectionCredentials.loginMatches(it, destination) }
        }

    private fun remembered(scope: LoginScope): Login? {
        val key = scope.encode()
        val text = sp.getString(key, null)?.let { Vault.open(key, it) } ?: return null // Unreadable: ask again.
        return try {
            JSONObject(text).run { Login(getString("u"), getString("p")) }
        } catch (_: JSONException) {
            null
        }
    }

    private companion object {
        // Shared by every screen of the running app.
        val inUse = LoginsInUse()
    }
}
