package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    private val wiki = Site("wiki", "Wiki", "http://192.0.2.10:8080/")
    private val test = Site("test", "Wiki test", "http://192.0.2.10:8081/")
    private val admin = Site("admin", "Admin", "http://192.0.2.20/admin/")
    private val root = Site("root", "Box", "http://192.0.2.20/")
    private val sites = listOf(wiki, test, root, admin)

    private fun from(site: Site, url: String) = Route.of(url, site, sites)

    @Test fun sameOriginStays() {
        assertEquals(Route.Stay, from(wiki, "http://192.0.2.10:8080/pages/4?x#y"))
        // Even when another entry on the same origin fits the path better.
        assertEquals(Route.Stay, from(root, "http://192.0.2.20/admin/x"))
        assertEquals(Route.Stay, from(admin, "http://192.0.2.20/elsewhere"))
    }

    @Test fun anotherPortIsAnotherSite() {
        assertEquals(Route.Switch("test"), from(wiki, "http://192.0.2.10:8081/a"))
        assertEquals(Route.Outside, from(wiki, "http://192.0.2.10:9999/"))
        assertEquals(Route.Outside, from(wiki, "https://192.0.2.10:8080/"))
    }

    @Test fun longestPathWins() {
        assertEquals(Route.Switch("admin"), from(wiki, "http://192.0.2.20/admin/x"))
        assertEquals(Route.Switch("admin"), from(wiki, "http://192.0.2.20/admin"))
        assertEquals(Route.Switch("root"), from(wiki, "http://192.0.2.20/admins"))
        assertEquals(Route.Switch("root"), from(wiki, "http://192.0.2.20/"))
    }

    @Test fun onlyEntryOnAnOriginGetsAllOfIt() {
        assertEquals(Route.Switch("admin"), Route.of("http://192.0.2.20/other", wiki, listOf(wiki, admin)))
    }

    @Test fun everythingElseGoesOutsideOrNowhere() {
        assertEquals(Route.Outside, from(wiki, "https://example.com/"))
        assertEquals(Route.Outside, from(wiki, "mailto:someone@example.com"))
        assertEquals(Route.Block, from(wiki, "http://192.0.2.10:8080@example.com/")) // Never forward user-info/credentials.
        assertEquals(Route.Stay, from(wiki, "about:blank"))
        assertEquals(Route.Stay, from(wiki, "blob:http://192.0.2.10:8080/1-2"))
        for (bad in listOf("file:///data/x", "content://a/b", "javascript:alert(1)", "intent://x#Intent;end", "")) {
            assertEquals(bad, Route.Block, from(wiki, bad))
        }
    }

    @Test fun movesOnTheSameMachine() {
        assertTrue(Route.isMove("https://192.0.2.20/login", admin))
        assertFalse(Route.isMove("http://192.0.2.20/login", admin))
        assertFalse(Route.isMove("https://example.com/", admin))
        assertEquals("https://192.0.2.20/admin/", Route.movedAddress("https://192.0.2.20/admin/?x=1", admin))
        assertEquals("https://192.0.2.20:8443/", Route.movedAddress("https://192.0.2.20:8443/hello", root))
    }

    @Test fun plainHttpOnTheInternetNeedsAYes() {
        val site = Site("s", "S", "http://example.com/a?b#c")
        assertTrue(site.needsHttpYes)
        assertFalse(site.copy(httpAccepted = true).needsHttpYes)
        for (fine in listOf("https://example.com/", "http://nas/", "http://10.0.0.5:8080/", "http://printer.local/", "http://[fd00::1]/")) {
            assertFalse(fine, site.copy(url = fine).needsHttpYes)
        }
        assertEquals("https://example.com/a?b#c", Route.secureAddress(site))
        assertEquals("https://example.com:8080/", Route.secureAddress(site.copy(url = "http://example.com:8080/")))
        // The yes is for this address only.
        val yes = site.copy(httpAccepted = true)
        assertTrue(NotePermission.afterChange(listOf(yes), listOf(yes.copy(name = "New"))).single().httpAccepted)
        assertFalse(NotePermission.afterChange(listOf(yes), listOf(yes.copy(url = "http://example.org/"))).single().httpAccepted)
    }

    @Test fun movesToAndFromWww() {
        val site = Site("s", "S", "https://example.com/")
        assertTrue(Route.isMove("https://www.example.com/", site))
        assertTrue(Route.isMove("https://example.com/", site.copy(url = "https://www.example.com/")))
        assertTrue(Route.isMove("https://example.com/", site.copy(url = "http://example.com/")))
        assertEquals("https://www.example.com/", Route.movedAddress("https://www.example.com/start", site))
        for (other in listOf("http://www.example.com/", "http://example.com/", "https://www.example.org/", "https://wwwexample.com/", "https://login.example.com/")) {
            assertFalse(other, Route.isMove(other, site))
        }
        assertTrue(Route.isMove("http://nas.lan/", site.copy(url = "https://nas.lan/")))
    }

    @Test fun aMoveKeepsThePartAfterTheHash() {
        val site = Site("s", "S", "http://192.0.2.30/#dashboard")
        assertEquals("https://192.0.2.30/#dashboard", Route.movedAddress("https://192.0.2.30/", site))
        assertEquals(Route.Stay, Route.of("http://192.0.2.30/#files", site, listOf(site)))
    }
}
