package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserOpeningTest {
    private val site = Site("id", "Site", "https://example.com:8443/portal?token=fictional#fragment", externalBrowser = true)

    @Test fun browserOfferDefaultsToOriginAndRequiresSeparateSavedAddress() {
        assertEquals(
            BrowserOpening.Offer("https://example.com:8443/", site.url),
            BrowserOpening.offer(site),
        )
        assertEquals(BrowserOpening.Offer("https://example.com/", null), BrowserOpening.offer(site.copy(url = "https://example.com/")))
        assertEquals(BrowserOpening.Offer("http://example.com/", "http://example.com/app"), BrowserOpening.offer(site.copy(url = "http://example.com/app")))
        // A login page, alert URL and current navigation aren't inputs to the offer.
        assertEquals(BrowserOpening.offer(site), BrowserOpening.offer(site.copy(
            loginUrl = "https://example.com:8443/login?code=fictional",
            feedUrl = "https://example.com:8443/events?key=fictional",
        )))
    }

    @Test fun ambiguousAuthoritiesOrCredentialsAreNotSent() {
        for (url in listOf("file:///private", "javascript:alert(1)", "https://user:pass@example.com/", "http://127.1/", "http://0x7f000001/", "http://[:::]/")) {
            assertNull(url, BrowserOpening.offer(site.copy(url = url)))
        }
        // The exact address is withheld if browser path interpretation is ambiguous.
        assertEquals(BrowserOpening.Offer("https://example.com/", null), BrowserOpening.offer(site.copy(url = "https://example.com/admin/../app")))
    }

    @Test fun recognizesGoogleAccountsAuthorizationWithoutInspectingQuery() {
        for (url in listOf(
            "https://accounts.google.com/o/oauth2/v2/auth?state=fictional",
            "https://accounts.google.com/o/oauth2/auth",
            "https://accounts.google.com/signin/oauth/error?error=disallowed_useragent",
            "https://accounts.google.com:443/v3/signin/identifier",
            "https://ACCOUNTS.GOOGLE.COM./ServiceLogin",
            "https://accounts.google.com/AccountChooser#fictional",
            "https://accounts.google.com/gsi/select?opaque=%xyz",
        )) assertTrue(url, BrowserOpening.googleSignIn(url))
    }

    @Test fun noBroadHostSuffixPathOrSchemeMatches() {
        for (url in listOf(
            "http://accounts.google.com/signin",
            "https://accounts.google.com:444/signin",
            "https://accounts.google.com.evil.invalid/signin",
            "https://evil.invalid/accounts.google.com/signin",
            "https://accounts.google.com@evil.invalid/signin",
            "https://evil.accounts.google.com/signin",
            "https://accounts.google.com/signin-not",
            "https://accounts.google.com/",
            "https://example.com/login?redirect=https://accounts.google.com/signin",
            "https://login.example.com/webauthn",
        )) assertFalse(url, BrowserOpening.googleSignIn(url))
    }

    @Test fun confirmationCannotBeReusedForAnEditedSelection() {
        assertTrue(BrowserOpening.sameSelection(site, site.copy()))
        assertFalse(BrowserOpening.sameSelection(null, site))
        assertFalse(BrowserOpening.sameSelection(site.copy(url = "https://other.invalid/"), site))
        assertFalse(BrowserOpening.sameSelection(site.copy(externalBrowser = false), site))
        assertFalse(BrowserOpening.sameSelection(site.copy(storage = "new-storage"), site))
    }
}
