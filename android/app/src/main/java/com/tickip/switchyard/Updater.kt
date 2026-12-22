package com.tickip.switchyard

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.io.File

/** "New version x.y.z available" and the one-tap update, shown on [bar]. */
class Updater(private val activity: Activity, private val prefs: Prefs, private val bar: Bar) {
    /** Sent to Android's "Install unknown apps" screen; carry on when the user comes back. */
    private var waitingForPermission = false

    /** A downloaded, checked APK held back until install permission is given. */
    private var readyApk: File? = null

    private val listener = object : UpdateInstall.Listener {
        override fun onProgress(percent: Int) {
            val text = if (percent < 0) activity.getString(R.string.update_downloading)
            else activity.getString(R.string.update_downloading_percent, percent)
            bar.show(text, R.string.cancel, { UpdateInstall.cancel() })
        }

        override fun onDone(result: UpdateInstall.Result) {
            if (activity.isFinishing || activity.isDestroyed) return
            when (result) {
                is UpdateInstall.Result.Ready -> install(result.file)
                is UpdateInstall.Result.Failed -> offerAgain(result.messageRes)
                UpdateInstall.Result.Cancelled -> showIfNeeded()
            }
        }
    }

    fun onCreate(rebuilt: Boolean) {
        // A fresh start: APKs from earlier updates are no longer needed.
        if (!rebuilt) UpdateInstall.cleanUp(activity)
        showIfNeeded()
        // Re-attaches a download that was running before the screen was rebuilt.
        UpdateInstall.listener = listener
    }

    /** Back in the app: carry on after the install-permission screen, then check, at most once an hour. */
    fun onResume() {
        if (waitingForPermission) {
            waitingForPermission = false
            val apk = readyApk
            readyApk = null
            if (activity.packageManager.canRequestPackageInstalls()) {
                if (apk != null && apk.exists()) install(apk) else start()
                return
            }
        }
        if (!UpdateInstall.isRunning) showIfNeeded()
        val now = System.currentTimeMillis()
        if (!UpdateCheck.isDue(now, prefs.lastUpdateCheck)) return
        prefs.lastUpdateCheck = now
        UpdateCheck.request(prefs) {
            if (!activity.isFinishing && !activity.isDestroyed && !UpdateInstall.isRunning) showIfNeeded()
        }
    }

    fun onDestroy() {
        if (UpdateInstall.listener === listener) UpdateInstall.listener = null
        bar.cancelTimer()
    }

    /** Download, check and install; asks for install permission first if needed. */
    fun start() {
        if (UpdateInstall.isRunning) return
        if (!activity.packageManager.canRequestPackageInstalls()) return askPermission()
        bar.show(activity.getString(R.string.update_downloading), R.string.cancel, { UpdateInstall.cancel() })
        UpdateInstall.start(activity)
    }

    private fun showIfNeeded() {
        val name = prefs.availableVersionName
        if (name != null && UpdateCheck.shouldShow(prefs.availableVersionCode, BuildConfig.VERSION_CODE, prefs.dismissedVersionCode)) {
            bar.show(activity.getString(R.string.update_available, name), R.string.update_download, ::start, ::dismiss)
        } else {
            bar.hide()
        }
    }

    private fun dismiss() {
        prefs.dismissedVersionCode = prefs.availableVersionCode
        bar.hide()
    }

    private fun offerAgain(messageRes: Int) =
        bar.show(activity.getString(messageRes), R.string.update_download, ::start, ::dismiss)

    /** Android's own install screen; the user confirms there (it cannot be skipped for an app from outside a store). */
    private fun install(apk: File) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            readyApk = apk
            return askPermission()
        }
        try {
            activity.startActivity(UpdateInstall.installIntent(activity, apk))
            showIfNeeded()
        } catch (_: Exception) {
            offerAgain(R.string.update_no_installer)
        }
    }

    /** Android asks once per app: "Install unknown apps" for Switchyard. */
    private fun askPermission() {
        Toast.makeText(activity, R.string.update_allow_installs, Toast.LENGTH_LONG).show()
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            waitingForPermission = true
        } catch (_: ActivityNotFoundException) {
            offerAgain(R.string.update_no_installer)
        }
    }
}
