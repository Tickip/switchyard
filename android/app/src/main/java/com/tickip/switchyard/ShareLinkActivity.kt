package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast

/** Private handoff: the calling Activity must first have obtained explicit approval. */
object SharedOpen {
    const val ACTION = "com.tickip.switchyard.OPEN_APPROVED_SHARE"
    const val EXTRA_TOKEN = "com.tickip.switchyard.SHARE_TOKEN"
    const val EXTRA_NEW_URL = "com.tickip.switchyard.NEW_SHARED_URL"
    val approvals = ShareApprovals(SystemClock::elapsedRealtime)
}

/**
 * The exported share target. Keep it separate from MainActivity so even a rejected share on a
 * cold start cannot load a site. It never forwards the incoming Intent or opens a received URI.
 */
class ShareLinkActivity : Activity() {
    private var dialog: AlertDialog? = null
    private var pending: SharedLink? = null
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Don't replay a stale request after process death, rotation or task history.
        if (savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
            finish()
            return
        }
        val link = incoming(intent)
        if (link == null) {
            say(R.string.share_invalid)
            finish()
            return
        }
        pending = link
        val site = link.site
        val builder = AlertDialog.Builder(this)
            .setTitle(if (site == null) R.string.share_add_title else R.string.share_open_title)
            .setMessage(if (site == null) getString(R.string.share_add_text, displayAddress(link.url))
                else getString(R.string.share_open_text, displayLabel(site.name), displayAddress(link.url)))
            .setPositiveButton(if (site == null) R.string.add_site else R.string.link_open) { _, _ -> confirm(link) }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { dismissed ->
                if (dialog === dismissed) {
                    dialog = null
                    pending = null
                    finish()
                }
            }
        dialog = builder.show().also {
            // Avoid a tap intended for the previous app or a newly appearing overlay.
            it.holdYes()
            it.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        // Leaving the confirmation discards it; no background or restored acceptance.
        pending = null
        val old = dialog
        dialog = null
        old?.dismiss()
        finish()
        super.onPause()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        dialog = null
        pending = null
        super.onDestroy()
    }

    private fun incoming(request: Intent): SharedLink? = try {
        if (request.action != Intent.ACTION_SEND || request.type != "text/plain") null else {
            val clip = request.clipData
            val clips = when {
                clip == null -> null
                clip.itemCount != 1 -> emptyList()
                else -> listOf(clip.getItemAt(0).let { item ->
                    // No content provider, embedded Intent or HTML is dereferenced.
                    if (item.uri != null || item.intent != null || item.htmlText != null) null
                    else item.text?.toString()
                })
            }
            val text = request.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            val other = request.data != null || request.hasExtra(Intent.EXTRA_STREAM) ||
                request.hasExtra(Intent.EXTRA_HTML_TEXT)
            SharedLink.fromPayload(text, clips, other, Prefs(this).sites)
        }
    } catch (_: RuntimeException) {
        // The intent and its parcelled extras are untrusted.
        null
    }

    private fun confirm(link: SharedLink) {
        if (!resumed || pending !== link || isFinishing) return
        pending = null
        dialog = null
        if (!link.stillMatches(Prefs(this).sites)) {
            say(R.string.share_list_changed)
            finish()
            return
        }
        if (link.site == null) {
            // This activity is internal-only. No site is saved until the form is saved.
            startActivity(Intent(this, EditSiteActivity::class.java).putExtra(SharedOpen.EXTRA_NEW_URL, link.url))
        } else {
            val token = SharedOpen.approvals.approve(link) ?: return finish()
            startActivity(Intent(this, MainActivity::class.java).setAction(SharedOpen.ACTION)
                .putExtra(SharedOpen.EXTRA_TOKEN, token))
        }
        finish()
    }

    private fun say(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
