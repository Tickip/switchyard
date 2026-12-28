package com.tickip.switchyard

/**
 * Block both identities before any durable correction writes. An uncertain
 * memory/disk snapshot cannot be trusted for the rest of this process.
 */
internal class AddressReviewGuard {
    private data class Held(val origins: Set<String>, val uncertain: Boolean)
    @Volatile private var held = emptyMap<String, Held>()

    @Synchronized fun begin(id: String, origins: Set<String>): Boolean {
        if (id in held || held.values.any { it.uncertain }) return false
        held = held + (id to Held(origins.toSet(), false))
        return true
    }

    @Synchronized fun finish(id: String, result: ResetWrite.Result) {
        val entry = held[id] ?: return
        if (entry.uncertain) return // Rest-of-process tombstone is irreversible.
        if (result == ResetWrite.Result.UNCERTAIN) held = held + (id to entry.copy(uncertain = true))
        else held = held - id
    }

    fun blocks(id: String): Boolean = id in held
    fun blocksOrigin(origin: String?): Boolean = origin != null && held.values.any { origin in it.origins }
    val uncertain: Boolean get() = held.values.any { it.uncertain }
}

internal val AddressReviews = AddressReviewGuard()
