package com.tickip.switchyard

import com.tickip.switchyard.Address.LoginPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun tidiesWhatPeopleType() {
        assertEquals("http://10.0.0.5:8080/", Address.normalize(" 10.0.0.5:8080 "))
        assertEquals("http://router/", Address.normalize("Router"))
        assertEquals("https://example.com/", Address.normalize("HTTPS://Example.com:443"))
        assertEquals("http://10.0.0.5/", Address.normalize("http://10.0.0.5:80"))
        assertEquals("http://10.0.0.5:8080/App?x=1#Top", Address.normalize("10.0.0.5:8080/App?x=1#Top"))
        assertEquals("http://nas/?x=1", Address.normalize("nas?x=1"))
        assertEquals("http://my_box:81/", Address.normalize("my_box:81"))
        assertEquals("http://[fd00::1]:8080/", Address.normalize("[FD00::1]:8080"))
        assertEquals("https://xn--bcher-kva.example/", Address.normalize("bücher.example"))
    }

    @Test fun httpsOnTheInternetUnlessTypedOtherwise() {
        for (public in listOf("example.com", "www.example.com:8443", "nas.example.com/x", "192.0.2.10:8080", "[2001:db8::1]")) {
            assertEquals(public, "https", Address.parse(Address.normalize(public))!!.scheme)
            assertEquals(public, "http", Address.parse(Address.normalize("http://$public"))!!.scheme)
        }
        for (home in listOf("nas.local", "printer.lan:81", "192.168.0.1", "172.16.0.9", "100.64.0.1", "localhost:3000", "[fe80::1]")) {
            assertEquals(home, "http", Address.parse(Address.normalize(home))!!.scheme)
        }
        // At home it goes without saying; on the internet it is worth seeing.
        assertEquals("http://example.com", Address.display("http://example.com/"))
    }

    @Test fun refusesWhatIsNotAWebAddress() {
        for (bad in listOf(
            "", "   ", "http://", "ftp://nas/", "file:///etc/hosts", "content://x/y", "javascript:alert(1)",
            "about:blank", "192.0.2.10:99999", "192.0.2.10:0", "192.0.2.10:80a", "two words", "http://a..b/",
            "http://user:secret@192.0.2.10/", "me@192.0.2.10", "http://good\\@192.0.2.10/", "intent://x#Intent;end", "http://<b>/",
        )) assertNull(bad, Address.normalize(bad))
    }

    @Test fun strictHostAcceptanceAndLegacyKeysAreDifferentOperations() {
        assertEquals("http://[::1]/", Address.normalize("http://[0:0:0:0:0:0:0:1]/"))
        assertEquals("https://[::ffff:c000:201]/", Address.normalize("https://[::ffff:192.0.2.1]/"))
        assertEquals("http://[0:0:0:0:0:0:0:1]/", Address.normalizeStored("http://[0:0:0:0:0:0:0:1]/"))
        assertFalse(Address.safeNetworkUrl("http://[0:0:0:0:0:0:0:1]/"))
        assertTrue(Address.safeNetworkUrl("http://[::1]/"))
        assertEquals(setOf("http://[0:0:0:0:0:0:0:1]:80", "http://[::1]:80"),
            Address.protectedOrigins("http://[0:0:0:0:0:0:0:1]/"))
        for (alias in listOf("127.1", "0177.0.0.1", "0x7f000001", "2130706433", "127.0.0.1.")) {
            val url = "http://$alias/"
            assertNull(alias, Address.normalize(url))
            assertFalse(alias, Address.safeNetworkUrl(url))
            assertEquals(url, Address.normalizeStored(url))
            assertTrue(alias, "http://127.0.0.1:80" in Address.protectedOrigins(url))
            assertTrue(RequestRule.isBlocked(url, "http://other:80", emptySet()))
            assertTrue(RequestRule.isBlocked("http://127.0.0.1/", "http://other:80", Address.protectedOrigins(url)))
        }
        for (bad in listOf("http://0x100000000/", "http://09/", "http://[::::]/",
            "http://[1:2]/", "http://[::ffff:192.0.2.256]/", "http://%65xample.test/")) {
            assertNull(bad, Address.normalize(bad))
            assertFalse(bad, Address.safeNetworkUrl(bad))
        }
        // Non-ASCII written network authorities are not canonical merely because
        // Unicode lowercase can collapse them to ASCII (Kelvin sign -> k).
        assertFalse(Address.safeNetworkUrl("https://\u212a.example/"))
        assertTrue(Address.safeNetworkUrl("https://k.example/"))
        assertEquals("https://fass.example/", Address.normalizeStored("https://fass.example/"))
        assertEquals("https://xn--fa-hia.example/", Address.normalize("https://xn--fa-hia.example/"))
        assertFalse(Address.sameOrigin("https://fass.example/", "https://xn--fa-hia.example/"))
        assertNull(DomainName.conservativeAscii("fa\u00df.example"))
        assertNull(DomainName.conservativeAscii("a\u200db.example"))
        // The JVM's fallback can reject raw joiners but cannot validate
        // modern A-label context rules; AddressParityTest exercises actual ICU.
        assertNull(Address.normalize("https://a\u200db.example/"))
        assertFalse(Address.safeNetworkUrl("https://a\u200db.example/"))
    }

    @Test fun originIsSchemeHostAndPort() {
        assertEquals("http://nas:80", Address.origin("http://NAS/a/b?c"))
        assertEquals("https://nas:443", Address.origin("https://nas"))
        assertTrue(Address.sameOrigin("http://nas:80/x", "http://nas/y"))
        assertFalse(Address.sameOrigin("http://nas/", "https://nas/"))
        assertFalse(Address.sameOrigin("http://nas:81/", "http://nas/"))
        assertFalse(Address.sameOrigin(null, null))
        assertFalse(Address.sameOrigin("mailto:a", "mailto:a"))
    }

    @Test fun originIsNotFooled() {
        // The part before "@" is a user name; "\" ends the host, as browsers see it.
        assertEquals("http://evil.example:80", Address.origin("http://nas@evil.example/"))
        assertEquals("http://evil.example:80", Address.origin("http://evil.example\\@nas/"))
        assertEquals("http://evil.example:80", Address.origin("http://evil.example?@nas/"))
        // Characters java.net.URI would choke on.
        assertEquals("http://nas:80", Address.origin("http://nas/a?b={1}|c d"))
    }

    @Test fun loginPageIsOptionalAndOnTheSameSite() {
        val site = "http://192.0.2.10:8080/app/"
        assertEquals(LoginPage.Ok(null), Address.loginPage("  ", site))
        assertEquals(LoginPage.Ok("http://192.0.2.10:8080/login"), Address.loginPage("/login", site))
        assertEquals(LoginPage.Ok("http://192.0.2.10:8080/login?a=1"), Address.loginPage("192.0.2.10:8080/login?a=1", site))
        assertEquals(LoginPage.OtherSite, Address.loginPage("http://192.0.2.10/login", site))
        assertEquals(LoginPage.OtherSite, Address.loginPage("login", site))
        assertEquals(LoginPage.OtherSite, Address.loginPage("https://example.com/login", site))
        assertEquals(LoginPage.Invalid, Address.loginPage("javascript:alert(1)", site))
    }

    @Test fun shortForm() {
        assertEquals("10.0.0.5:8080", Address.display("http://10.0.0.5:8080/"))
        assertEquals("https://example.com/a?b", Address.display("https://example.com/a?b"))
    }

    @Test fun samePageIgnoresTheFragment() {
        assertTrue(Address.samePage("http://nas/a#x", "http://nas/a"))
        assertFalse(Address.samePage("http://nas/a", "http://nas/b"))
        assertFalse(Address.samePage(null, null))
    }

    @Test fun keepsThePartAfterTheHash() {
        assertEquals("http://192.0.2.10/#dashboard", Address.normalize("http://192.0.2.10/#dashboard"))
        assertEquals("http://192.0.2.10/#dashboard", Address.normalize("http://192.0.2.10#dashboard"))
        assertEquals("10.0.0.5/#dashboard", Address.display("http://10.0.0.5/#dashboard"))
        val bare = "http://192.0.2.10/"
        assertEquals("$bare#files", Address.withFragment(bare, null, "http://192.0.2.11/#x", bare, "$bare#files", "$bare#other"))
        assertEquals("$bare#a", Address.withFragment("$bare#a", "$bare#b"))
        assertEquals(bare, Address.withFragment(bare, bare))
    }
}
