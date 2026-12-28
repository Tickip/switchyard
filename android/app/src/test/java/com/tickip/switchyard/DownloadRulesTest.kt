package com.tickip.switchyard

import com.tickip.switchyard.DownloadGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRulesTest {
    @Test fun storeBuildRequiresConsentEvenAfterTapAndForUnrecognisedTypes() {
        val gate = DownloadGate<String>(requireConfirmation = true)
        gate.onTap(100L)
        assertEquals(DownloadGate.Decision.ASK, gate.decide("file", installable = false, shown = true, now = 101L))
        assertEquals("file", gate.next())
        assertEquals(listOf("file"), gate.answer("file", true))
        gate.onTap(200L)
        assertEquals(DownloadGate.Decision.ASK, gate.decide("app", installable = true, shown = true, now = 201L))
        assertEquals(listOf("app"), gate.answer("app", false))
    }

    @Test fun staleDialogDeclineDoesNotClearAnotherOffer() {
        val gate = DownloadGate<String>()
        val dropped = mutableListOf<String>()
        assertEquals(Decision.ASK, gate.decide("stale", false, false, 0))
        assertEquals(Decision.ASK, gate.decide("new", false, false, 1))
        assertEquals(emptyList<String>(), gate.answerCurrent("stale", false, { it != "stale" }) { dropped += it })
        assertEquals(listOf("stale"), dropped)
        assertEquals("new", gate.next())
        assertEquals(listOf("new"), gate.answerCurrent("new", true, { true }) { dropped += it })
    }

    @Test fun progressPercent() {
        assertEquals(-1, DownloadRules.percent(10, -1))
        assertEquals(-1, DownloadRules.percent(10, 0))
        assertEquals(0, DownloadRules.percent(0, 200))
        assertEquals(45, DownloadRules.percent(90, 200))
        assertEquals(100, DownloadRules.percent(200, 200))
        assertEquals(100, DownloadRules.percent(300, 200))
    }

    private fun name(url: String, cd: String? = null, ext: String? = null) = DownloadRules.fileName(url, cd, ext)

    @Test fun namesFromTheSite() {
        val u = "http://192.0.2.10/get?id=1"
        assertEquals("part.abc", name(u, "attachment; filename=\"part.abc\""))
        assertEquals("part.abc", name(u, "attachment; filename=part.abc; size=4"))
        assertEquals("a b+é.csv", name(u, "attachment; filename=\"x.csv\"; filename*=UTF-8''a%20b+%C3%A9.csv"))
        assertEquals("a \"b\".txt".replace('"', '_'), name(u, "attachment; filename=\"a \\\"b\\\".txt\""))
    }

    @Test fun namesFromTheAddress() {
        assertEquals("my part.txt", name("http://192.0.2.10/files/my%20part.txt?x=1"))
        assertEquals("export.csv", name("http://192.0.2.10/export", ext = "csv"))
        assertEquals("download.csv", name("http://192.0.2.10/", ext = "csv"))
        assertEquals("download", name("", null, null))
    }

    @Test fun namesCannotLeaveTheFolder() {
        assertEquals("passwd", name("http://h/", "attachment; filename=\"../../etc/passwd\""))
        assertEquals("x.txt", name("http://h/a%2F..%2Fx.txt"))
        assertEquals("hidden", name("http://h/", "attachment; filename=\".hidden\""))
        assertEquals("evil.txt", name("http://h/", "attachment; filename=\"C:\\\\evil.txt\""))
        assertEquals(120, name("http://h/" + "a".repeat(500) + ".abc").length)
        assertTrue(name("http://h/" + "a".repeat(500) + ".abc").endsWith("a.abc"))
    }

    @Test fun noticesALoginPageInsteadOfAFile() {
        assertTrue(DownloadRules.isUnexpectedPage("text/csv", "text/html; charset=utf-8", "a.csv"))
        assertTrue(DownloadRules.isUnexpectedPage(null, "Text/HTML", "a.abc"))
        assertFalse(DownloadRules.isUnexpectedPage("text/csv", "text/csv", "a.csv"))
        assertFalse(DownloadRules.isUnexpectedPage("text/html", "text/html", "report"))
        assertFalse(DownloadRules.isUnexpectedPage("application/octet-stream", "text/html", "report.html"))
        assertFalse(DownloadRules.isUnexpectedPage("text/csv", null, "a.csv"))
    }

    /** Downloads are the app's own requests: every step, also after a redirect, is held to the rule for pages. */
    @Test fun aRedirectDoesNotGetAPublicSiteIntoThePrivateNetwork() {
        val from = "https://files.example.com/a/b"
        fun mayGo(location: String): Boolean =
            DownloadRules.redirect(from, location)?.let { !RequestRule.isBlocked(it, "https://example.com:443", emptySet()) } == true
        for (fine in listOf("/c", "c?x=1", "//cdn.example.com/c", "https://192.0.2.10/c", "http://example.com?@10.0.0.1/")) assertTrue(fine, mayGo(fine))
        val bad = listOf(
            "http://10.0.0.1/", "//10.0.0.1/", "http://router/", "http://nas.local/x", "http://localhost:8080/", "http://[::1]/", "http://2130706433/",
            "http://example.com@10.0.0.1/", "http://example.com\\@10.0.0.1/", "file:///sdcard/x", "ftp://example.com/x", "nonsense://x",
        )
        for (url in bad) assertFalse(url, mayGo(url))
        assertEquals("https://files.example.com/a/c", DownloadRules.redirect(from, "c"))
        // A site at home may still send a download on to another device there.
        assertFalse(RequestRule.isBlocked("http://10.0.0.1/", "http://10.0.0.2:80", emptySet()))
    }

    @Test fun everyDownloadHopRequiresLiteralCanonicalHttpAuthority() {
        val own = "https://example.com/"
        val local = "http://localhost:8080/"
        assertTrue(DownloadRules.allowedHop("https://example.com/file", own, emptySet()))
        assertTrue(DownloadRules.allowedHop("https://cdn.example.com/file", own, emptySet()))
        for (unsafe in listOf("ftp://example.com/file", "file:///private", "data:text/plain,x",
            "http://127.1/file", "http://[0:0:0:0:0:0:0:1]/file", "http://%65xample.com/file",
            "https://user@example.com/file", "https://\u212a.example/file")) {
            assertFalse(unsafe, DownloadRules.allowedHop(unsafe, local, emptySet()))
            assertNull(unsafe, DownloadRules.redirect(local, unsafe))
            assertFalse(unsafe, RequestRule.mayCarryCookies(unsafe, local))
        }
        assertNull(DownloadRules.redirect(local, "//127.1/file"))
        assertNull(DownloadRules.redirect(local, "http:127.1/file"))
        assertNull(DownloadRules.redirect(local, " //example.com/file"))
        assertEquals("http://localhost:8080/file", DownloadRules.redirect(local, "/file"))
        assertFalse(DownloadRules.allowedHop("http://127.0.0.1/file", local, Address.protectedOrigins("http://127.1/")))
        assertFalse(DownloadRules.allowedHop("https://example.com/file", "http://127.1/", emptySet()))
    }

    @Test fun namesCannotHideTheirEnding() {
        assertEquals("a_gpj.apk", name("http://h/", "attachment; filename=\"a\u202Egpj.apk\""))
        assertEquals("a_b.txt", name("http://h/a%E2%80%A8b.txt"))
    }

    @Test fun recognizesInstallableFiles() {
        val app = "application/vnd.android.package-archive"
        for (n in listOf("a.apk", "a.APK", "photo.jpg.apk", "a.apk.", "a.xapk", "a.apks", "a.apkm")) assertTrue(n, DownloadRules.isInstallable(n, null))
        assertTrue(DownloadRules.isInstallable("a.zip", app))
        assertTrue(DownloadRules.isInstallable("a", "Application/VND.android.package-archive; x=1"))
        for (n in listOf("a.zip", "apk", "apk.txt", "a.apk.txt", "")) assertFalse(n, DownloadRules.isInstallable(n, "application/octet-stream"))
    }

    @Test fun completedOpenRequiresExactMediaTypeAndNeverInvokesInstaller() {
        for ((name, type) in listOf("report.txt" to "text/plain", "report.png" to "image/png",
            "report.pdf" to "application/pdf", "report.json" to "application/json", "report.JPG" to "image/jpeg"))
            assertTrue(type, DownloadRules.mayOpenCompleted(name, type))
        for (type in listOf("application/octet-stream", "application/vnd.android.package-archive",
            "application/xapk-package-archive", "application/x-unknown", "*/*", "text/*",
            "text/plain; charset=utf-8", "text/plain\nextra", "image/png"))
            assertFalse(type, DownloadRules.mayOpenCompleted("report.txt", type))
        assertFalse(DownloadRules.mayOpenCompleted("report.apk", "text/plain"))
        assertFalse(DownloadRules.mayOpenCompleted("report.APK.", "image/png"))
        assertFalse(DownloadRules.mayOpenCompleted("report.unknown", "application/x-unknown"))
        assertFalse(DownloadRules.mayOpenCompleted("report.png", "application/pdf"))
        assertFalse(DownloadRules.mayOpenCompleted("report.svg", "image/svg+xml"))
        assertTrue(DownloadRules.safeCompletedMime("application/octet-stream"))
        assertFalse(DownloadRules.safeCompletedMime("text/*"))
    }

    @Test fun readsDataAddresses() {
        assertEquals("text/csv", DownloadRules.dataType("data:text/csv;charset=utf-8;base64,YWJj"))
        assertEquals("", DownloadRules.dataType("data:,abc"))
        assertEquals(3, DownloadRules.dataSize("data:text/csv;base64,YWJj"))
        assertEquals(5, DownloadRules.dataSize("data:,a,b,c"))
    }

    // ── when one may start ───────────────────────────────────────────

    private fun DownloadGate<String>.ask(file: String, now: Long = 0, app: Boolean = false, shown: Boolean = true) = decide(file, app, shown, now)

    @Test fun aTapIsGoodForOneDownload() {
        val gate = DownloadGate<String>()
        gate.onTap(1_000)
        assertEquals(Decision.START, gate.ask("a", 3_000))
        assertNull(gate.next())
        assertEquals(Decision.ASK, gate.ask("b", 3_000))
        assertEquals("b", gate.next())
    }

    @Test fun withoutARecentTapHereItAsks() {
        val gate = DownloadGate<String>()
        assertEquals(Decision.ASK, gate.ask("no tap"))
        gate.onTap(0)
        assertEquals(Decision.ASK, gate.ask("too late", DownloadGate.TAP_MS + 1))
        gate.onTap(20_000)
        gate.onNewPage()
        assertEquals(Decision.ASK, gate.ask("tap on the page before", 20_001))
        gate.onTap(30_000)
        assertEquals(Decision.ASK, gate.ask("not on screen", 30_001, shown = false))
    }

    @Test fun installableFilesAlwaysAsk() {
        val gate = DownloadGate<String>()
        gate.onTap(0)
        assertEquals(Decision.ASK, gate.ask("a.apk", app = true))
        // And they use up the tap.
        assertEquals(Decision.ASK, gate.ask("b"))
    }

    @Test fun filesWaitForOneBoxAtATime() {
        val gate = DownloadGate<String>()
        val files = (1..DownloadGate.MAX_WAITING).map { "$it" }
        for (f in files) assertEquals(Decision.ASK, gate.ask(f))
        assertEquals(Decision.BLOCK, gate.ask("one too many"))
        assertEquals("1", gate.next())
        assertEquals(listOf("1"), gate.answer("1", yes = true))
        assertEquals(emptyList<String>(), gate.answer("1", yes = true))
        assertEquals("2", gate.next())
        // A no is for all that wait.
        assertEquals(files.drop(1), gate.answer("2", yes = false))
        assertNull(gate.next())
    }

    @Test fun aNoHoldsUntilTheNextTap() {
        val gate = DownloadGate<String>()
        gate.ask("a")
        gate.answer("a", yes = false)
        assertEquals(Decision.BLOCK, gate.ask("again"))
        gate.onNewPage()
        assertEquals(Decision.BLOCK, gate.ask("again, from a new page"))
        assertFalse(gate.tellBlocked())
        gate.onTap(100)
        assertEquals(Decision.START, gate.ask("b", 101))
        assertEquals(Decision.ASK, gate.ask("c", 102))
        assertTrue(gate.tellBlocked())
        assertFalse(gate.tellBlocked())
    }

    @Test fun openingTheSiteStartsAfresh() {
        val gate = DownloadGate<String>()
        gate.ask("a")
        gate.ask("b")
        assertEquals(listOf("a", "b"), gate.onAppLoad())
        assertNull(gate.next())
        gate.answer("a", yes = false)
        gate.onAppLoad()
        assertEquals(Decision.ASK, gate.ask("c"))
    }

    @Test fun aFewRunAtOnceAndTheRestWaits() {
        val line = DownloadLine<Int>()
        fun startAll() = generateSequence { line.next() }.toList()
        for (i in 1..DownloadLine.MAX_RUNNING) {
            assertTrue(line.add(i))
            assertEquals(i, line.next())
        }
        val later = (100 until 100 + DownloadLine.MAX_WAITING).toList()
        for (i in later) assertTrue(line.add(i))
        assertFalse(line.add(999))
        assertEquals(emptyList<Int>(), startAll())
        assertEquals(DownloadLine.MAX_RUNNING + DownloadLine.MAX_WAITING, line.all.size)
        line.done(1)
        assertEquals(listOf(100), startAll())
        assertEquals(listOf(2, 3, 100), line.cancel())
        // Those stay until they have really stopped.
        assertEquals(listOf(2, 3, 100), line.all)
        line.done(2)
        assertEquals(emptyList<Int>(), startAll())
    }
}
