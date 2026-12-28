package com.tickip.switchyard

/** Opaque, one-use GET evidence from the owning WebView; never an intent or page-supplied token. */
class ObservedHttpGet internal constructor(val url: String)

/**
 * DownloadListener omits the method, body and request ID. Keep only one bounded
 * main-frame navigation attempt for this WebView, require both an exact expected
 * GET and an actual observed GET request, and fail closed on ambiguity.
 * Main-frame request observation can run on a WebView worker thread.
 */
internal class DownloadMethodEvidence(private val now: () -> Long) {
    private data class Attempt(val url: String, val expires: Long, var observed: Boolean = false)
    private var attempt: Attempt? = null
    private var claimed: ObservedHttpGet? = null

    @Synchronized
    fun invalidate() {
        attempt = null
        claimed = null
    }

    @Synchronized
    fun expect(url: String, method: String) {
        invalidate()
        // Do not canonicalize two different callback URLs into the same evidence.
        if (method == "GET" && '#' !in url && url.length <= 8192 && SharedLink.url(url) != null)
            attempt = Attempt(url, now() + TTL_MS)
    }

    @Synchronized
    fun observe(url: String, method: String) {
        val current = attempt ?: return
        // Duplicate, changed or non-GET main-frame requests are ambiguous; a
        // later GET cannot rehabilitate the old candidate.
        if (current.observed || claimed != null || method != "GET" || current.url != url || now() >= current.expires)
            invalidate()
        else current.observed = true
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

    @Synchronized
    fun claim(url: String): ObservedHttpGet? {
        val current = attempt ?: return null
        if (!current.observed || current.url != url || claimed != null || now() >= current.expires) {
            invalidate()
            return null
        }
        return ObservedHttpGet(url).also { claimed = it }
    }

    @Synchronized
    fun current(proof: ObservedHttpGet): Boolean {
        expire()
        val candidate = attempt
        return candidate != null && claimed === proof && candidate.url == proof.url && now() < candidate.expires
    }

    @Synchronized
    fun take(proof: ObservedHttpGet): Boolean {
        if (!current(proof)) return false
        invalidate()
        return true
    }

    companion object {
        const val TTL_MS = 60_000L
    }
}
