package com.tickip.switchyard

import java.net.MalformedURLException
import java.net.URL
import java.net.URLDecoder

/* Names, checks and limits for downloads, as plain code without Android in it, so they can be tested on the JVM. */

object DownloadRules {
    /** Whole-number percent, or -1 when the total is unknown. */
    fun percent(done: Long, total: Long): Int =
        if (total <= 0) -1 else (done * 100 / total).coerceIn(0, 100).toInt()

    /**
     * Where a redirect leads. Null when that can't be read, or when the connection would go to
     * another host than the one [Address] sees, which is the one that gets checked.
     */
    fun redirect(from: String, location: String): String? {
        if (!Address.safeNetworkUrl(from) || location.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        val scheme = location.substringBefore(':', "").lowercase()
        // Check any explicitly supplied authority before Java URL parsing can
        // reinterpret it. Resolve a relative path only within the accepted subset.
        val absolute = when {
            location.startsWith("//") -> Address.parse(from)!!.scheme + ":" + location
            scheme == "http" || scheme == "https" -> location
            else -> null
        }
        if (absolute != null && !Address.safeNetworkUrl(absolute)) return null
        val to = try { URL(URL(from), location) } catch (_: MalformedURLException) { return null }
        return to.toString().takeIf { url -> Address.safeNetworkUrl(url) && Address.parse(url)?.host == to.host.lowercase() }
    }

    /** No URL normalization before cookies or credentials, even on a redirect or auth retry. */
    fun allowedHop(url: String, siteUrl: String, listed: Set<String>): Boolean =
        Address.safeNetworkUrl(siteUrl) && Address.safeNetworkUrl(url) &&
            !RequestRule.isBlocked(url, Address.origin(siteUrl), listed)

    private val extended = Regex("""filename\*\s*=\s*([\w-]+)'[^']*'([^;\s]+)""", RegexOption.IGNORE_CASE)
    private val quoted = Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
    private val bare = Regex("""filename\s*=\s*([^;"]+)""", RegexOption.IGNORE_CASE)

    /** The name to save under: what the site suggests, else the end of the address. [extension] is a guess from the type. */
    fun fileName(url: String, contentDisposition: String?, extension: String?): String {
        val cd = contentDisposition.orEmpty()
        val suggested = extended.find(cd)?.let { m ->
            try { URLDecoder.decode(m.groupValues[2].replace("+", "%2B"), m.groupValues[1]) } catch (_: Exception) { null }
        } ?: quoted.find(cd)?.groupValues?.get(1)?.replace(Regex("""\\(.)"""), "$1")
            ?: bare.find(cd)?.groupValues?.get(1)
        val fromUrl = {
            Address.parse(url)?.path?.trimEnd('/')?.substringAfterLast('/')?.let {
                try { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { it }
            }
        }
        val name = clean(suggested).ifEmpty { clean(fromUrl()) }.ifEmpty { "download" }
        return if ('.' !in name && !extension.isNullOrEmpty()) "$name.$extension" else name
    }

    /** Signs that turn the reading direction or start a line: with them a name can look like it ends differently. */
    private val disguise = Regex("[\\u061C\\u200E\\u200F\\u2028-\\u202E\\u2066-\\u2069]")

    /** No folders, no hidden files, nothing Android's storage refuses, no disguise, and not endlessly long. */
    private fun clean(name: String?): String {
        val s = name.orEmpty().replace(disguise, "_").substringAfterLast('/').substringAfterLast('\\')
            .map { if (it.isISOControl() || it in "\"*:<>?|") '_' else it }.joinToString("").trim().trimStart('.')
        if (s.length <= 120) return s
        val ext = s.substringAfterLast('.', "").takeIf { it.length in 1..10 }
        return if (ext == null) s.take(120) else s.take(119 - ext.length) + "." + ext
    }

    private val appTypes = setOf("application/vnd.android.package-archive", "application/xapk-package-archive")
    private val appEndings = setOf("apk", "apks", "apkm", "xapk")

    /** A file that can put an app on the phone. */
    fun isInstallable(name: String, type: String?): Boolean =
        type?.substringBefore(';')?.trim()?.lowercase() in appTypes ||
            name.trimEnd('.', ' ').substringAfterLast('.', "").lowercase() in appEndings

    /** Exact safe provider media type; never a wildcard or injected intent type. */
    fun safeCompletedMime(type: String): Boolean =
        type.length <= 127 && type.matches(Regex("[A-Za-z0-9!#&^_.+-]+/[A-Za-z0-9!#&^_.+-]+"))

    // Deliberately narrow viewer types. A syntactically valid MIME alone is
    // not a recognized file, and its exact saved extension must agree.
    private val viewerTypes = mapOf(
        "txt" to setOf("text/plain"),
        "csv" to setOf("text/csv", "text/plain"),
        "tsv" to setOf("text/tab-separated-values", "text/plain"),
        "json" to setOf("application/json"),
        "pdf" to setOf("application/pdf"),
        "png" to setOf("image/png"),
        "jpg" to setOf("image/jpeg"),
        "jpeg" to setOf("image/jpeg"),
        "gif" to setOf("image/gif"),
        "webp" to setOf("image/webp"),
        "bmp" to setOf("image/bmp", "image/x-ms-bmp"),
        "mp3" to setOf("audio/mpeg"),
        "wav" to setOf("audio/wav", "audio/x-wav"),
        "m4a" to setOf("audio/mp4", "audio/x-m4a"),
        "mp4" to setOf("video/mp4"),
        "webm" to setOf("video/webm"),
        "docx" to setOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        "xlsx" to setOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        "pptx" to setOf("application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    )

    /** Never invoke an installer or unknown viewer type from the generic Open action. */
    fun mayOpenCompleted(name: String, type: String): Boolean {
        if (!safeCompletedMime(type) || isInstallable(name, type)) return false
        val extension = name.trimEnd('.', ' ').substringAfterLast('.', "").lowercase()
        return type.lowercase() in viewerTypes[extension].orEmpty()
    }

    /** The type and size of the file in a data: address; the size is close, not exact. */
    fun dataType(dataUrl: String): String = dataUrl.substringBefore(',').drop("data:".length).substringBefore(';')

    fun dataSize(dataUrl: String): Long {
        val text = (dataUrl.length - dataUrl.indexOf(',') - 1).toLong()
        return if (dataUrl.substringBefore(',').endsWith(";base64", true)) text / 4 * 3 else text
    }

    /** A web page came back where something else was expected: most likely a login page. */
    fun isUnexpectedPage(expectedType: String?, gotType: String?, name: String): Boolean {
        fun html(t: String?) = t?.substringBefore(';')?.trim()?.lowercase() in setOf("text/html", "application/xhtml+xml")
        return html(gotType) && !html(expectedType) && !name.lowercase().let { it.endsWith(".html") || it.endsWith(".htm") }
    }
}

/** A file a page wants to save, and what to do about it. [size] is below 1 when not known. */
class FileOffer(
    val name: String,
    val type: String?,
    val size: Long,
    /** The address it comes from. */
    val from: String,
    /** Done at once, also when the user has yet to answer. */
    val prepare: () -> Unit = {},
    val start: () -> Unit,
    val drop: () -> Unit = {},
    /** Non-null only for the explicit picture action; names save versus save-and-share. */
    val pictureShare: Boolean? = null,
    val current: () -> Boolean = { true },
) {
    val installable = DownloadRules.isInstallable(name, type)
}

/**
 * Decides whether a site's download starts, or waits for the user's yes. A tap on the page is
 * good for one download shortly after it. Files that wait are asked about one at a time; a no
 * is for all of them, and for what follows until the page is tapped again. Main thread.
 */
class DownloadGate<T>(private val requireConfirmation: Boolean = false) {
    enum class Decision { START, ASK, BLOCK }

    private val waiting = ArrayDeque<T>()
    private var tapAt: Long? = null
    private var refused = false
    private var told = false

    fun onTap(now: Long) {
        tapAt = now
        refused = false
        told = false
    }

    /** Another page took its place: the tap wasn't on this one. */
    fun onNewPage() { tapAt = null }

    /** The user opened or reloaded the site from the app itself. Returns the files that no longer wait. */
    fun onAppLoad(): List<T> {
        tapAt = null
        refused = false
        told = false
        return clear()
    }

    /** [shown]: the site is on screen. After [Decision.ASK] the file waits for [answer]. */
    fun decide(file: T, installable: Boolean, shown: Boolean, now: Long, forceAsk: Boolean = false): Decision {
        val tapped = shown && tapAt?.let { now - it <= TAP_MS } == true
        if (tapped) tapAt = null
        return when {
            tapped && !installable && !requireConfirmation && !forceAsk -> Decision.START
            (refused && !tapped) || waiting.size >= MAX_WAITING -> Decision.BLOCK
            else -> Decision.ASK.also { waiting += file }
        }
    }

    /** The one to ask about now. */
    fun next(): T? = waiting.firstOrNull()

    /** Returns the files that no longer wait: [file] after a yes, all of them after a no. */
    /** Expiry or navigation removes just this old offer, never another one. */
    fun discard(file: T): Boolean = waiting.remove(file)

    /** A stale dialog cannot approve or reject another offer, even if it is still queued. */
    fun answerCurrent(file: T, yes: Boolean, current: (T) -> Boolean, drop: (T) -> Unit): List<T> {
        if (!current(file)) {
            if (discard(file)) drop(file)
            return emptyList()
        }
        return answer(file, yes)
    }

    fun answer(file: T, yes: Boolean): List<T> {
        if (file !in waiting) return emptyList()
        if (yes) return if (waiting.remove(file)) listOf(file) else emptyList()
        refused = true
        told = true
        return clear()
    }

    fun clear(): List<T> = waiting.toList().also { waiting.clear() }

    /** Whether to tell the user something was blocked: once until the next tap, and not right after a no. */
    fun tellBlocked(): Boolean = !told.also { told = true }

    companion object {
        const val TAP_MS = 10_000L
        const val MAX_WAITING = 5
    }
}

/** The downloads under way: a few at once, and the rest in line. Main thread. */
class DownloadLine<T> {
    private val running = mutableListOf<T>()
    private val waiting = ArrayDeque<T>()
    val all: List<T> get() = running + waiting

    /** False when the line is full. */
    fun add(item: T): Boolean = (waiting.size < MAX_WAITING).also { if (it) waiting += item }

    /** The next one to start now, if there is one and it may. */
    fun next(): T? = if (running.size >= MAX_RUNNING) null else waiting.removeFirstOrNull()?.also { running += it }

    fun done(item: T) { running -= item }

    /** Empties the line and returns those already running, for the caller to stop. */
    fun cancel(): List<T> {
        waiting.clear()
        return running.toList()
    }

    companion object {
        const val MAX_RUNNING = 3
        const val MAX_WAITING = 10
    }
}
