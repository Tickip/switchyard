package com.tickip.switchyard

/**
 * WebView's custom-view callback has no isUserGesture flag. In addition to WebView's own
 * fullscreen policy, require recent native page input, once per gesture. A hidden, closed
 * or replaced page cannot use an old grant; the host checks visibility again at entry.
 */
class FullscreenActivation {
    private var lastInput: Long? = null

    fun onInput(now: Long) { lastInput = now }

    fun clear() { lastInput = null }

    fun consume(now: Long, eligible: Boolean): Boolean {
        val input = lastInput
        lastInput = null
        return eligible && input != null && now >= input && now - input <= INPUT_MS
    }

    companion object {
        private const val INPUT_MS = 5_000L
    }
}
