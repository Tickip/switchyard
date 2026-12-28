package com.tickip.switchyard

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Insets
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController

/**
 * Stage A edge-to-edge for platform Activities on API 30+. The native content
 * stays in the safe rectangle; the root paints behind the bars. MainActivity's
 * fullscreen_surface is a sibling of this content and never receives padding.
 *
 * Install once on stable root/content views; native chrome rebind changes only
 * their children. No WebView is detached, reloaded or recreated here.
 */
internal class EdgeWindow private constructor(
    private val activity: Activity,
    private val root: View,
    private val content: View,
    private val onGestureMargins: (EdgeSides) -> Unit,
) {
    private val base = EdgeSides(content.paddingLeft, content.paddingTop, content.paddingRight, content.paddingBottom)
    private val background = Backdrop()
    private var lastContent: EdgeSides? = null
    private var lastGestures: EdgeSides? = null

    companion object {
        fun attach(activity: Activity, root: View, content: View = root,
                   onGestureMargins: (EdgeSides) -> Unit = {}): EdgeWindow? {
            if (Build.VERSION.SDK_INT < 30) return null // API 29 retains its classic window.
            return EdgeWindow(activity, root, content, onGestureMargins).also { it.install() }
        }
    }

    @Suppress("DEPRECATION") // Explicit opt-in before changing targetSdk; the platform enforces it later.
    private fun install() {
        if (Build.VERSION.SDK_INT < 30) return
        activity.window.setDecorFitsSystemWindows(false)
        root.background = background
        refreshColours()
        root.setOnApplyWindowInsetsListener { _, insets ->
            // Keep normal content stable even while its fullscreen sibling has
            // temporarily hidden the bars. IME is the visible inset only.
            val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()).edges()
            val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout()).edges()
            val ime = insets.getInsets(WindowInsets.Type.ime()).edges()
            val area = EdgeGeometry.content(bars, cutout, ime)
            if (area != lastContent) {
                lastContent = area
                content.setPadding(base.left + area.left, base.top + area.top,
                    base.right + area.right, base.bottom + area.bottom)
            }
            background.statusHeight = maxOf(bars.top, cutout.top)
            val gestures = EdgeGeometry.gestureMargins(
                insets.getInsets(WindowInsets.Type.systemGestures()).edges(),
                insets.getInsets(WindowInsets.Type.mandatorySystemGestures()).edges(), area)
            if (gestures != lastGestures) {
                lastGestures = gestures
                onGestureMargins(gestures)
            }
            // Main's fullscreen sibling receives the original insets. Normal
            // content is already physically inset; avoid applying them again.
            if (root === content) WindowInsets.CONSUMED else insets
        }
        if (root !== content) content.setOnApplyWindowInsetsListener { _, _ -> WindowInsets.CONSUMED }
        root.requestApplyInsets()
    }

    @Suppress("DEPRECATION")
    fun refreshColours() {
        if (Build.VERSION.SDK_INT < 30) return
        background.body = activity.getColor(R.color.bg)
        background.status = activity.getColor(R.color.surface)
        // API 35+ may ignore these colours for enforced edge-to-edge; the
        // root's backdrop is the real colour source. Keep platform nav contrast
        // enforcement on for three-button navigation.
        activity.window.statusBarColor = Color.TRANSPARENT
        activity.window.navigationBarColor = Color.TRANSPARENT
        val light = activity.resources.getBoolean(R.bool.light_bars)
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        activity.window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
    }

    private fun Insets.edges() = EdgeSides(left, top, right, bottom)

    /** Stable drawable behind the status/cutout area and the navigation bar. */
    private class Backdrop : Drawable() {
        private val paint = Paint()
        var body = Color.BLACK
            set(value) { field = value; invalidateSelf() }
        var status = Color.BLACK
            set(value) { field = value; invalidateSelf() }
        var statusHeight = 0
            set(value) { if (field != value) { field = value; invalidateSelf() } }

        override fun draw(canvas: Canvas) {
            paint.color = body
            canvas.drawRect(bounds, paint)
            if (statusHeight > 0) {
                paint.color = status
                canvas.drawRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(),
                    minOf(bounds.bottom, bounds.top + statusHeight).toFloat(), paint)
            }
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Drawable contract")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
