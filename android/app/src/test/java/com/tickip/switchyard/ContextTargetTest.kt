package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class ContextTargetTest {
    private val site = Site("id", "Example", "https://example.com/", storage = "profile")

    @Test fun onlyExplicitUnambiguousWebLinksAreOffered() {
        assertEquals(ContextTarget.Link("https://example.com/path?q=fictional#f"),
            ContextTarget.link("https://example.com/path?q=fictional#f"))
        for (url in listOf("file:///secret", "content://private/secret", "javascript:alert(1)",
            "data:text/plain,text", "blob:https://example.com/id", "mailto:a@example.com",
            "https://user:pass@example.com/", "http://127.1/", "http://[:::]/",
            "https://example.com/a/../b", "https://accounts.google.com/o/oauth2/auth?code=fictional",
            "https://example.com/a\u202Eb")) {
            assertNull(url, ContextTarget.link(url))
        }
    }

    @Test fun onlyKnownRasterPicturesAtTheExactSiteOriginAreOffered() {
        for ((path, kind) in listOf("x.PNG" to PictureKind.PNG, "x.jpeg" to PictureKind.JPEG,
            "x.gif" to PictureKind.GIF, "x.webp" to PictureKind.WEBP)) {
            assertEquals(ContextTarget.Picture("https://example.com/$path?token=fictional", kind),
                ContextTarget.picture("https://example.com/$path?token=fictional", site.url))
        }
        for (url in listOf("https://other.example.com/a.png", "http://example.com/a.png",
            "https://example.com:8443/a.png", "https://example.com/a.svg", "https://example.com/a.apk",
            "https://example.com/photo?type=png", "data:image/png;base64,AA", "https://user:pass@example.com/a.png")) {
            assertNull(url, ContextTarget.picture(url, site.url))
        }
    }

    @Test fun pictureMimeSignaturesAreBoundedAndNotInterchangeable() {
        fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()
        val png = bytes(137, 80, 78, 71, 13, 10, 26, 10)
        assertTrue(PictureKind.PNG.matches(png, png.size))
        assertFalse(PictureKind.PNG.matches(png, png.size - 1))
        assertFalse(PictureKind.JPEG.matches(png, png.size))
        val jpeg = bytes(255, 216, 255)
        assertTrue(PictureKind.JPEG.matches(jpeg, jpeg.size))
        val gif = "GIF89a".toByteArray()
        assertTrue(PictureKind.GIF.matches(gif, gif.size))
        val webp = "RIFF0000WEBP".toByteArray()
        assertTrue(PictureKind.WEBP.matches(webp, webp.size))
        assertFalse(PictureKind.WEBP.matches("RIFF0000WAVE".toByteArray(), 12))
        assertFalse(PictureKind.PNG.matches("<html>".toByteArray(), 6))
        assertEquals(20L * 1024 * 1024, PictureKind.MAX_BYTES)
    }

    @Test fun authorizationChangesWithDocumentSiteAndForegroundVisit() {
        val stamp = ContextStamp(site, site.url, 5, 2)
        assertEquals(stamp, stamp.copy())
        assertNotEquals(stamp, stamp.copy(document = 6))
        assertNotEquals(stamp, stamp.copy(page = site.url + "other"))
        assertNotEquals(stamp, stamp.copy(site = site.copy(storage = "fresh")))
        assertNotEquals(stamp, stamp.copy(site = site.copy(externalBrowser = true)))
        assertNotEquals(stamp, stamp.copy(visit = 3))
    }

    @Test fun returnToSameSpaAddressCannotReviveAContextStamp() {
        val epoch = ContextEpoch()
        val first = ContextStamp(site, site.url, 5, epoch.value)
        epoch.invalidate() // hash/SPA address changes
        epoch.invalidate() // history returns to the first address
        assertNotEquals(first, ContextStamp(site, site.url, 5, epoch.value))
        val next = ContextStamp(site, site.url, 5, epoch.value)
        epoch.invalidate() // notice or recovery in the same document
        assertNotEquals(next, ContextStamp(site, site.url, 5, epoch.value))
    }

    @Test fun pictureOfferKeepsExactAddressPurposeAndValidity() {
        var valid = true
        val url = site.url + "picture.png?token=fictional"
        val offer = FileOffer("picture.png", "image/png", 0, url, start = {},
            pictureShare = true, current = { valid })
        assertEquals(url, offer.from)
        assertEquals(true, offer.pictureShare)
        assertTrue(offer.current())
        valid = false
        assertFalse(offer.current())
        assertNull(FileOffer("ordinary", null, 0, site.url, start = {}).pictureShare)
    }

    @Test fun nativeImageChoiceStillRequiresDownloadConsentOnBothBuilds() {
        for (store in listOf(false, true)) {
            val gate = DownloadGate<String>(requireConfirmation = store)
            gate.onTap(10)
            assertEquals(DownloadGate.Decision.ASK, gate.decide("picture", false, true, 11, forceAsk = true))
            assertEquals("picture", gate.next())
            assertEquals(listOf("picture"), gate.answer("picture", false))
            assertNull(gate.next())
        }
    }
}
