package com.tickip.switchyard

/** Preflight every origin-changing list mutation, including redirects and imported lists. */
internal object AddressChanges {
    enum class Refusal { UNSAFE, COLLISION, REVIEW_REQUIRED, SHARED_STORAGE, AMBIGUOUS_CREDENTIAL }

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
                val all = before + after
                // Feed-key owners use a delimiter; a malformed overlapping ID
                // must never authorize guessing which encrypted keys to erase.
                if (site.id.isEmpty() || '|' in site.id || all.any {
                        it.id != site.id && it.id.startsWith(site.id + "|")
                    }) return Refusal.AMBIGUOUS_CREDENTIAL
                val to = Address.parse(site.url) ?: return Refusal.UNSAFE
                // The existing LoginScope has no scheme. Do not clear or
                // reactivate another saved entry's same host/port credentials,
                // even if one endpoint is HTTPS and the other HTTP.
                if (all.any { other ->
                        other.id != site.id && Address.protectedOrigins(other.url).any { origin ->
                            Address.parse(origin)?.let { it.host == to.host && it.port == to.port } == true
                        }
                    }) return Refusal.COLLISION
                // Where the bounded parser cannot establish another legacy
                // endpoint's canonical identity at this port, do not guess
                // whether a destination credential has another owner.
                if (all.any { other ->
                        other.id != site.id && other.requiresAddressReview &&
                            Address.protectedOrigins(other.url).size < 2 &&
                            Address.parse(other.url)?.port == to.port
                    }) return Refusal.AMBIGUOUS_CREDENTIAL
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
    AddressChanges.Refusal.AMBIGUOUS_CREDENTIAL -> R.string.address_review_credential_collision
}
