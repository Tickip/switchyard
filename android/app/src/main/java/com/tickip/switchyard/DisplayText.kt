package com.tickip.switchyard

import android.content.Context
import android.text.BidiFormatter
import android.text.TextDirectionHeuristics

/**
 * Display-only isolation for user/site text in localized sentences. Never use these
 * strings for routing, editing, copying, export, login identity, or browser intents.
 */
internal object DisplayText {
    // Directional controls supplied by a page or saved name/address must not be
    // able to counteract the app's isolation. Show them visibly, not silently drop them.
    fun visibleControls(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\u061C', '\u200E', '\u200F', in '\u202A'..'\u202E', in '\u2066'..'\u2069' ->
                    append("\\u").append(ch.code.toString(16).uppercase().padStart(4, '0'))
                else -> append(ch)
            }
        }
    }
}

private fun Context.bidi() = BidiFormatter.getInstance(resources.configuration.locales[0])

/** URL syntax is left-to-right, even in Arabic or Hebrew prose. */
internal fun Context.displayAddress(value: String?): String {
    val safe = DisplayText.visibleControls(value.orEmpty())
    return bidi().unicodeWrap(safe, TextDirectionHeuristics.LTR) ?: safe
}

/** Names, labels and filenames can belong to either writing direction. */
internal fun Context.displayLabel(value: String?): String {
    val safe = DisplayText.visibleControls(value.orEmpty())
    return bidi().unicodeWrap(safe) ?: safe
}
