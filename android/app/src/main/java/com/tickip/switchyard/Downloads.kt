package com.tickip.switchyard

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import javax.net.ssl.SSLException

/**
 * Saves files to the phone's Downloads folder.
 *
 * The app fetches them itself instead of using Android's download manager, because that
 * one can't answer a pop-up login, doesn't trust certificates the user installed, and
 * would save a login page as if it were the file. The price: a download stops if Android
 * closes the app. Main thread, except where noted.
 */
object Downloads {
    interface Listener {
        /** [text] is null when nothing is downloading any more. */
        fun onDownloadProgress(text: String?)
        fun onDownloadResult(text: String, ok: Boolean, file: CompletedFile? = null)
    }

    /** A successful promotion may have no safe action if provider metadata could not be verified. */
    private data class Saved(val file: CompletedFile?)
    private data class ResultNotice(val text: String, val ok: Boolean, val file: CompletedFile?)

    private class Job(val name: String, val encodedSize: Int, val work: (Job) -> Saved,
                      val onSaved: ((CompletedFile) -> Unit)?) {
        val cancellation = DownloadCancellation()
        var percent = -1
        fun ensureActive() = cancellation.checkpoint()
    }

    /** The site a download belongs to, and all it may use. */
    private class Source(val site: Site, val cookies: CookieManager, val logins: LoginStore, val userAgent: String?) {
        val siteUrl: String get() = site.url
    }

    /** An outcome to tell the user about, as a string resource and what to fill in after the name. */
    private class Failure(val messageRes: Int, vararg val args: Any) : Exception()

    private const val CONNECT_MS = 15_000
    private const val READ_MS = 60_000
    private const val MAX_REDIRECTS = 10

    private val main = Handler(Looper.getMainLooper())
    private val line = DownloadLine<Job>()
    // A generated file retains its encoded text until the worker finishes. Keep
    // queued data bounded independently of the HTTP streaming queue.
    private var queuedEncoded = 0L
    private val unseen = ArrayDeque<ResultNotice>()
    @SuppressLint("StaticFieldLeak") // The application context, which lives as long as this does.
    private lateinit var app: Context

    var listener: Listener? = null
        set(value) {
            field = value
            if (value == null) return
            if (line.all.isNotEmpty()) report()
            unseen.forEach { value.onDownloadResult(it.text, it.ok, it.file) }
            unseen.clear()
        }

    /** A queued or running job can still hold a profile's cookies; main thread. */
    val hasActive: Boolean get() = line.all.isNotEmpty()

    fun cancelAll() {
        val before = line.all
        val running = line.cancel()
        queuedEncoded -= before.filter { it !in running }.sumOf { it.encodedSize.toLong() }
        running.forEach { it.cancellation.cancel() }
        report()
    }

    /** The name a file will be saved under. */
    fun nameFor(url: String, contentDisposition: String?, mimeType: String?): String =
        DownloadRules.fileName(url, contentDisposition, extension(mimeType))

    /** [site] is the one the page belongs to; only its cookies and its login are used. */
    fun start(context: Context, site: Site, url: String, name: String, userAgent: String?, mimeType: String?) {
        app = context.applicationContext
        val current = Prefs(context).site(site.id)
        if (!SiteStorage.sameRevision(current, site) || current?.externalBrowser == true || current?.addressInactive == true ||
            !DownloadRules.allowedHop(url, site.url, Prefs.listedOrigins)) {
            return tell(context.getString(R.string.download_other_site, name), ok = false)
        }
        // Only after validating the exact live site and HTTP(S) authority may
        // the app acquire its cookies or remembered login store.
        val logins = LoginStore(context)
        val from = Source(site, Profiles.cookies(site), logins, userAgent)
        run(context, name) { job -> fetch(job, url, from, mimeType) }
    }

    /** A native picture action uses the same queue, profile, auth and output path. */
    fun startPicture(context: Context, site: Site, picture: ContextTarget.Picture,
                     userAgent: String?, saved: (CompletedFile) -> Unit) {
        if (ContextTarget.picture(picture.url, site.url) != picture) return
        app = context.applicationContext
        val current = Prefs(context).site(site.id)
        val name = "picture." + picture.kind.extension
        if (!SiteStorage.sameRevision(current, site) || current?.externalBrowser == true ||
            current?.addressInactive == true || !DownloadRules.allowedHop(picture.url, site.url, Prefs.listedOrigins)) {
            return tell(context.getString(R.string.download_other_site, name), ok = false)
        }
        // The exact picture consent and same strict live-origin gate precede cookie acquisition.
        val from = Source(site, Profiles.cookies(site), LoginStore(context), userAgent)
        run(context, name, onSaved = { file ->
            if (file.mime.equals(picture.kind.mime, ignoreCase = true)) saved(file)
        }) { job -> fetch(job, picture.url, from, picture.kind.mime, picture.kind) }
    }

    /** Files the page made itself, handed over as a data: address. */
    fun saveDataUrl(context: Context, dataUrl: String, name: String) {
        run(context, name, dataUrl.length) { job ->
            val bytes = PageExport.decodeData(dataUrl) ?: throw Failure(R.string.download_failed)
            bytes.inputStream().use { write(job, it, bytes.size.toLong()) }
        }
    }

    // ── running one ──────────────────────────────────────────────────

    private fun run(context: Context, name: String, encodedSize: Int = 0,
                    onSaved: ((CompletedFile) -> Unit)? = null, work: (Job) -> Saved) {
        app = context.applicationContext
        if (queuedEncoded + encodedSize > PageExport.MAX_ENCODED || !line.add(Job(name, encodedSize, work, onSaved))) {
            return tell(app.getString(R.string.download_too_many, app.displayLabel(name)), ok = false)
        }
        queuedEncoded += encodedSize
        startNext()
        report()
    }

    private fun startNext() {
        val job = line.next() ?: return
        Thread {
            val result = try {
                job.ensureActive()
                val saved = job.work(job)
                job.ensureActive()
                Result.success(saved)
            } catch (e: Exception) { Result.failure(e) }
            main.post { finish(job, result) }
        }.apply { isDaemon = true; name = "download" }.start()
    }

    private fun finish(job: Job, result: Result<Saved>) {
        line.done(job)
        queuedEncoded -= job.encodedSize
        startNext()
        report()
        // A late cancel after promotion can leave the file in Android Downloads,
        // but never advertises or grants it to another app.
        if (job.cancellation.cancelled) return
        val failure = result.exceptionOrNull()
        val file = result.getOrNull()?.file
        val name = app.displayLabel(file?.name ?: job.name)
        val text = when (failure) {
            null -> app.getString(if (file == null) R.string.download_done_no_actions else R.string.download_done, name)
            is DownloadCancelled -> return
            is Failure -> app.getString(failure.messageRes, name, *failure.args)
            is SSLException -> app.getString(R.string.download_certificate, name)
            else -> app.getString(R.string.download_failed, name)
        }
        if (file != null) CompletedDownloads.remember(file)
        tell(text, failure == null, file)
        // The picture action already has its exact-context consent guard in MainActivity.
        if (file != null && !job.cancellation.cancelled) job.onSaved?.invoke(file)
    }

    private fun tell(text: String, ok: Boolean, file: CompletedFile? = null) {
        val l = listener
        if (l != null) l.onDownloadResult(text, ok, file) else {
            unseen.addLast(ResultNotice(text, ok, file))
            while (unseen.size > 20) unseen.removeFirst()
        }
    }

    private fun report() {
        val jobs = line.all
        val one = jobs.singleOrNull()
        listener?.onDownloadProgress(
            when {
                jobs.isEmpty() -> null
                one == null -> app.resources.getQuantityString(R.plurals.downloads_running, jobs.size, jobs.size)
                one.percent < 0 -> app.getString(R.string.download_running, app.displayLabel(one.name))
                else -> app.getString(R.string.download_running_percent, app.displayLabel(one.name), one.percent)
            },
        )
    }

    // ── on the download thread ───────────────────────────────────────

    /**
     * Follows redirects by hand: every step has to be one the site may load from, and only the
     * site's own address gets its login.
     */
    private fun fetch(job: Job, start: String, from: Source, expectedType: String?, picture: PictureKind? = null): Saved {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            job.ensureActive()
            if (picture != null && (SharedLink.url(url) == null || !Address.sameOrigin(url, from.siteUrl) ||
                    BrowserOpening.googleSignIn(url))) throw Failure(R.string.download_other_site)
            if (!allowedHop(url, from)) throw Failure(R.string.download_other_site)
            var conn = open(job, url, from, null)
            try {
                var code = responseCode(job, conn, url, from)
                if (code == 401) {
                    job.ensureActive()
                    val auth = authorization(conn, url, from) ?: throw Failure(R.string.download_login)
                    job.ensureActive()
                    conn.disconnect()
                    conn = open(job, url, from, auth)
                    code = responseCode(job, conn, url, from)
                }
                job.ensureActive()
                val next = conn.getHeaderField("Location")
                when {
                    code in 300..399 && next != null -> {
                        job.ensureActive()
                        url = DownloadRules.redirect(url, next) ?: throw Failure(R.string.download_failed)
                    }
                    code == 401 || code == 403 -> throw Failure(R.string.download_login)
                    code !in 200..299 -> throw Failure(R.string.download_refused, code)
                    DownloadRules.isUnexpectedPage(expectedType, conn.contentType, job.name) -> throw Failure(R.string.download_got_page)
                    else -> {
                        job.ensureActive()
                        if (picture == null) return conn.inputStream.use { write(job, it, conn.contentLengthLong) }
                        if (conn.contentType?.substringBefore(';')?.trim()?.lowercase() != picture.mime ||
                            conn.contentLengthLong > PictureKind.MAX_BYTES) throw Failure(R.string.picture_invalid)
                        return conn.inputStream.use { input ->
                            val stream = PushbackInputStream(input, 12)
                            val prefix = ByteArray(12)
                            var count = 0
                            while (count < prefix.size) {
                                job.ensureActive()
                                val n = stream.read(prefix, count, prefix.size - count)
                                job.ensureActive()
                                if (n <= 0) break
                                count += n
                            }
                            if (!picture.matches(prefix, count)) throw Failure(R.string.picture_invalid)
                            stream.unread(prefix, 0, count)
                            write(job, stream, conn.contentLengthLong, PictureKind.MAX_BYTES)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        throw Failure(R.string.download_failed)
    }

    private fun allowedHop(url: String, from: Source): Boolean {
        val current = Prefs(app).site(from.site.id)
        return SiteStorage.sameRevision(current, from.site) && current?.externalBrowser != true && current?.addressInactive != true &&
            DownloadRules.allowedHop(url, from.siteUrl, Prefs.listedOrigins)
    }

    /** responseCode connects lazily; never start another network hop after cancellation. */
    private fun responseCode(job: Job, conn: HttpURLConnection, url: String, from: Source): Int {
        job.ensureActive()
        if (!allowedHop(url, from)) throw Failure(R.string.download_other_site)
        val code = conn.responseCode
        job.ensureActive()
        return code
    }

    private fun open(job: Job, url: String, from: Source, authorization: String?): HttpURLConnection {
        job.ensureActive()
        if (!allowedHop(url, from)) throw Failure(R.string.download_other_site)
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_MS
            conn.readTimeout = READ_MS
            conn.useCaches = false
            // As it is: compressed answers would hide the size and could be cut short unnoticed.
            conn.setRequestProperty("Accept-Encoding", "identity")
            SiteIdentity.download(from.userAgent, BuildConfig.VERSION_NAME, from.site, url)?.let {
                conn.setRequestProperty("User-Agent", it)
            }
            job.ensureActive()
            if (!allowedHop(url, from)) throw Failure(R.string.download_other_site)
            if (RequestRule.mayCarryCookies(url, from.siteUrl)) {
                from.cookies.getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            }
            job.ensureActive()
            authorization?.let { conn.setRequestProperty("Authorization", it) }
            return conn
        } catch (error: Exception) {
            conn.disconnect()
            throw error
        }
    }

    /** The answer to a pop-up login, only at the site's own address, and only when a page there would get it without a box. */
    private fun authorization(conn: HttpURLConnection, url: String, from: Source): String? {
        if (!allowedHop(url, from) || !Address.sameOrigin(url, from.siteUrl)) return null
        val headers = conn.headerFields.filterKeys { it.equals("WWW-Authenticate", true) }.values.flatten()
        val challenge = HttpAuth.pick(HttpAuth.parse(headers)) ?: return null
        val at = Address.parse(url) ?: return null
        if (!Address.sameOrigin(url, from.siteUrl)) return null
        val login = from.logins.toSend(LoginScope(at.host, at.port, challenge.realm), Address.isHttps(url)) ?: return null
        val cnonce = UUID.randomUUID().toString().replace("-", "")
        return HttpAuth.answer(challenge, login, "GET", URL(url).file.ifEmpty { "/" }, cnonce)
    }

    /** Writes to Downloads; the file stays hidden until it is complete, and goes away if it never is. */
    private fun write(job: Job, input: InputStream, total: Long, maxBytes: Long = Long.MAX_VALUE): Saved {
        job.ensureActive()
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, job.name)
            // From the name, not the site: Android would add an ending to match a different type.
            put(MediaStore.Downloads.MIME_TYPE, typeOf(job.name))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        job.ensureActive()
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw Failure(R.string.download_storage)
        var complete = false
        try {
            job.ensureActive()
            var done = 0L
            var shown = -1
            (resolver.openOutputStream(uri) ?: throw Failure(R.string.download_storage)).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    job.ensureActive()
                    val n = input.read(buffer)
                    job.ensureActive()
                    if (n < 0) break
                    if (done > maxBytes - n) throw Failure(R.string.picture_invalid)
                    try { out.write(buffer, 0, n) } catch (_: IOException) { throw Failure(R.string.download_storage) }
                    done += n
                    val percent = DownloadRules.percent(done, total)
                    if (percent != shown) {
                        shown = percent
                        main.post { job.percent = percent; if (job in line.all) report() }
                    }
                }
            }
            job.ensureActive()
            if (total > 0 && done != total) throw Failure(R.string.download_failed)
            // Claim final visibility atomically against cancellation. A pending
            // row is deleted on cancellation before the claim; an already
            // claimed provider call can complete, never granting share permission.
            // The cancellation button does not wait on the provider.
            if (!job.cancellation.promote {
                    if (resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) != 1)
                        throw Failure(R.string.download_storage)
                    complete = true
                }) throw DownloadCancelled()
            job.ensureActive()
            // Use the actual provider-assigned display name/type (including collision suffix),
            // and only expose a verified, non-pending exact row. A missing lookup cannot
            // undo successful publication and is reported as saved without actions.
            val file = CompletedDownloads.read(resolver, uri, done)
            job.ensureActive()
            return Saved(file)
        } finally {
            if (!complete) resolver.delete(uri, null, null)
        }
    }

    private fun extension(mimeType: String?): String? =
        mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it != "application/octet-stream" }
            ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }

    private fun typeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}
