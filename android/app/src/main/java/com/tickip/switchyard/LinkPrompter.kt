package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.text.format.Formatter

/** The boxes a page can bring up: "Open it?" before it leads to another site ([LinkGate] decides when), whether it may show notifications, and whether it may save a file ([DownloadGate]). One at a time. */
class LinkPrompter(private val activity: Activity) {
    private var dialog: AlertDialog? = null
    val isUp: Boolean get() = dialog != null

    /** [to] is the other site's name, or null for the browser. */
    fun ask(from: String, to: String?, url: String, open: () -> Unit) = show(
        AlertDialog.Builder(activity)
            .setTitle(if (to != null) activity.getString(R.string.link_title, activity.displayLabel(to)) else activity.getString(R.string.link_title_outside))
            .setMessage(
                if (to != null) activity.getString(R.string.link_text, activity.displayLabel(from), activity.displayLabel(to), activity.displayAddress(url))
                else activity.getString(R.string.link_text_outside, activity.displayLabel(from), activity.displayAddress(url)),
            )
            .setPositiveButton(R.string.link_open) { _, _ -> dialog = null; open() }
            .setNegativeButton(R.string.cancel, null),
    )

    /** [done] gets null when the box was closed without an answer. */
    fun askNotes(site: Site, done: (NotePermission?) -> Unit) {
        var answer: NotePermission? = null
        show(
            AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.notes_title, activity.displayLabel(site.name)))
                .setMessage(activity.getString(R.string.notes_text, activity.displayLabel(site.name), activity.displayAddress(Address.parse(site.url)!!.base)))
                .setPositiveButton(R.string.notes_allow) { _, _ -> answer = NotePermission.ALLOWED }
                .setNegativeButton(R.string.notes_block) { _, _ -> answer = NotePermission.BLOCKED },
        ) { done(answer) }
    }

    /** [answer] isn't called when the box is only taken away. */
    fun askDownload(site: Site, file: FileOffer, active: () -> Boolean, answer: (Boolean) -> Unit) {
        val consent = DownloadDialogConsent()
        fun deliver(candidate: DialogInterface, yes: Boolean) {
            val live = dialog
            if (consent.take(candidate, live, active() && !activity.isFinishing && !activity.isDestroyed,
                    live?.isShowing == true, live?.window?.decorView?.hasWindowFocus() == true, yes)) {
                answer(yes)
            }
        }
        val size = if (file.size > 0) Formatter.formatShortFileSize(activity, file.size) else activity.getString(R.string.download_size_unknown)
        val text = activity.getString(R.string.download_ask_text, activity.displayLabel(site.name), activity.displayLabel(file.name), size, activity.displayAddress(file.from))
        show(
            AlertDialog.Builder(activity)
                .setTitle(when (file.pictureShare) {
                    true -> R.string.picture_confirm_share_title
                    false -> R.string.picture_confirm_save_title
                    null -> if (file.installable) R.string.download_ask_app_title else R.string.download_ask_title
                })
                .setMessage(buildString {
                    append(text)
                    if (file.installable) append("\n\n").append(activity.getString(R.string.download_ask_app_text))
                    file.pictureShare?.let { share ->
                        append("\n\n").append(activity.getString(
                            if (share) R.string.picture_confirm_share else R.string.picture_confirm_save,
                        ))
                    }
                    if (BuildConfig.STORE_BUILD) append("\n\n").append(activity.getString(R.string.download_store_warning))
                })
                .setPositiveButton(R.string.download_yes) { owner, _ -> deliver(owner, true) }
                .setNegativeButton(R.string.cancel) { owner, _ -> deliver(owner, false) }
                .setOnCancelListener { owner -> deliver(owner, false) },
        )
        dialog?.holdYes()
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
    }

    private fun show(box: AlertDialog.Builder, closed: () -> Unit = {}) {
        if (dialog != null || activity.isFinishing) return closed()
        val next = box.create()
        next.setOnDismissListener {
            if (dialog === it) dialog = null
            closed()
        }
        dialog = next
        next.show()
    }

    fun hide() {
        // Revoke ownership before potentially asynchronous dismissal/cancel callbacks.
        val old = dialog
        dialog = null
        old?.dismiss()
    }
}

/** A box can come up right under a finger that was about to tap the page, so its yes waits a moment. */
fun AlertDialog.holdYes() {
    val yes = getButton(AlertDialog.BUTTON_POSITIVE) ?: return
    yes.isEnabled = false
    yes.postDelayed({ yes.isEnabled = true }, 700)
}
