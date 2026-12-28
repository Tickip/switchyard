package com.tickip.switchyard

/** A deferred refresh belongs to one navigation; its callback and timeout can each arrive late. */
internal class DeferredNavigation {
    private var serial = 0L
    var pending = false
        private set

    fun cancel() {
        pending = false
        serial++
    }

    fun begin(): Long {
        pending = true
        return ++serial
    }

    /** Only one callback for the current refresh may act, and never after replacement. */
    fun take(expected: Long): Boolean {
        if (!pending || expected != serial) return false
        cancel()
        return true
    }
}
