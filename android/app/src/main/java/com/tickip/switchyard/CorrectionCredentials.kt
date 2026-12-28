package com.tickip.switchyard

import android.content.SharedPreferences

/** Scope only keys which could be reactivated by a reviewed address correction. */
internal object CorrectionCredentials {
    fun feedMatches(key: String, id: String): Boolean =
        id.isNotEmpty() && '|' !in id && key.startsWith("alerts|$id|")

    fun loginMatches(key: String, destination: Address.Parts): Boolean =
        LoginScope.decode(key)?.let { loginMatches(it, destination) } == true

    fun loginMatches(scope: LoginScope, destination: Address.Parts): Boolean =
        scope.host.all { it.code < 128 } && scope.host.equals(destination.host, ignoreCase = true) && scope.port == destination.port
}

/** Encrypted values only, restored at their identical AAD key on confirmed failure. */
internal interface CorrectionErase {
    fun clear(): Boolean
    fun restore(): Boolean
    fun clearMemory() = Unit
}

internal class PrefsCorrectionErase private constructor(
    private val prefs: SharedPreferences,
    private val matches: (String) -> Boolean,
    private val saved: Map<String, String>,
    private val forgetMemory: () -> Unit,
) : CorrectionErase {
    private fun current(): Map<String, String>? = snapshot(prefs, matches)

    override fun clear(): Boolean {
        // Never erase a concurrently changed/unreviewed credential.
        if (current() != saved) return false
        val edit = prefs.edit()
        saved.keys.forEach { edit.remove(it) }
        return edit.commit() && current()?.isEmpty() == true
    }

    override fun restore(): Boolean {
        val remaining = current() ?: return false
        if (remaining.any { (key, value) -> saved[key] != value }) return false
        val edit = prefs.edit()
        saved.forEach { (key, ciphertext) -> edit.putString(key, ciphertext) }
        return edit.commit() && current() == saved
    }

    override fun clearMemory() = forgetMemory()

    companion object {
        private fun snapshot(prefs: SharedPreferences, matches: (String) -> Boolean): Map<String, String>? {
            val found = mutableMapOf<String, String>()
            for ((key, value) in prefs.all) {
                if (matches(key)) found[key] = value as? String ?: return null
            }
            return found
        }

        fun prepare(prefs: SharedPreferences, matches: (String) -> Boolean, forgetMemory: () -> Unit = {}): PrefsCorrectionErase? =
            snapshot(prefs, matches)?.let { PrefsCorrectionErase(prefs, matches, it, forgetMemory) }
    }
}

/** Both erasures must durably succeed before publishing any corrected identity. */
internal class CorrectionErases(private val scopes: List<CorrectionErase>) {
    enum class Result { CLEARED, FAILED, UNCERTAIN }
    private val attempted = mutableListOf<CorrectionErase>()

    fun clear(): Result {
        for (scope in scopes) {
            attempted += scope
            if (!attempt(scope::clear)) return if (restore()) Result.FAILED else Result.UNCERTAIN
        }
        for (scope in attempted) {
            if (!attempt { scope.clearMemory(); true }) return if (restore()) Result.FAILED else Result.UNCERTAIN
        }
        return Result.CLEARED
    }

    /** Restore only exact encrypted snapshots after a confirmed failed identity write. */
    fun restore(): Boolean {
        var ok = true
        for (scope in attempted.asReversed()) if (!attempt(scope::restore)) ok = false
        return ok
    }

    private fun attempt(operation: () -> Boolean) = try { operation() } catch (_: Exception) { false }
}


/**
 * A reviewed correction already erased its exact stale destination grants.
 * Do not fall through to normal list maintenance, which can clear the global
 * WebView auth database and remove unrelated malformed/orphan credentials.
 */
internal data class PostCorrectionCleanup(val normalMaintenance: Boolean, val retireProfile: String?) {
    companion object {
        fun plan(oldCorrected: Site?, persisted: List<Site>): PostCorrectionCleanup {
            if (oldCorrected == null) return PostCorrectionCleanup(true, null)
            val oldStorage = oldCorrected.storage.takeIf { name ->
                name.isNotEmpty() && persisted.none { it.storage == name }
            }
            return PostCorrectionCleanup(false, oldStorage)
        }
    }
}
