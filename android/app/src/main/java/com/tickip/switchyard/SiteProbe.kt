package com.tickip.switchyard

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

/** A remembered login. [version] changes whenever it is typed anew; [refused]: a page was turned down with it. */
class SavedLogin(val login: Login, val version: String, val refused: Boolean = false)

/** What came out of trying one site. [printer] is null when it wasn't asked, or didn't answer. */
class Probe(val seen: Seen, val printer: PrinterAnswer? = null)

sealed class PrinterAnswer {
    /** [fileName] is null when it wasn't asked for. */
    data class Status(val status: PrinterStatus, val fileName: String?) : PrinterAnswer()
    object NoLogin : PrinterAnswer()
    /** This login was turned down, now or earlier. */
    data class Refused(val version: String) : PrinterAnswer()
    /** It answered, but not as PrusaLink does. */
    object NotPrinter : PrinterAnswer()
}

/**
 * The requests of the background check: plain ones, without a WebView. They carry no cookies
 * and follow no redirects. A login goes only to the site's own origin, only when it asks for
 * Digest (PrusaLink's way), and so never as readable text: the phone may be on another
 * network, with something else at the same address.
 */
class SiteProbe(
    private val userAgent: String,
    /** The remembered login for exactly this scope. */
    private val login: (LoginScope) -> SavedLogin?,
    private val timeoutMs: Int = 8_000,
    private val totalMs: Long = 40_000,
    private val identifiedSites: Set<String> = emptySet(),
) {
    /** A printer to ask: the login it turned down before, and the job whose file name is known. */
    class PrinterJob(val refused: String?, val namedJob: Long?)

    private class Answer(val code: Int, val headers: Map<String?, List<String>>, val body: String?)

    /** Tries all of [sites] (id to address); each gets an answer within [totalMs] or counts as silent. */
    fun all(sites: Map<String, String>, printers: Map<String, PrinterJob> = emptyMap()): Map<String, Probe> =
        each(sites) { id, url -> one(url, printers[id], id in identifiedSites) }.mapValues { it.value ?: Probe(Seen(Life.SILENT, null)) }

    /** Asks each site (id to alerts address and key) for its own alerts; null for no answer. */
    fun feeds(sites: Map<String, Pair<String, String>>): Map<String, FeedAnswer?> = each(sites) { id, (url, key) -> feed(url, key, id in identifiedSites) }

    /** Several at a time; null for the ones that take too long. */
    private fun <A, B> each(sites: Map<String, A>, work: (String, A) -> B?): Map<String, B?> {
        if (sites.isEmpty()) return emptyMap()
        val pool = Executors.newFixedThreadPool(THREADS) { Thread(it, "check").apply { isDaemon = true } }
        try {
            // In groups, so that the time one waits for its turn isn't held against it.
            return sites.entries.chunked(THREADS).flatMap { group ->
                val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalMs)
                group.map { (id, about) -> id to pool.submit(Callable { work(id, about) }) }.map { (id, future) ->
                    id to try {
                        future.get(end - System.nanoTime(), TimeUnit.NANOSECONDS)
                    } catch (_: TimeoutException) {
                        null
                    } catch (_: ExecutionException) {
                        null
                    }
                }
            }.toMap()
        } finally {
            pool.shutdownNow()
        }
    }

    /** The site's own alerts. No other trouble than the four answers it can give means anything. */
    fun feed(url: String, key: String, identify: Boolean = false): FeedAnswer? {
        if (!Address.safeNetworkUrl(url) || AddressReviews.blocksOrigin(Address.origin(url))) return null
        return try {
            val answer = get(url.substringBefore('#'), null, key, identify = identify)
            when (answer.code) {
                200 -> answer.body?.let { Feed.read(it) } ?: FeedAnswer.NotFeed
                401 -> FeedAnswer.KeyRefused
                404 -> FeedAnswer.NotSetUp
                503 -> FeedAnswer.NoReading
                else -> FeedAnswer.NotFeed
            }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null // Not passed on: its message could hold the key.
        }
    }

    fun one(url: String, printer: PrinterJob?, identify: Boolean = false): Probe {
        if (!Address.safeNetworkUrl(url) || AddressReviews.blocksOrigin(Address.origin(url))) return Probe(Seen(Life.SILENT, null))
        val at = Address.parse(url) ?: return Probe(Seen(Life.SILENT, null))
        val kind = kindOf(at.host)
        return try {
            if (printer == null) {
                get(url.substringBefore('#'), null, wantBody = false, identify = identify)
                Probe(Seen(Life.ANSWERS, kind))
            } else {
                Probe(Seen(Life.ANSWERS, kind), askPrinter(at, printer, identify))
            }
        } catch (_: SSLException) {
            Probe(Seen(Life.UNSURE, kind))
        } catch (_: IOException) {
            Probe(Seen(Life.SILENT, kind))
        } catch (_: RuntimeException) {
            Probe(Seen(Life.SILENT, kind)) // An answer too odd for Android to read.
        }
    }

    private fun kindOf(host: String): NetKind? = try {
        // At home as soon as one of its addresses is.
        InetAddress.getAllByName(host.removeSurrounding("[", "]")).map { NetKind.of(it) }.minOrNull()
    } catch (_: IOException) {
        null
    }

    private fun askPrinter(at: Address.Parts, printer: PrinterJob, identify: Boolean): PrinterAnswer {
        /** The body if there is one, and what it means if that is no use. */
        fun ask(path: String): Pair<String?, PrinterAnswer> {
            val url = at.base + path
            val first = get(url, null, identify = identify)
            if (first.code != 401) return first.body to PrinterAnswer.NotPrinter
            val challenge = HttpAuth.pick(HttpAuth.parse(first.headers.filterKeys { it.equals("WWW-Authenticate", true) }.values.flatten()))
            if (challenge?.scheme != "digest") return null to PrinterAnswer.NotPrinter
            val saved = login(LoginScope(at.host, at.port, challenge.realm)) ?: return null to PrinterAnswer.NoLogin
            // Each try with a bad password could lock the account, so there is only ever one.
            if (saved.refused || saved.version == printer.refused) return null to PrinterAnswer.Refused(saved.version)
            val cnonce = UUID.randomUUID().toString().replace("-", "")
            val second = get(url, HttpAuth.answer(challenge, saved.login, "GET", path, cnonce), identify = identify)
            return second.body to if (second.code == 401 || second.code == 403) PrinterAnswer.Refused(saved.version) else PrinterAnswer.NotPrinter
        }

        val (body, problem) = ask(STATUS)
        val status = body?.let { PrinterStatus.parse(it) } ?: return problem
        // The name is a nicety: it is asked for once per print, and does without on any trouble.
        val name = if (status.job == null || status.job == printer.namedJob) null else try {
            ask(JOB).first?.let { PrinterStatus.fileName(it) }.orEmpty()
        } catch (_: IOException) {
            null
        }
        return PrinterAnswer.Status(status, name)
    }

    /** One request. The body is there only for a 200, when wanted, and when it isn't far too long. */
    private fun get(url: String, authorization: String?, alertsKey: String? = null, wantBody: Boolean = true, identify: Boolean = false): Answer {
        if (!Address.safeNetworkUrl(url) || AddressReviews.blocksOrigin(Address.origin(url))) throw IOException("unsafe address")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.useCaches = false
            if (identify) conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("Connection", "close")
            authorization?.let { conn.setRequestProperty("Authorization", it) }
            alertsKey?.let { conn.setRequestProperty("X-Alerts-Key", it) }
            val code = conn.responseCode
            if (code < 100) throw IOException("not HTTP")
            return Answer(code, conn.headerFields, if (wantBody && code == 200) read(conn) else null)
        } finally {
            conn.disconnect()
        }
    }

    private fun read(conn: HttpURLConnection): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        conn.inputStream.use { input ->
            while (true) {
                if (Thread.currentThread().isInterrupted) throw IOException("took too long")
                val n = input.read(buffer)
                if (n < 0) return String(out.toByteArray(), Charsets.UTF_8)
                out.write(buffer, 0, n)
                if (out.size() > MAX_BYTES) return null
            }
        }
    }

    companion object {
        const val STATUS = "/api/v1/status"
        const val JOB = "/api/v1/job"
        const val MAX_BYTES = 64 * 1024
        private const val THREADS = 6
    }
}
