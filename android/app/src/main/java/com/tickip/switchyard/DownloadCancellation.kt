package com.tickip.switchyard

import java.util.concurrent.atomic.AtomicReference

internal class DownloadCancelled : Exception()

/**
 * Cancellation and final MediaStore promotion claim one ordered boundary.
 * Cancellation before the claim prevents visibility. After the claim, the
 * provider transaction may complete; cancellation still suppresses any
 * share callback. Never hold a lock across Binder or block the UI on a
 * provider transaction.
 */
internal class DownloadCancellation {
    private enum class State {
        PENDING, PROMOTING, FINISHED, CANCELLED, PROMOTING_CANCELLED, FINISHED_CANCELLED
    }

    private val state = AtomicReference(State.PENDING)
    val cancelled: Boolean get() = when (state.get()) {
        State.CANCELLED, State.PROMOTING_CANCELLED, State.FINISHED_CANCELLED -> true
        else -> false
    }

    fun checkpoint() { if (cancelled) throw DownloadCancelled() }

    fun cancel() {
        while (true) {
            val before = state.get()
            val after = when (before) {
                State.PENDING -> State.CANCELLED
                State.PROMOTING -> State.PROMOTING_CANCELLED
                State.FINISHED -> State.FINISHED_CANCELLED
                else -> return
            }
            if (state.compareAndSet(before, after)) return
        }
    }

    fun promote(action: () -> Unit): Boolean {
        // This CAS, immediately before the provider call, is the only
        // authorization to promote. A prior cancel wins atomically.
        if (!state.compareAndSet(State.PENDING, State.PROMOTING)) return false
        try {
            action()
        } finally {
            // The claim is single use even if the provider throws. A cancel
            // concurrent with the provider call is never lost.
            if (!state.compareAndSet(State.PROMOTING, State.FINISHED)) {
                state.compareAndSet(State.PROMOTING_CANCELLED, State.FINISHED_CANCELLED)
            }
        }
        return true
    }
}
