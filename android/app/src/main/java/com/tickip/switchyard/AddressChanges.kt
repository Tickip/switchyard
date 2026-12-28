package com.tickip.switchyard

/** Preflight every origin-changing list mutation, including redirects and imported lists. */
internal object AddressChanges {
    enum class Refusal { UNSAFE, COLLISION, REVIEW_REQUIRED, SHARED_STORAGE }

    fun refusal(before: List<Site>, after: List<Site>, reviewed: Set<String>, profilesSupported: Boolean): Refusal? {
        val old = before.associateBy { it.id }
        val byOrigin = mutableMapOf<String, MutableList<Site>>()
        for (site in (before + after).distinctBy { it.id to it.url }) {
            for (origin in Address.protectedOrigins(site.url)) byOrigin.getOrPut(origin) { mutableListOf() }.add(site)
        }
        for (site in after) {
            val was = old[site.id]
            if (was?.url == site.url) continue // Preserve an existing quarantined identity verbatim.
            if (!Address.safeNetworkUrl(site.url)) return Refusal.UNSAFE
            val origin = Address.origin(site.url) ?: return Refusal.UNSAFE
            val correcting = was?.requiresAddressReview == true
            if (correcting) {
                if (!profilesSupported) return Refusal.SHARED_STORAGE
                if (site.id !in reviewed || Address.sameOrigin(was?.url, site.url)) return Refusal.REVIEW_REQUIRED
            }
            if (Address.origin(was?.url) != origin && byOrigin[origin].orEmpty().any {
                    it.id != site.id && (correcting || it.requiresAddressReview)
                }) return Refusal.COLLISION
        }
        return null
    }

    /** The identity change, not a pre-checked editor switch, decides the grants. */
    fun clearCorrectedGrants(before: List<Site>, after: List<Site>): List<Site> {
        val old = before.associateBy { it.id }
        return after.map { site ->
            val was = old[site.id]
            if (was?.requiresAddressReview == true && was.url != site.url)
                site.copy(notes = NotePermission.ASK, httpAccepted = false, identifyApp = false)
            else site
        }
    }

    /** A key typed before reviewing another identity is not consent to bind it to the new one. */
    fun keyForSave(correcting: Boolean, typed: String?): String? = if (correcting) null else typed

    /** An imported file cannot resolve a conflicting quarantined entry implicitly. */
    fun importCollision(before: List<Site>, imported: List<Site>): Boolean {
        val protected = before.filter { it.requiresAddressReview }.flatMap { Address.protectedOrigins(it.url) }.toSet()
        return imported.any { !it.requiresAddressReview && Address.origin(it.url) in protected }
    }

    /** Re-check after the import dialog; unrelated unchanged entries remain usable. */
    fun importTransitionCollision(before: List<Site>, after: List<Site>): Boolean {
        val legacy = before.filter { it.requiresAddressReview }
        val active = after.filterNot { it.requiresAddressReview }
        val newlyActive = active.filter { candidate -> before.none { it.id == candidate.id && it.url == candidate.url } }
        val protected = legacy.flatMap { Address.protectedOrigins(it.url) }.toSet()
        val removed = legacy.filter { old -> after.none { it.id == old.id } }.flatMap { Address.protectedOrigins(it.url) }.toSet()
        return newlyActive.any { Address.origin(it.url) in protected } ||
            active.any { Address.origin(it.url) in removed }
    }
}

internal fun AddressChanges.Refusal.messageRes(): Int = when (this) {
    AddressChanges.Refusal.UNSAFE -> R.string.address_review_invalid
    AddressChanges.Refusal.COLLISION -> R.string.address_review_collision
    AddressChanges.Refusal.REVIEW_REQUIRED -> R.string.address_review_text
    AddressChanges.Refusal.SHARED_STORAGE -> R.string.address_review_unsupported
}
