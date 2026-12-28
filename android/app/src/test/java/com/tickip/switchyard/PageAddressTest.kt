package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class PageAddressTest {
    private val site = "https://example.com/"
    @Test fun keepsExactPageAddress() {
        val url = "https://example.com/path?x=a%20b&y=1#section"
        assertEquals(PageAddress(url, false), PageAddress.from(url, site))
        assertEquals(false, PageAddress.from("https://example.com:443/a", site)?.otherOrigin)
    }

    @Test fun labelsSchemeHostAndPortChanges() {
        for (url in listOf("http://example.com/a", "https://example.com:8443/a", "https://elsewhere.test/a")) {
            assertEquals(PageAddress(url, true), PageAddress.from(url, site))
        }
    }

    @Test fun neverExposesCredentialsOrNonWebAddresses() {
        for (url in listOf(null, "", "about:blank", "file:///tmp/secret", "data:text/plain,private",
            "blob:https://example.com/1234", "intent://example.com", "example.com/",
            "https://user:password@example.com/", "https://example.com/\u202Eabc",
            "https://example.com/\nabc", "https://example.com/ ", "https://example.com\\evil.test/"))
            assertNull(url, PageAddress.from(url, site))
    }

    @Test fun rawUnicodePageAddressIsUnavailableRatherThanNormalizing() {
        // Current-page actions preserve the actual browser URL; only a strict written ASCII
        // authority can be handed off, unlike explicit user entry which may canonicalize IDNs.
        assertNull(PageAddress.from("https://faß.de/path", "https://fass.de/"))
    }

    @Test fun canonicalForeignIdnIsNotRelabelledByLegacyNormalization() {
        val canonical = "https://xn--fa-hia.de/path"
        assertEquals(PageAddress(canonical, true), PageAddress.from(canonical, "https://fass.de/"))
        assertEquals(PageAddress(canonical, false), PageAddress.from(canonical, "https://xn--fa-hia.de/"))
    }

    @Test fun rejectsOversizeBinderPayload() {
        assertNull(PageAddress.from("https://example.com/" + "a".repeat(20_000), site))
    }
}
