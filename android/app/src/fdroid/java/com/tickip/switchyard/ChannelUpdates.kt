package com.tickip.switchyard

import android.app.Activity
import android.content.Intent
import android.view.View

/** Store distribution: no updater, installer, network requests or update-intent handling. */
@Suppress("UNUSED_PARAMETER")
internal class ChannelUpdates(activity: Activity, prefs: Prefs) {
    fun onCreate(rebuilt: Boolean) = Unit
    fun onResume() = Unit
    fun onDestroy() = Unit
    fun rebind(replace: (Int) -> View) = Unit
    fun takeIntent(intent: Intent) = Unit
}

@Suppress("UNUSED_PARAMETER")
internal fun Activity.setUpChannelSettings(prefs: Prefs) = Unit
