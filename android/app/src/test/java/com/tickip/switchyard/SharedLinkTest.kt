package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedLinkTest {
    private val root = Site("root", "Box", "https://nas.lan:8443/")
    private val admin = Site("admin", "Admin", "https://nas.lan:8443/admin/")
    private val other = Site("other", "Other", "https://nas.lan:8444/")
    private val plain = Site("plain", "Public", "http://example.com/")
    private val sites = listOf(root, admin, other, plain)

    private fun share(text: String?, clips: List<String?>? = null, otherData: Boolean = false) =
        SharedLink.fromPayload(text, clips, otherData, sites)

    @Test fun onlyExplicitWebUrlsWithOneUnambiguousAuthority() {
        assertEquals("https://nas.lan:8443/admin/x?q=hello%20world#part",
            SharedLink.url("HTTPS://NAS.LAN:8443/admin/x?q=hello%20world#part"))
        assertEquals("http://192.168.1.2:8080/", SharedLink.url("http://192.168.1.2:8080"))
        assertEquals("http://[fd00::1]/", SharedLink.url("http://[fd00::1]"))
        assertEquals("https://xn--bcher-kva.example/", SharedLink.url("https://xn--bcher-kva.example"))
        for (bad in listOf(
            "", "nas.lan", "//nas.lan", "javascript:alert(1)", "intent://nas.lan/",
            "file:///etc/hosts", "content://host/file", "https://user:pass@nas.lan/",
            "https://nas.lan@other.example/", "https://nas.lan\\\\@other.example/",
            "https://nas.lan/\nhttps://other.example/", "Read https://nas.lan/",
            "https://nas.lan/ https://other.example/", "https://nas.lan:99999/",
            "https://nas.lan/\u202ehelp", "https://faß.de/", "https://%6eas.lan/",
            "http://127.1/", "http://0x7f000001/", "http://0177.0.0.1/",
            "http://2130706433/", "http://127.0.0.1./", "http://[::::]/",
            "https://nas.lan/admin/../outside", "https://nas.lan/admin/%2e%2e/outside",
            "https://nas.lan/%GG", "https://nas.lan/" + "a".repeat(8192),
        )) assertNull(bad, SharedLink.url(bad))
    }

    @Test fun mirrorsAreAllowedButMixedMultiPayloadsAreNot() {
        val url = "https://nas.lan:8443/"
        assertNotNull(share(url))
        assertNotNull(share(url, listOf(url)))
        assertNull(share(url, listOf("https://other.example/")))
        assertNull(share(url, listOf(url, url)))
        assertNull(share(url, listOf(null)))
        assertNull(share(url, emptyList()))
        assertNull(share(url, otherData = true))
        assertNull(share(null, listOf(url)))
    }

    @Test fun routingUsesExactOriginAndLongestWholePath() {
        assertEquals(admin, share("https://nas.lan:8443/admin/x")?.site)
        assertEquals(root, share("https://nas.lan:8443/administrator")?.site)
        assertEquals(other, share("https://nas.lan:8444/")?.site)
        assertNull(share("http://nas.lan:8443/admin")?.site)
        assertNull(share("https://nas.lan:8445/")?.site)
        assertNull(share("https://nas.lan.evil.example:8443/")?.site)
        // A share never modifies the site's own cleartext permission.
        assertTrue(share("http://example.com/hello")!!.site!!.needsHttpYes)
    }

    @Test fun unknownLinksCannotBeTurnedIntoAnOpeningApproval() {
        val add = share("https://unlisted.example/")!!
        assertNull(add.site)
        assertTrue(add.stillMatches(sites))
        assertFalse(add.stillMatches(sites + Site("new", "New", "https://unlisted.example/")))
        val approvals = ShareApprovals({ 0L }, { "token" })
        assertNull(approvals.approve(add))
        assertNull(approvals.take("token", sites))
    }

    @Test fun approvalsAreExplicitSingleUseShortLivedAndBoundToTheSite() {
        var now = 0L
        var serial = 0
        val approvals = ShareApprovals({ now }, { "token-${++serial}" })
        val link = share("https://nas.lan:8443/admin/private")!!
        assertNull(approvals.take("token-1", sites)) // an external intent by itself
        val first = approvals.approve(link)!!
        assertNull(approvals.take("forged", sites))
        assertEquals(link, approvals.take(first, sites))
        assertNull(approvals.take(first, sites)) // replay
        val second = approvals.approve(link)!!
        val third = approvals.approve(link)!!
        assertNull(approvals.take(second, sites)) // another approval supersedes it
        assertNull(approvals.take(third, sites - admin)) // target removed or moved
        assertNull(approvals.take(third, sites)) // still consumed
        val fourth = approvals.approve(link)!!
        now = 30_000L
        assertNull(approvals.take(fourth, sites))
        assertNull(ShareApprovals({ now }).take(fourth, sites)) // process recreated
    }
}
