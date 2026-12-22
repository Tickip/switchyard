package com.tickip.switchyard

import com.tickip.switchyard.SiteProbe.PrinterJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** The requests, against a small fake printer on this computer. */
class SiteProbeTest {
    private class Fake(val answer: (path: String, headers: Map<String, String>) -> String) {
        val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${socket.localPort}/"
        val requests: MutableList<Pair<String, Map<String, String>>> = Collections.synchronizedList(mutableListOf())

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = try { socket.accept() } catch (_: Exception) { break }
                    thread(isDaemon = true) {
                        try {
                            client.use {
                                val lines = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile { l -> l.isNotEmpty() }.toList()
                                val path = lines.first().split(' ')[1]
                                val headers = lines.drop(1).associate { l -> l.substringBefore(':').lowercase() to l.substringAfter(':').trim() }
                                requests += path to headers
                                it.getOutputStream().apply { write(answer(path, headers).toByteArray()); flush() }
                            }
                        } catch (_: Exception) {
                            // The app hung up.
                        }
                    }
                }
            }
        }
    }

    private val fakes = mutableListOf<Fake>()
    private fun fake(answer: (String, Map<String, String>) -> String) = Fake(answer).also { fakes += it }
    @After fun close() = fakes.forEach { it.socket.close() }

    private fun ok(body: String) = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
    private fun code(n: Int, vararg headers: String) = "HTTP/1.1 $n X\r\n${headers.joinToString("") { "$it\r\n" }}Content-Length: 0\r\nConnection: close\r\n\r\n"

    private val status = """{"job":{"id":7,"progress":12.0},"printer":{"state":"PRINTING"}}"""
    private val job = """{"file":{"display_name":"benchy.gcode"},"id":7}"""
    private val right = Login("maker", "pass \"word\"")

    /** A printer as PrusaLink guards it: Digest without qop. */
    private fun printer(answers: (String) -> String = { if (it == SiteProbe.JOB) ok(job) else ok(status) }) = fake { path, headers ->
        val auth = headers["authorization"]
        val nonce = "00ab"
        val challenge = HttpAuth.Challenge("digest", mapOf("realm" to "Printer API", "nonce" to nonce))
        if (auth == HttpAuth.answer(challenge, right, "GET", path, "")) answers(path)
        else code(401, "WWW-Authenticate: Digest realm=\"Printer API\", nonce=\"$nonce\", stale=\"false\"")
    }

    private val asked = Collections.synchronizedList(mutableListOf<LoginScope>())
    private fun probe(login: Login? = right, version: String = "v1", refused: Boolean = false, timeoutMs: Int = 2000, totalMs: Long = 10_000) =
        SiteProbe("Test", { asked += it; login?.let { l -> SavedLogin(l, version, refused) } }, timeoutMs, totalMs)

    private fun fresh() = PrinterJob(null, null)

    @Test fun anyAnswerIsAlive() {
        for (n in listOf(200, 204, 302, 401, 403, 404, 500, 503)) {
            val f = fake { _, _ -> code(n, "Location: http://192.0.2.1/", "WWW-Authenticate: Basic realm=\"x\"", "Set-Cookie: a=b") }
            assertEquals("$n", Life.ANSWERS, probe().one(f.url + "start?x=1#part", null).seen.life)
            // One plain request: no redirect followed, no login, no cookie, no "#".
            assertEquals(listOf("/start?x=1"), f.requests.map { it.first })
            assertFalse(f.requests.any { "authorization" in it.second || "cookie" in it.second })
        }
        assertTrue(asked.isEmpty())
    }

    @Test fun noAnswerIsSilent() {
        val closed = fake { _, _ -> "" }.also { it.socket.close() }
        assertEquals(Seen(Life.SILENT, NetKind.HOME), probe().one(closed.url, null).seen)
        assertEquals(Life.SILENT, probe().one(fake { _, _ -> "" }.url, null).seen.life)
        assertEquals(Life.SILENT, probe(timeoutMs = 200).one(fake { _, _ -> Thread.sleep(1500); "" }.url, null).seen.life)
        assertEquals(Life.SILENT, probe().one("nonsense", null).seen.life)
        // Plain text where https was expected.
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { plain ->
            thread(isDaemon = true) { plain.accept().use { it.getOutputStream().write("hello there\r\n".toByteArray()); it.getInputStream().read() } }
            assertEquals(Life.UNSURE, probe().one("https://127.0.0.1:${plain.localPort}/", null).seen.life)
        }
    }

    @Test fun readsAPrinterWithItsLogin() {
        val f = printer()
        val answer = probe().one(f.url + "some/page", fresh())
        assertEquals(Life.ANSWERS, answer.seen.life)
        assertEquals(PrinterAnswer.Status(PrinterStatus(PrinterState.PRINTING, 7, 12), "benchy.gcode"), answer.printer)
        assertEquals(setOf(LoginScope("127.0.0.1", f.socket.localPort, "Printer API")), asked.toSet())
        // The name isn't asked for again, nor without a job.
        f.requests.clear()
        assertNull((probe().one(f.url, PrinterJob(null, 7)).printer as PrinterAnswer.Status).fileName)
        assertEquals(setOf(SiteProbe.STATUS), f.requests.map { it.first }.toSet())
    }

    @Test fun troubleWithTheNameIsNoTrouble() {
        for (bad in listOf(code(204), code(404), ok("<html>"), "")) {
            val f = printer { if (it == SiteProbe.JOB) bad else ok(status) }
            val answer = probe().one(f.url, fresh())
            assertEquals(PrinterState.PRINTING, (answer.printer as PrinterAnswer.Status).status.state)
        }
    }

    @Test fun aRefusedLoginIsTriedOnce() {
        val f = printer()
        val wrong = Login("maker", "wrong")
        assertEquals(PrinterAnswer.Refused("v1"), probe(wrong).one(f.url, fresh()).printer)
        assertEquals(1, f.requests.count { "authorization" in it.second })
        // From then on it is held back, here or when a page was turned down with it.
        f.requests.clear()
        assertEquals(PrinterAnswer.Refused("v1"), probe(wrong).one(f.url, PrinterJob("v1", null)).printer)
        assertEquals(PrinterAnswer.Refused("v1"), probe(wrong, refused = true).one(f.url, fresh()).printer)
        assertEquals(0, f.requests.count { "authorization" in it.second })
        // A login typed anew gets its chance.
        assertTrue(probe(right, "v2").one(f.url, PrinterJob("v1", null)).printer is PrinterAnswer.Status)
    }

    @Test fun withoutALoginNothingIsSent() {
        val f = printer()
        assertEquals(PrinterAnswer.NoLogin, probe(login = null).one(f.url, fresh()).printer)
        assertEquals(1, f.requests.size)
    }

    @Test fun neverSendsAReadableLoginOrFollowsARedirect() {
        val basic = fake { _, _ -> code(401, "WWW-Authenticate: Basic realm=\"Printer API\"") }
        assertEquals(PrinterAnswer.NotPrinter, probe().one(basic.url, fresh()).printer)
        assertEquals(1, basic.requests.size)
        val other = printer()
        val redirect = fake { path, _ -> code(302, "Location: ${other.url.dropLast(1)}$path") }
        assertEquals(PrinterAnswer.NotPrinter, probe().one(redirect.url, fresh()).printer)
        assertTrue(other.requests.isEmpty())
        assertTrue(asked.isEmpty())
    }

    @Test fun malformedAndHugeAnswers() {
        for (body in listOf("", "<html></html>", "[1,2]", "{\"printer\":", "[".repeat(50_000))) {
            val answer = probe().one(printer { ok(body) }.url, fresh())
            assertEquals(Life.ANSWERS, answer.seen.life)
            assertEquals(PrinterAnswer.NotPrinter, answer.printer)
        }
        val huge = "{\"pad\":\"" + "x".repeat(5_000_000) + "\",\"printer\":{\"state\":\"FINISHED\"}}"
        assertEquals(PrinterAnswer.NotPrinter, probe().one(printer { ok(huge) }.url, fresh()).printer)
        // Not even HTTP, or cut off halfway: no conclusion about a print.
        assertNull(probe().one(fake { _, _ -> "!!!!!!!!!!!!\r\n\r\n" }.url, fresh()).printer.takeIf { it is PrinterAnswer.Status })
        assertFalse(probe().one(printer { ok(status).dropLast(9) }.url, fresh()).printer is PrinterAnswer.Status)
    }

    @Test fun oneSlowSiteDoesNotHoldUpTheRest() {
        val fine = fake { _, _ -> code(200) }
        val slow = fake { _, _ -> Thread.sleep(8000); code(200) }
        val start = System.nanoTime()
        val found = probe(timeoutMs = 20_000, totalMs = 1000).all(mapOf("slow" to slow.url, "a" to fine.url, "b" to fine.url))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5000)
        assertEquals(listOf(Life.SILENT, Life.ANSWERS, Life.ANSWERS), listOf("slow", "a", "b").map { found[it]!!.seen.life })
    }

    @Test fun manySitesAllGetAnAnswer() {
        val f = fake { _, _ -> code(200) }
        val found = probe().all((1..20).associate { "$it" to f.url })
        assertEquals(20, found.size)
        assertTrue(found.values.all { it.seen.life == Life.ANSWERS && it.printer == null })
    }
}
