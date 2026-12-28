package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class WideLayoutTest {
    @Test fun thresholdUsesAvailablePixelsNotRawScreenSize() {
        assertFalse(WideLayout.usesPane(839, 0, 0, 1f))
        assertTrue(WideLayout.usesPane(840, 0, 0, 1f))
        assertFalse(WideLayout.usesPane(900, 40, 21, 1f))
        assertTrue(WideLayout.usesPane(900, 40, 20, 1f))
        assertFalse(WideLayout.usesPane(1679, 0, 0, 2f))
        assertTrue(WideLayout.usesPane(1680, 0, 0, 2f))
    }

    @Test fun invalidGeometryFailsClosedAndPaneLeavesDetailRoom() {
        assertFalse(WideLayout.usesPane(0, 0, 0, 1f))
        assertFalse(WideLayout.usesPane(2000, 1000, 1000, 1f))
        assertFalse(WideLayout.usesPane(2000, 0, 0, Float.NaN))
        assertFalse(WideLayout.usesPane(2000, 0, 0, 0f))
        assertTrue(WideLayout.MIN_WIDTH_DP - WideLayout.PANE_WIDTH_DP >= 500)
    }
}
