package com.tickip.switchyard

import android.view.View
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.view.Gravity
import android.widget.TextView

/** A line of text at the bottom of the screen, with an optional button and an × to close it. */
class Bar(private var root: View) {
    private lateinit var text: TextView
    private lateinit var action: Button
    private lateinit var close: Button
    private data class Shown(val message: String, val actionRes: Int?, val onAction: () -> Unit, val onClose: (() -> Unit)?)
    private var shown: Shown? = null
    private var later: Runnable? = null
    private val timer = Handler(Looper.getMainLooper())

    init { bind() }

    /** Keep the operation and its existing dismissal time while updating native colours and text sizes. */
    fun rebind(replacement: View) {
        root = replacement
        bind()
        render()
    }

    private fun bind() {
        text = root.findViewById(R.id.bar_text)
        action = root.findViewById(R.id.bar_action)
        close = root.findViewById(R.id.bar_close)
        val container = root as? LinearLayout
        if (container != null && container.resources.configuration.fontScale >= 1.5f) {
            container.orientation = LinearLayout.VERTICAL
            text.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            val closeParams = close.layoutParams as LinearLayout.LayoutParams
            container.removeView(action)
            container.removeView(close)
            // Keep the two controls on one row, under the full-width message.
            val controls = LinearLayout(root.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(action, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(close, closeParams)
            }
            container.addView(controls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    fun show(message: String, actionRes: Int? = null, onAction: () -> Unit = {}, onClose: (() -> Unit)? = null) {
        cancelTimer()
        shown = Shown(message, actionRes, onAction, onClose)
        render()
    }

    private fun render() {
        val state = shown
        if (state == null) {
            root.visibility = View.GONE
            return
        }
        text.text = state.message
        action.visibility = if (state.actionRes != null) View.VISIBLE else View.GONE
        state.actionRes?.let { action.setText(it) }
        action.setOnClickListener { state.onAction() }
        close.visibility = if (state.onClose != null) View.VISIBLE else View.GONE
        close.setOnClickListener { state.onClose?.invoke() }
        root.visibility = View.VISIBLE
    }

    /** Runs [then] after a few seconds, unless something else is shown first. */
    fun afterAWhile(then: () -> Unit) {
        cancelTimer()
        later = Runnable {
            later = null
            then()
        }.also { timer.postDelayed(it, 4000) }
    }

    fun hide() {
        cancelTimer()
        shown = null
        root.visibility = View.GONE
    }

    fun cancelTimer() {
        later?.let { timer.removeCallbacks(it) }
        later = null
    }
}
