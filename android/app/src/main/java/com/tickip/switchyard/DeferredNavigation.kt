package com.tickip.switchyard

/** A deferred refresh belongs to one navigation; its callback and timeout can each arrive late. */
internal class DeferredNavigation {
    private var serial = 0L
    fun cancel() { serial++ }
    fun begin(): Long = (++serial)

    /** Only one callback for the current refresh may act, and never after replacement. */
    fun take(expected: Long): Boolean {
        if (expected != serial) return false
        cancel()
        return true
    }
}
