package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteIdentityTest {
    private val browser = "Mozilla/5.0 Android; wv"
    private val oldAgent = "$browser SwitchyardApp/old"
    private val site = Site("a", "Wiki", "https://example.com/")
    private val identified = site.copy(identifyApp = true)

    @Test fun offByDefaultForAllSitesAndExistingLists() {
        assertFalse(site.identifyApp)
        assertFalse(site.copy(url = "http://nas.local/").identifyApp)
        val old = SiteFile.decode("""[{"id":"a","address":"https://example.com/"}]""").single()
        assertFalse(old.identifyApp)
        val malformed = SiteFile.decode("""[{"id":"a","address":"https://example.com/","identifyApp":"true"}]""").single()
        assertFalse(malformed.identifyApp)
        assertNull(SiteIdentity.web(browser, "1", false))
        assertEquals("$browser SwitchyardApp/1", SiteIdentity.web(browser, "1", true))
    }

    @Test fun movingToAnotherOriginClearsTheChoice() {
        fun moved(url: String) = NotePermission.afterChange(listOf(identified), listOf(identified.copy(url = url))).single()
        assertTrue(moved("https://example.com/path").identifyApp)
        assertFalse(moved("https://example.com:8443/").identifyApp)
        assertFalse(moved("http://example.com/").identifyApp)
        assertFalse(moved("https://other.example/").identifyApp)
    }

    @Test fun downloadsStripStaleMarkersAndKeepCurrentOptInOnOwnOriginOnly() {
        assertEquals(browser, SiteIdentity.download(oldAgent, "1", site, site.url))
        assertEquals("$browser SwitchyardApp/1", SiteIdentity.download(oldAgent, "1", identified, "https://example.com/file"))
        assertEquals(browser, SiteIdentity.download(oldAgent, "1", identified, "https://other.example/file"))
        assertEquals(browser, SiteIdentity.download(oldAgent, "1", identified, "https://example.com:8443/file"))
        assertEquals(browser, SiteIdentity.download(oldAgent, "1", identified, "http://example.com/file"))
        assertNull(SiteIdentity.download(null, "1", site, site.url))
        assertEquals("SwitchyardApp/1", SiteIdentity.download(null, "1", identified, site.url))
    }
}
