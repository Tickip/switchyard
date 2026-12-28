package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class SiteIconChoiceTest {
    @Test fun letterOrDigitWithoutInvisibleControls() {
        assertEquals("A", SiteIconChoice.letter("  a "))
        assertEquals("7", SiteIconChoice.letter("7"))
        assertEquals("ß", SiteIconChoice.letter("ß"))
        for (bad in listOf("", " ", "AB", "!", "\n", "\u200b", "A\u202e", "😀")) assertNull(bad, SiteIconChoice.letter(bad))
        assertEquals("R", Site("test", "Router", "https://example.com/", iconLetter = "invalid").letter)
        assertEquals("X", Site("test", "Router", "https://example.com/", iconLetter = "x").letter)
    }

    @Test fun contentRefIsStrictAndBoundToOneEntry() {
        val ref = SiteIconChoice.sha256("synthetic".toByteArray())
        assertEquals(64, ref.length)
        val name = SiteIconChoice.fileName("../../other", ref)!!
        assertTrue(name.matches(Regex("""[0-9a-f]{64}-[0-9a-f]{64}\.png""")))
        assertFalse(name.contains("/"))
        assertNotEquals(name, SiteIconChoice.fileName("second", ref))
        assertNotEquals(name, SiteIconChoice.fileName("../../other", "b".repeat(64)))
        for (bad in listOf("file:///local", "../other", "a".repeat(63), "A".repeat(64))) assertNull(SiteIconChoice.fileName("test", bad))
    }

    @Test fun pickerDeadlineAndCancellationAreFailClosed() {
        assertTrue(SiteIconChoice.readAllowed(100, 100, false))
        assertTrue(SiteIconChoice.readAllowed(100, 15_099, false))
        assertFalse(SiteIconChoice.readAllowed(100, 15_100, false))
        assertFalse(SiteIconChoice.readAllowed(100, 99, false))
        assertFalse(SiteIconChoice.readAllowed(100, 101, true))
    }

    @Test fun strictSourceLimitsAndMagicAllowlist() {
        assertTrue(SiteIconChoice.dimensionsOkay(3000, 4000))
        assertTrue(SiteIconChoice.dimensionsOkay(1, 4096))
        for ((w, h) in listOf(4096 to 4096, 4097 to 1, 0 to 1, -1 to 7, Int.MAX_VALUE to Int.MAX_VALUE)) {
            assertFalse(SiteIconChoice.dimensionsOkay(w, h))
        }
        assertEquals("image/png", SiteIconChoice.mime(byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)))
        assertEquals("image/jpeg", SiteIconChoice.mime(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())))
        for (bad in listOf("GIF89a", "<svg>", "%PDF-", "RIFF", "https://example.com", "")) assertNull(SiteIconChoice.mime(bad.toByteArray()))
        assertNull(SiteIconChoice.mime(byteArrayOf(0xff.toByte(), 0xd8.toByte())))
        // Magic is only a preflight; on-device decoder still checks actual content.
    }
}
