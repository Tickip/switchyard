package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog

/** "Open it?" before a page leads to another site. One box at a time; [LinkGate] decides when. */
class LinkPrompter(private val activity: Activity) {
    private var dialog: AlertDialog? = null
    val isUp: Boolean get() = dialog != null

    /** [to] is the other site's name, or null for the browser. */
    fun ask(from: String, to: String?, url: String, open: () -> Unit) {
        if (dialog != null || activity.isFinishing) return
        dialog = AlertDialog.Builder(activity)
            .setTitle(if (to != null) activity.getString(R.string.link_title, to) else activity.getString(R.string.link_title_outside))
            .setMessage(
                if (to != null) activity.getString(R.string.link_text, from, to, url)
                else activity.getString(R.string.link_text_outside, from, url),
            )
            .setPositiveButton(R.string.link_open) { _, _ -> dialog = null; open() }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { dialog = null }
            .show()
    }

    fun hide() {
        dialog?.dismiss()
        dialog = null
    }
}
