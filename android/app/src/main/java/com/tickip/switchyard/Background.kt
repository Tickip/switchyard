package com.tickip.switchyard

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.webkit.WebView

/**
 * Keeps the app running after it leaves the screen, for the loaded sites the user chose that
 * for. Android wants a permanent notification for this; it names them and has a Stop button. Main thread.
 */
class Background : Service() {
    companion object {
        private const val CHANNEL = "background"
        private const val NOTE = 9
        private const val ACTION_STOP = "com.tickip.switchyard.STOP_BACKGROUND"

        /** Told whenever [isOn] changes. */
        var listener: (() -> Unit)? = null

        private var service: Background? = null
        private var names = emptyList<String>()
        private var stopped = false

        val isOn: Boolean get() = service != null

        /** "Stop" lasts until the user comes back to the app. */
        fun allowAgain() { stopped = false }

        /** [sites] are the names of what should go on. It can only be started while the app is [onScreen]. */
        fun keep(context: Context, sites: List<String>, onScreen: Boolean) {
            val changed = names != sites
            names = sites
            val running = service
            when {
                sites.isEmpty() -> if (changed || running != null) context.stopService(Intent(context, Background::class.java))
                running != null -> if (changed) running.notes.notify(NOTE, running.note())
                // Not startForegroundService: that ends the app if the service is stopped again right away.
                onScreen && !stopped -> try {
                    context.startService(Intent(context, Background::class.java))
                } catch (_: IllegalStateException) {
                    // The app just left the screen after all. The next time it is opened starts it.
                }
            }
        }
    }

    private val notes by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopped = true
        if (stopped || names.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (service === this) return START_NOT_STICKY
        notes.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_background), NotificationManager.IMPORTANCE_LOW))
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTE, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTE, note())
        } catch (_: IllegalStateException) {
            stopSelf() // Too late: the app left the screen in the meantime.
            return START_NOT_STICKY
        }
        service = this
        listener?.invoke()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (service === this) {
            service = null
            listener?.invoke()
        }
        super.onDestroy()
    }

    private fun note(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setIdentifier(CHANNEL), flags)
        val stop = PendingIntent.getService(this, 0, Intent(this, Background::class.java).setAction(ACTION_STOP), flags)
        fun builder() = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_switch)
            .setColor(getColor(R.color.accent))
            .setContentTitle(getString(R.string.background_title))
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_switch), getString(R.string.background_stop), stop).build())
        val text = names.joinToString(", ") { displayLabel(it) }
        return builder()
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(builder().build())
            .build()
    }
}

/**
 * A web view that can go on while it is out of sight. The browser engine freezes a page about a
 * minute after its window is hidden, also while the app itself keeps running; see [RunRule].
 */
@SuppressLint("ViewConstructor")
class SiteWebView(context: Context) : WebView(context) {
    private var runs = false

    fun setRuns(value: Boolean) {
        runs = value
        super.onWindowVisibilityChanged(if (value) VISIBLE else windowVisibility)
        if (value) onResume() else onPause()
    }

    override fun onWindowVisibilityChanged(visibility: Int) = super.onWindowVisibilityChanged(if (runs) VISIBLE else visibility)
}
