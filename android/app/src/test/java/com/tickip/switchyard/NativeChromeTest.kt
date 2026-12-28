package com.tickip.switchyard

import android.content.pm.ActivityInfo
import org.junit.Assert.*
import org.junit.Test

class NativeChromeTest {
    @Test fun nativeResourceChangesRebindChromeWhileWindowSizeChangesDoNot() {
        for (flag in listOf(ActivityInfo.CONFIG_UI_MODE, ActivityInfo.CONFIG_FONT_SCALE,
            ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT, ActivityInfo.CONFIG_LOCALE, ActivityInfo.CONFIG_LAYOUT_DIRECTION,
            ActivityInfo.CONFIG_DENSITY)) assertTrue(NativeChrome.needsRebind(flag))
        assertFalse(NativeChrome.needsRebind(0))
        assertFalse(NativeChrome.needsRebind(ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_KEYBOARD_HIDDEN))
        assertTrue(NativeChrome.needsRebind(ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_UI_MODE))
    }
}
