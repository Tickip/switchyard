package com.tickip.switchyard

import android.app.Application

class SwitchyardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Before any screen: every site has its storage name, also in a list saved by an older version.
        Prefs(this).fillInStorage()
    }
}
