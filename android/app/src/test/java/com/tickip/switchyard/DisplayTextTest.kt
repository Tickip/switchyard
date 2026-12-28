package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayTextTest {
    @Test fun ordinaryUnicodeAndUrlSyntaxStayIntact() {
        val value = "https://example.com:8443/مسار?q=abc%20def#جزء"
        assertEquals(value, DisplayText.visibleControls(value))
        assertEquals("שלום · cámara", DisplayText.visibleControls("שלום · cámara"))
    }

    @Test fun suppliedDirectionOverridesAreVisibleRatherThanActive() {
        val raw = "https://example.com/\u202Eabc\u202C?x=\u2067value\u2069"
        assertEquals("https://example.com/\\u202Eabc\\u202C?x=\\u2067value\\u2069", DisplayText.visibleControls(raw))
        // Only the display copy is transformed; original remains available for validation.
        assertEquals('\u202E', raw[20])
        assertEquals("\\u061C\\u200E\\u200F", DisplayText.visibleControls("\u061C\u200E\u200F"))
    }
}
