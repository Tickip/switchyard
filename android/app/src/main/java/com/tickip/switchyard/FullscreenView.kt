package com.tickip.switchyard

import android.app.Activity
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.widget.FrameLayout

/** One native fullscreen surface, owned by exactly one visible site's current document. */
@Suppress("DEPRECATION") // API 29 uses the old system UI flags; API 30+ uses insets.
class FullscreenView(private val activity: Activity, private val content: View, private val surface: FrameLayout) {

    private data class Bars(
        val legacyUi: Int,
        val hadFullscreenFlag: Boolean,
        val modern: Boolean,
        val behavior: Int?,
        val statusVisible: Boolean,
        val navigationVisible: Boolean,
    )

    private data class Session(
        val tab: SiteTab,
        val generation: Long,
        val view: View,
        val callback: WebChromeClient.CustomViewCallback,
        val bars: Bars,
        val originalVisibility: Int,
    )

    private var session: Session? = null
    val isShowing: Boolean get() = session != null

    fun show(tab: SiteTab, view: View, callback: WebChromeClient.CustomViewCallback): Boolean {
        if (session != null || view.parent != null) return false
        val bars = readBars()
        val oldVisibility = content.visibility
        surface.addView(view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER,
        ))
        session = Session(tab, tab.pageToolsGeneration, view, callback, bars, oldVisibility)
        // Keep the same WebView and document alive, but hide every app control and underlying
        // content (including from accessibility traversal) until this separate view is removed.
        content.visibility = View.INVISIBLE
        surface.visibility = View.VISIBLE
        if (!view.requestFocus()) surface.requestFocus()
        hideBars(bars)
        return true
    }

    fun documentChanged(tab: SiteTab): Boolean = session?.let {
        it.tab === tab && (it.generation != tab.pageToolsGeneration || tab.problem != null)
    } == true

    /**
     * A late hide from another tab must not disturb the current one. A browser-initiated
     * exit already ended fullscreen; do not send its callback back. On renderer loss
     * also skip the dead callback, while always restoring the app and system bars.
     */
    fun hide(owner: SiteTab? = null, notifyBrowser: Boolean = true): Boolean {
        val current = session ?: return false
        if (owner != null && current.tab !== owner) return false
        session = null // Clear first: callback may synchronously invoke onHideCustomView.
        surface.removeView(current.view)
        surface.visibility = View.GONE
        content.visibility = current.originalVisibility
        restoreBars(current.bars)
        if (notifyBrowser) current.callback.onCustomViewHidden()
        return true
    }

    private fun readBars(): Bars {
        val window = activity.window
        val decor = window.decorView
        val fullscreen = window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController
            if (controller != null) {
                val insets = decor.rootWindowInsets
                return Bars(decor.systemUiVisibility, fullscreen, true, controller.systemBarsBehavior,
                    insets?.isVisible(WindowInsets.Type.statusBars()) ?: true,
                    insets?.isVisible(WindowInsets.Type.navigationBars()) ?: true)
            }
        }
        return Bars(decor.systemUiVisibility, fullscreen, false, null, true, true)
    }

    private fun hideBars(bars: Bars) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= 30 && bars.modern) {
            window.insetsController?.let {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.decorView.systemUiVisibility = bars.legacyUi or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun restoreBars(bars: Bars) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= 30 && bars.modern) {
            window.insetsController?.let {
                bars.behavior?.let { old -> it.systemBarsBehavior = old }
                val status = WindowInsets.Type.statusBars()
                val navigation = WindowInsets.Type.navigationBars()
                if (bars.statusVisible) it.show(status) else it.hide(status)
                if (bars.navigationVisible) it.show(navigation) else it.hide(navigation)
            }
        } else {
            if (bars.hadFullscreenFlag) window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.decorView.systemUiVisibility = bars.legacyUi
        }
    }
}
