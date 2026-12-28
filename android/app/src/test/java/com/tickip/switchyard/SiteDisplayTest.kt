package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDisplayTest {
    private val site = Site("display", "Dashboard", "https://example.com/")
    private val mobile = "Mozilla/5.0 (Linux; Android 14; wv) AppleWebKit/537.36 Version/4.0 Chrome/123.0 Mobile Safari/537.36"
    private val desktop = mobile.replace("Mobile ", "")

    @Test fun oldListsKeepDefaultsAndDefaultExportsDoNotGrow() {
        val old = """[{"id":"display","name":"Dashboard","address":"https://example.com/"}]"""
        assertEquals(SiteDisplay(), SiteFile.decode(old).single().display)
        val exported = SiteFile.export(listOf(site))
        for (key in listOf("textZoom", "desktopView", "darkPages")) assertFalse(exported.contains(key))
        assertNull(SiteIdentity.web(mobile, "1", false))
    }

    @Test fun chosenPresentationRoundTripsThroughLocalStateAndPrivateBackupOnly() {
        val chosen = site.copy(display = SiteDisplay(150, true, true), identifyApp = true)
        assertEquals(listOf(chosen), SiteFile.decode(SiteFile.encode(listOf(chosen))))
        val backup = SiteFile.export(listOf(chosen))
        val restored = (SiteFile.import(backup) { "new" } as SiteFile.Parsed.Ok).sites.single()
        assertEquals(chosen.display, restored.display)
        assertFalse(restored.identifyApp)
        val sharing = SiteFile.sanitizedShare(listOf(chosen)).text
        val shared = (SiteFile.import(sharing) { "shared" } as SiteFile.Parsed.Ok).sites.single()
        assertEquals(SiteDisplay(), shared.display)
        assertFalse(shared.identifyApp)
        val fields = org.json.JSONObject(sharing).getJSONArray("sites").getJSONObject(0)
        assertEquals(1, fields.length())
        assertTrue(fields.has("address"))
    }

    @Test fun importsOnlyAllowlistedNumericZoomAndStrictBooleans() {
        for (zoom in listOf(null, "150", 150.5, -1, 9999, Long.MAX_VALUE, Double.NaN)) {
            assertEquals(0, SiteDisplay.readZoom(zoom))
        }
        for (zoom in SiteDisplay.TEXT_ZOOMS) assertEquals(zoom, SiteDisplay.readZoom(zoom))
        val malformed = """[{"id":"x","address":"https://example.com/","textZoom":150.5,"desktopView":"true","darkPages":1}]"""
        assertEquals(SiteDisplay(), SiteFile.decode(malformed).single().display)
    }

    @Test fun desktopRequestDoesNotMasqueradeAsAnotherBrowserOrAppIdentity() {
        assertEquals(desktop, SiteIdentity.web(mobile, "1", false, desktop = true))
        assertEquals("$desktop SwitchyardApp/1", SiteIdentity.web(mobile, "1", true, desktop = true))
        assertEquals("$mobile SwitchyardApp/1", SiteIdentity.web(mobile, "1", true))
        // No unnecessary UA override when the engine has no Mobile token.
        assertNull(SiteIdentity.web(desktop, "1", false, desktop = true))
        assertEquals("MobileDevice Safari", SiteDisplay.desktopAgent("MobileDevice Safari"))
        assertEquals("Mozilla (Foo Mobile Bar; Android) Safari/537.36",
            SiteDisplay.desktopAgent("Mozilla (Foo Mobile Bar; Android) Safari/537.36"))
        val chosen = site.copy(display = SiteDisplay(desktop = true), identifyApp = true)
        assertEquals(desktop, SiteIdentity.download("$desktop SwitchyardApp/old", "1", chosen, "https://other.example/file"))
        assertEquals("$desktop SwitchyardApp/1", SiteIdentity.download("$desktop SwitchyardApp/old", "1", chosen, chosen.url))
    }

    @Test fun presentationIsNotAnOriginPermission() {
        val chosen = site.copy(display = SiteDisplay(130, true, true), identifyApp = true)
        val moved = NotePermission.afterChange(listOf(chosen), listOf(chosen.copy(url = "https://other.example/"))).single()
        assertEquals(chosen.display, moved.display)
        assertFalse(moved.identifyApp)
        val replaced = ImportPlan(listOf(chosen), listOf(site.copy(id = "new"))).replace().single()
        assertEquals(SiteDisplay(), replaced.display)
        assertTrue(replaced.identifyApp)
    }
}
