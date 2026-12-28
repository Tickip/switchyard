package com.tickip.switchyard

/** One committed Back event consumes the first applicable action in its owning window. */
internal object BackOrder {
    fun owns(active: Boolean, focused: Boolean, rebinding: Boolean, modal: Boolean): Boolean =
        active && focused && !rebinding && !modal

    fun invoke(owned: Boolean, imeVisible: Boolean, hideIme: () -> Unit, fullscreen: () -> Boolean,
               healthyPage: () -> Boolean, find: () -> Boolean, history: () -> Boolean,
               background: () -> Unit, pane: () -> Boolean = { false }) {
        if (!owned) return
        // The normal platform/IME dispatcher has priority. If it delivered a
        // commit while an IME inset is still visible, never navigate the page.
        if (imeVisible) { hideIme(); return }
        if (fullscreen()) return
        // A focussed non-modal master pane owns its Back before the detail's
        // find mode, history or task-root behavior.
        if (pane()) return
        // A notice or a replaced/hidden WebView must never receive Back.
        // The app keeps its root behavior instead of acting behind the notice.
        if (healthyPage()) {
            if (find()) return
            if (history()) return
        }
        background()
    }
}
