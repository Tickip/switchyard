package com.tickip.switchyard

/** Single UI-thread answer from the exact still-owned native consent dialog.
 * Positive answers additionally require the dialog's own showing/focused
 * window. The underlying Activity correctly lacks focus while it is modal.
 * Android may deliver Back/outside cancellation as the window closes, so a
 * negative answer requires exact active ownership but not window focus.
 */
internal class DownloadDialogConsent {
    private var answered = false

    fun take(candidate: Any, current: Any?, active: Boolean, showing: Boolean,
             focused: Boolean, yes: Boolean): Boolean {
        if (answered || candidate !== current || !active || (yes && (!showing || !focused))) return false
        answered = true
        return true
    }
}
