package com.tickip.switchyard

import android.app.Application

class SwitchyardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Reporting is best effort and must not prevent normal startup.
        runCatching { LocalCrashReports.install(this) }
        // Before any screen: every site has its storage name, also in a list saved by an older version.
        val prefs = Prefs(this)
        // The previous process has ended. Only the durable local list can authorize
        // deletion of an old decorative image, never a just-applied in-memory edit.
        prefs.startupIconFiles()?.let { SiteIcons.keepOnly(this, it) }
        prefs.fillInStorage()
        // Normally still there; Android drops it when the app is stopped by force.
        Alerts.schedule(this, prefs.sites)
    }
}
