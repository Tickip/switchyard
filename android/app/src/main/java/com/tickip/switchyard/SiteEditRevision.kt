package com.tickip.switchyard

/** Pin the exact local saved entry (not just its origin/storage), including decorative fields. */
internal object SiteEditRevision {
    fun fingerprint(site: Site): String =
        SiteIconChoice.sha256(SiteFile.encode(listOf(site)).toByteArray(Charsets.UTF_8))

    fun matches(expected: String?, current: Site?): Boolean =
        expected != null && current != null && expected == fingerprint(current)

    /** A separately confirmed profile reset can change storage, but nothing else in this editor baseline. */
    fun afterReset(previous: Site?, current: Site?): String? =
        if (previous != null && current != null && current.copy(storage = previous.storage) == previous)
            fingerprint(current) else null
}
