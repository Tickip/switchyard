package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog

/** The boxes a page can bring up: "Open it?" before it leads to another site ([LinkGate] decides when), and whether it may show notifications. One at a time. */
class LinkPrompter(private val activity: Activity) {
    private var dialog: AlertDialog? = null
    val isUp: Boolean get() = dialog != null

    /** [to] is the other site's name, or null for the browser. */
    fun ask(from: String, to: String?, url: String, open: () -> Unit) = show(
        AlertDialog.Builder(activity)
            .setTitle(if (to != null) activity.getString(R.string.link_title, to) else activity.getString(R.string.link_title_outside))
            .setMessage(
                if (to != null) activity.getString(R.string.link_text, from, to, url)
                else activity.getString(R.string.link_text_outside, from, url),
            )
            .setPositiveButton(R.string.link_open) { _, _ -> dialog = null; open() }
            .setNegativeButton(R.string.cancel, null),
    )

    /** [done] gets null when the box was closed without an answer. */
    fun askNotes(site: Site, done: (NotePermission?) -> Unit) {
        var answer: NotePermission? = null
        show(
            AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.notes_title, site.name))
                .setMessage(activity.getString(R.string.notes_text, site.name, Address.parse(site.url)!!.base))
                .setPositiveButton(R.string.notes_allow) { _, _ -> answer = NotePermission.ALLOWED }
                .setNegativeButton(R.string.notes_block) { _, _ -> answer = NotePermission.BLOCKED },
        ) { done(answer) }
    }

    private fun show(box: AlertDialog.Builder, closed: () -> Unit = {}) {
        if (dialog != null || activity.isFinishing) return closed()
        dialog = box
            .setOnDismissListener {
                if (dialog === it) dialog = null
                closed()
            }
            .show()
    }

    fun hide() {
        dialog?.dismiss()
        dialog = null
    }
}
