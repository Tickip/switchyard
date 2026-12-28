package com.tickip.switchyard

/**
 * WebView custom-view callbacks have no isUserGesture flag. Require recent native
 * page input, or explicit native confirmation for the next request. Both are
 * one-use and bound to the particular tab and current document/address.
 */
class FullscreenActivation {
    private data class Grant(val at: Long, val generation: Long, val address: String)
    private var input: Grant? = null
    private var confirmed: Grant? = null

    fun onInput(now: Long, generation: Long, address: String) {
        input = Grant(now, generation, address)
    }

    /** Only the native page menu issues this, never a web message or page script. */
    fun confirmNext(now: Long, generation: Long, address: String) {
        clear()
        confirmed = Grant(now, generation, address)
    }

    /** A scroll or cancelled gesture is not input; a separate explicit grant is unaffected. */
    fun clearInput() { input = null }

    fun clear() {
        input = null
        confirmed = null
    }

    fun consume(now: Long, eligible: Boolean, generation: Long, address: String?): Boolean {
        fun valid(grant: Grant?, limit: Long) =
            grant != null && grant.generation == generation && grant.address == address &&
                now >= grant.at && now - grant.at <= limit
        val allowed = eligible && (valid(input, INPUT_MS) || valid(confirmed, CONFIRM_MS))
        // A rejected or successful request alike spends every grant.
        clear()
        return allowed
    }

    companion object {
        private const val INPUT_MS = 5_000L
        private const val CONFIRM_MS = 20_000L
    }
}
