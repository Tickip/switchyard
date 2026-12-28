package com.tickip.switchyard

import android.content.pm.ActivityInfo

/** Configuration changes that require freshly inflated native theme/text resources. */
internal object NativeChrome {
    const val REBIND = ActivityInfo.CONFIG_UI_MODE or ActivityInfo.CONFIG_FONT_SCALE or
        ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT or ActivityInfo.CONFIG_LOCALE or
        ActivityInfo.CONFIG_LAYOUT_DIRECTION or ActivityInfo.CONFIG_DENSITY

    fun needsRebind(changed: Int): Boolean = changed and REBIND != 0
}
