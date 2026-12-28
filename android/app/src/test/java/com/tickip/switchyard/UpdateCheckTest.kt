package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun parsesVersionJson() {
        assertEquals(UpdateCheck.Remote(2, "0.2.0"), UpdateCheck.parse("""{"versionCode": 2, "versionName": "0.2.0"}"""))
        assertEquals(
            UpdateCheck.Remote(15, "1.3.0"),
            UpdateCheck.parse("{\n  \"versionName\" : \"1.3.0\",\n  \"versionCode\":15\n}\n"),
        )
    }

    @Test fun rejectsBadJson() {
        assertNull(UpdateCheck.parse(null))
        assertNull(UpdateCheck.parse(""))
        assertNull(UpdateCheck.parse("<html>Not Found</html>"))
        assertNull(UpdateCheck.parse("""{"versionCode": 2}"""))
        assertNull(UpdateCheck.parse("""{"versionName": "0.2.0"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": "2", "versionName": "0.2.0"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 2.5, "versionName": "0.2.0"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 0, "versionName": "0.2.0"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 99999999999, "versionName": "0.2.0"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 2, "versionName": ""}"""))
    }

    @Test fun showsOnlyNewerUndismissedVersions() {
        assertTrue(UpdateCheck.shouldShow(remoteCode = 3, currentCode = 2, dismissedCode = 0))
        assertFalse(UpdateCheck.shouldShow(remoteCode = 2, currentCode = 2, dismissedCode = 0))
        assertFalse(UpdateCheck.shouldShow(remoteCode = 1, currentCode = 2, dismissedCode = 0))
        // Dismissed 3: hidden until 4 is posted.
        assertFalse(UpdateCheck.shouldShow(remoteCode = 3, currentCode = 2, dismissedCode = 3))
        assertTrue(UpdateCheck.shouldShow(remoteCode = 4, currentCode = 2, dismissedCode = 3))
    }

    @Test fun checksAtMostEveryHour() {
        val hour = UpdateCheck.INTERVAL_MS
        assertEquals(60L * 60 * 1000, hour)
        assertTrue(UpdateCheck.isDue(now = 1_000_000, lastCheck = 0))
        assertFalse(UpdateCheck.isDue(now = 1_000_000 + hour - 1, lastCheck = 1_000_000))
        assertTrue(UpdateCheck.isDue(now = 1_000_000 + hour, lastCheck = 1_000_000))
        // Clock went backwards.
        assertTrue(UpdateCheck.isDue(now = 500, lastCheck = 1_000_000))
    }

    @Test fun disabledAutomaticChecksNeverBecomeDue() {
        assertFalse(UpdateCheck.isDue(now = 1_000_000, lastCheck = 0, automaticEnabled = false))
        assertFalse(UpdateCheck.isDue(now = 1_000_000 + UpdateCheck.INTERVAL_MS, lastCheck = 1_000_000, automaticEnabled = false))
        assertFalse(UpdateCheck.isDue(now = 500, lastCheck = 1_000_000, automaticEnabled = false))
        assertTrue(UpdateCheck.isDue(now = 1_000_000, lastCheck = 0, automaticEnabled = true))
    }

    @Test fun manualCheckRemainsAvailableWhenAutomaticChecksAreDisabled() {
        assertTrue(UpdateCheck.isDue(now = 1_000_000, lastCheck = 1_000_000, manual = true, automaticEnabled = false))
        assertTrue(UpdateCheck.isDue(now = 1_000_000, lastCheck = 0, manual = true, automaticEnabled = false))
    }

    @Test fun manualCheckIgnoresTheHourlyLimit() {
        assertTrue(UpdateCheck.isDue(now = 1_000_001, lastCheck = 1_000_000, manual = true))
        assertTrue(UpdateCheck.isDue(now = 1_000_000, lastCheck = 1_000_000, manual = true))
        assertFalse(UpdateCheck.isDue(now = 1_000_001, lastCheck = 1_000_000, manual = false))
    }
}
