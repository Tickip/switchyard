package com.tickip.switchyard

import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks for a newer build on the android-latest GitHub release.
 *
 * The parsing and comparison below are plain functions so they can be tested
 * on the JVM; [fetch] does the network call and must run off the main thread,
 * and [request] runs it on a background thread, one check at a time.
 */
object UpdateCheck {
    const val VERSION_URL = "https://github.com/Tickip/Switchyard/releases/download/android-latest/version.json"
    const val APK_URL = "https://github.com/Tickip/Switchyard/releases/download/android-latest/switchyard-android.apk"

    /** Automatic checks (at start and on return to the app) run at most this often. */
    const val INTERVAL_MS = 60L * 60 * 1000

    private const val TIMEOUT_MS = 5000
    private const val MAX_REDIRECTS = 5
    private const val MAX_BYTES = 16 * 1024

    data class Remote(val versionCode: Int, val versionName: String)

    /** Reads `{"versionCode": N, "versionName": "x.y.z"}`; null when either field is missing or malformed. */
    fun parse(json: String?): Remote? {
        if (json == null) return null
        val code = Regex(""""versionCode"\s*:\s*(\d{1,9})(?![\d.])""").find(json)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        val name = Regex(""""versionName"\s*:\s*"([^"\\]{1,40})"""").find(json)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        if (code <= 0) return null
        return Remote(code, name)
    }

    /**
     * True when it is time to ask again ([lastCheck] 0 = never; a clock that went backwards also counts).
     * A [manual] check (the "Check for updates" button) is always due.
     * With [automaticEnabled] off, no automatic check is ever due.
     */
    fun isDue(now: Long, lastCheck: Long, manual: Boolean = false, automaticEnabled: Boolean = true): Boolean =
        manual || (automaticEnabled && (lastCheck <= 0 || now < lastCheck || now - lastCheck >= INTERVAL_MS))

    /** Show the bar for [remoteCode] if it is newer than this build and newer than the one last dismissed. */
    fun shouldShow(remoteCode: Int, currentCode: Int, dismissedCode: Int): Boolean =
        remoteCode > currentCode && remoteCode > dismissedCode

    // ── one check at a time ─────────────────────────────────────────

    private val lock = Any()
    private var running = false
    private val waiting = mutableListOf<(Remote?) -> Unit>()

    /**
     * Fetch version.json on a background thread and call [done] on the main thread
     * with the result (null = the check failed). A check that is already running is
     * joined instead of starting a second one. The result is saved to [prefs] first.
     * A disabled or not-yet-due automatic request does nothing, including not moving
     * the last-check time. A check already in flight can finish.
     */
    fun request(prefs: Prefs, manual: Boolean = false, done: (Remote?) -> Unit) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (!isDue(now, prefs.lastUpdateCheck, manual, prefs.automaticUpdateChecks)) return
            prefs.lastUpdateCheck = now
            waiting += done
            if (running) return
            running = true
        }
        Thread {
            val remote = fetch()
            if (remote != null) {
                prefs.availableVersionCode = remote.versionCode
                prefs.availableVersionName = remote.versionName
            }
            val callbacks = synchronized(lock) {
                running = false
                waiting.toList().also { waiting.clear() }
            }
            Handler(Looper.getMainLooper()).post { callbacks.forEach { it(remote) } }
        }.apply { isDaemon = true; name = "update-check" }.start()
    }

    /** Downloads and parses version.json; null on any failure. Blocking. */
    fun fetch(): Remote? = try {
        val conn = open(VERSION_URL, TIMEOUT_MS)
        try {
            conn?.inputStream?.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > MAX_BYTES) return null
                }
                parse(String(buf.toByteArray(), Charsets.UTF_8))
            }
        } finally {
            conn?.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    /**
     * GET [start] with redirects followed by hand (GitHub sends release assets to
     * release-assets.githubusercontent.com), https only. Returns the connection once it
     * answers 200, for the caller to read and disconnect; null on any other answer.
     */
    fun open(start: String, readTimeoutMs: Int): HttpURLConnection? {
        var url = URL(start)
        if (url.protocol != "https") return null
        repeat(MAX_REDIRECTS + 1) {
            val conn = url.openConnection() as HttpURLConnection
            var keep = false
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = readTimeoutMs
                conn.useCaches = false
                conn.setRequestProperty("Accept", "application/json, application/octet-stream")
                conn.setRequestProperty("User-Agent", "SwitchyardApp/${BuildConfig.VERSION_NAME}")
                when (conn.responseCode) {
                    in 300..399 -> {
                        val next = conn.getHeaderField("Location") ?: return null
                        val resolved = URL(url, next)
                        if (resolved.protocol != "https") return null
                        url = resolved
                    }
                    200 -> { keep = true; return conn }
                    else -> return null
                }
            } finally {
                if (!keep) conn.disconnect()
            }
        }
        return null
    }
}
