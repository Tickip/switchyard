package com.tickip.switchyard

internal class DownloadCancelled : Exception()

/**
 * Cancellation and final MediaStore promotion form one ordered boundary.
 * A cancellation before promotion prevents visibility. If publication has
 * already entered its short provider transaction, it completes first; a
 * later cancel still suppresses any share callback.
 */
internal class DownloadCancellation {
    @Volatile var cancelled = false
        private set

    fun checkpoint() { if (cancelled) throw DownloadCancelled() }

    @Synchronized fun cancel() { cancelled = true }

    @Synchronized fun promote(action: () -> Unit): Boolean {
        if (cancelled) return false
        action()
        return true
    }
}
