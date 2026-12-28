package com.tickip.switchyard

import java.security.MessageDigest
import java.util.Base64

/** Opaque, one-use GET evidence from the owning WebView; never an intent or page-supplied token. */
class ObservedHttpGet internal constructor(val url: String)

/**
 * DownloadListener omits the method, body and request ID. Retain a bounded
 * lifetime history of exact URL fingerprints (not raw past addresses) so a
 * delayed request cannot borrow evidence from a later same-URL navigation.
 * Never evict ambiguity to regain authorization. A non-GET or overflow
 * disables HTTP replay for this WebView's lifetime. Actual request
 * observations can arrive on a WebView worker thread without an expectation
 * or from a subframe/resource. Only a main-frame observation can prove GET;
 * an observed subresource URL remains ambiguous for later download callbacks.
 */
internal class DownloadMethodEvidence(private val now: () -> Long) {
    private data class Seen(var observed: Boolean, var poisoned: Boolean)
    private data class Attempt(val url: String, val fingerprint: String, val expires: Long)
    private val history = HashMap<String, Seen>()
    private var disabled = false
    private var attempt: Attempt? = null
    private var claimed: ObservedHttpGet? = null

    @Synchronized
    fun invalidate() {
        attempt = null
        claimed = null
        // Do not clear past ambiguity: delayed DownloadListener callbacks
        // can arrive even after a navigation is superseded or expires.
    }

    private fun stop() {
        disabled = true
        invalidate()
        history.clear() // Never used again: all future attempts fail closed.
    }

    private fun fingerprint(url: String): String? {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
        if (url.length > 8192) {
            stop()
            return null
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8)),
        )
    }

    private fun add(key: String, seen: Seen): Boolean {
        if (history.size >= MAX_HISTORY) {
            stop()
            return false
        }
        history[key] = seen
        return true
    }

    @Synchronized
    fun expect(url: String, method: String) {
        invalidate()
        if (disabled) return
        if (method != "GET") {
            stop()
            return
        }
        val key = fingerprint(url) ?: return
        // Reuse, even after timeout or a completed page, is ambiguous: the
        // callback has no identifier to distinguish the earlier navigation.
        val earlier = history[key]
        if (earlier != null) {
            earlier.poisoned = true
            return
        }
        if (!add(key, Seen(observed = false, poisoned = false))) return
        // Do not canonicalize two different callback URLs into the same evidence.
        if ('#' !in url && SharedLink.url(url) != null)
            attempt = Attempt(url, key, now() + TTL_MS)
        else history[key]?.poisoned = true
    }

    @Synchronized
    fun observe(url: String, method: String, mainFrame: Boolean = true) {
        if (disabled) return
        // Even an unmatched POST may later redirect to an otherwise new URL.
        // Without a request ID, never permit replay in this renderer afterward.
        if (method != "GET") {
            stop()
            return
        }
        val key = fingerprint(url)
        if (key == null) {
            if (mainFrame) invalidate()
            return
        }
        val seen = history[key]
        // A subframe, image/XHR or other resource is never a repeatable
        // main-frame GET. Even a prior unrelated resource can later conflict
        // by exact URL, so remember it without evicting previous history.
        if (!mainFrame) {
            if (seen == null) add(key, Seen(observed = true, poisoned = true))
            else {
                seen.observed = true
                seen.poisoned = true
            }
            if (attempt?.fingerprint == key) invalidate()
            return
        }
        if (seen == null) {
            add(key, Seen(observed = true, poisoned = true))
            invalidate()
            return
        }
        val current = attempt
        if (seen.observed || seen.poisoned || claimed != null || current == null || current.fingerprint != key ||
            current.url != url || now() >= current.expires) {
            seen.observed = true
            seen.poisoned = true
            invalidate()
        } else seen.observed = true
    }

    /** A blocked/redirected request is not a repeatable initial GET. Remember its ambiguity. */
    @Synchronized
    fun reject(url: String, method: String, mainFrame: Boolean = true) {
        if (mainFrame) invalidate()
        if (disabled) return
        if (method != "GET") {
            stop()
            return
        }
        val key = fingerprint(url) ?: return
        if (attempt?.fingerprint == key) invalidate()
        val seen = history[key]
        if (seen == null) add(key, Seen(observed = true, poisoned = true))
        else {
            seen.observed = true
            seen.poisoned = true
        }
    }

    @Synchronized
    fun pageStarted(url: String?) {
        // Attachment callbacks may arrive around onPageStarted for this exact
        // URL. A different document is never proof of the same transfer.
        if (attempt?.url != url) invalidate()
    }

    @Synchronized
    fun pageFinished(url: String?) {
        // A finish callback for an earlier document must not erase a newer
        // attachment attempt. A matching committed page is not a download.
        if (attempt?.url == url) invalidate()
    }

    @Synchronized
    fun expire() {
        if (attempt?.let { now() >= it.expires } == true) invalidate()
    }

    /** Keep an in-flight, bounded request proof out of idle cache eviction. */
    @Synchronized
    fun hasPending(): Boolean {
        expire()
        return attempt != null
    }

    @Synchronized
    fun claim(url: String): ObservedHttpGet? {
        expire()
        val current = attempt ?: return null
        val seen = history[current.fingerprint]
        if (disabled || seen == null || !seen.observed || seen.poisoned || current.url != url || claimed != null) {
            invalidate()
            return null
        }
        return ObservedHttpGet(url).also { claimed = it }
    }

    @Synchronized
    fun current(proof: ObservedHttpGet): Boolean {
        expire()
        val candidate = attempt
        val seen = candidate?.let { history[it.fingerprint] }
        return !disabled && candidate != null && seen != null && seen.observed && !seen.poisoned &&
            claimed === proof && candidate.url == proof.url
    }

    @Synchronized
    fun take(proof: ObservedHttpGet): Boolean {
        if (!current(proof)) return false
        invalidate()
        return true
    }

    companion object {
        const val TTL_MS = 60_000L
        const val MAX_HISTORY = 2048
    }
}
