package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRulesTest {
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
}
