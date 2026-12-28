package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class DownloadDialogConsentTest {
    @Test fun onlyExactLiveFocusedPositiveCanBeConsumedOnce() {
        val consent = DownloadDialogConsent()
        val old = Any()
        val shown = Any()
        assertFalse(consent.take(old, shown, true, true, true, true))
        assertFalse(consent.take(shown, null, true, true, true, true))
        assertFalse(consent.take(shown, shown, false, true, true, true))
        assertFalse(consent.take(shown, shown, true, false, true, true))
        assertFalse(consent.take(shown, shown, true, true, false, true))
        assertTrue(consent.take(shown, shown, true, true, true, true))
        assertFalse(consent.take(shown, shown, true, true, true, true))
        assertFalse(consent.take(shown, shown, true, true, true, false))
    }

    @Test fun actualCancellationMayCloseWindowButCannotRejectAfterReplacedOrHidden() {
        val consent = DownloadDialogConsent()
        val shown = Any()
        assertFalse(consent.take(shown, Any(), true, false, false, false))
        assertFalse(consent.take(shown, null, true, false, false, false))
        assertFalse(consent.take(shown, shown, false, false, false, false))
        assertTrue(consent.take(shown, shown, true, false, false, false))
        assertFalse(consent.take(shown, shown, true, true, true, true))
    }
}
