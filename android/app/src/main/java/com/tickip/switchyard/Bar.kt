package com.tickip.switchyard

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.view.Gravity
import android.widget.TextView

/** A line of text at the bottom of the screen, with an optional button and an × to close it. */
class Bar(private val root: View) {
    private val text: TextView = root.findViewById(R.id.bar_text)
    private val action: Button = root.findViewById(R.id.bar_action)
    private val close: Button = root.findViewById(R.id.bar_close)
    private var later: Runnable? = null

    init {
        if (root is LinearLayout && root.resources.configuration.fontScale >= 1.5f) {
            root.orientation = LinearLayout.VERTICAL
            text.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            val closeParams = close.layoutParams as LinearLayout.LayoutParams
            root.removeView(action)
            root.removeView(close)
            // Keep the two controls on one row, under the full-width message.
            val controls = LinearLayout(root.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(action, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(close, closeParams)
            }
            root.addView(controls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    fun show(message: String, actionRes: Int? = null, onAction: () -> Unit = {}, onClose: (() -> Unit)? = null) {
        cancelTimer()
        text.text = message
        action.visibility = if (actionRes != null) View.VISIBLE else View.GONE
        if (actionRes != null) action.setText(actionRes)
        action.setOnClickListener { onAction() }
        close.visibility = if (onClose != null) View.VISIBLE else View.GONE
        close.setOnClickListener { onClose?.invoke() }
        root.visibility = View.VISIBLE
    }

    /** Runs [then] after a few seconds, unless something else is shown first. */
    fun afterAWhile(then: () -> Unit) {
        cancelTimer()
        later = Runnable(then).also { root.postDelayed(it, 4000) }
    }

    fun hide() {
        cancelTimer()
        root.visibility = View.GONE
    }

    fun cancelTimer() {
        later?.let { root.removeCallbacks(it) }
        later = null
    }
}
