package com.tickip.switchyard

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.Switch
import android.widget.TextView

/** Only the GitHub distribution can check for and install its own updates. */
internal class ChannelUpdates(activity: Activity, prefs: Prefs) {
    private val updater = Updater(activity, prefs, Bar(activity.findViewById(R.id.update_bar)))

    fun onCreate(rebuilt: Boolean) = updater.onCreate(rebuilt)
    fun onResume() = updater.onResume()
    fun onDestroy() = updater.onDestroy()
    fun rebind(replace: (Int) -> View) = updater.rebind(replace(R.id.update_bar))

    fun takeIntent(intent: Intent) {
        if (intent.action == ACTION_INSTALL_UPDATE && UpdateInstall.requested) {
            UpdateInstall.requested = false
            updater.start()
        }
    }

    companion object {
        const val ACTION_INSTALL_UPDATE = "com.tickip.switchyard.INSTALL_UPDATE"
    }
}

internal fun Activity.setUpChannelSettings(prefs: Prefs) {
    val automatic = findViewById<Switch>(R.id.automatic_updates)
    automatic.isChecked = prefs.automaticUpdateChecks
    automatic.setOnCheckedChangeListener { _, enabled ->
        prefs.automaticUpdateChecks = enabled
    }
    val check = findViewById<Button>(R.id.check_updates)
    val status = findViewById<TextView>(R.id.update_status)
    val updateNow = findViewById<Button>(R.id.update_now)

    fun offer(name: String) {
        status.text = getString(R.string.update_available, name)
        status.visibility = View.VISIBLE
        updateNow.visibility = View.VISIBLE
    }

    // Already known from an earlier check (even if its bar was dismissed).
    val known = prefs.availableVersionName
    if (known != null && prefs.availableVersionCode > BuildConfig.VERSION_CODE) offer(known)

    updateNow.setOnClickListener {
        UpdateInstall.requested = true
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(ChannelUpdates.ACTION_INSTALL_UPDATE)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    // A manual check: no hourly limit, and a dismissed version comes back.
    check.setOnClickListener {
        check.isEnabled = false
        updateNow.visibility = View.GONE
        status.text = getString(R.string.update_checking)
        status.visibility = View.VISIBLE
        UpdateCheck.request(prefs, manual = true) { remote ->
            if (isFinishing || isDestroyed) return@request
            check.isEnabled = true
            when {
                remote == null -> status.text = getString(R.string.update_check_failed)
                remote.versionCode > BuildConfig.VERSION_CODE -> {
                    prefs.dismissedVersionCode = 0
                    offer(remote.versionName)
                }
                else -> status.text = getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME)
            }
        }
    }
}
