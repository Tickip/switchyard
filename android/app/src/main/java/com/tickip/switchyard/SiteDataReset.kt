package com.tickip.switchyard

/** The user-confirmed reset of dedicated browsing storage, on the app's main thread. */
internal object SiteDataReset {
    // Registered only while the MainActivity owns tabs (including when it is
    // paused under EditSiteActivity). On destruction the owner clears it.
    var closeTabs: ((Set<String>) -> Unit)? = null

    enum class Result { RESET, UNSUPPORTED, CHANGED, BUSY, FAILED }

    fun clear(prefs: Prefs, confirmed: List<Site>): Result {
        if (!Profiles.supported) return Result.UNSUPPORTED
        if (confirmed.isEmpty() || SiteStorage.resetGroup(prefs.sites, confirmed.first().id) != confirmed) return Result.CHANGED
        // Downloads started before reset can hold a CookieManager. The current
        // queue does not track ownership; wait rather than cancelling another
        // site's downloads or falsely promising to clear an active profile.
        if (Downloads.hasActive) return Result.BUSY
        val old = confirmed.first().storage
        val ids = confirmed.mapTo(mutableSetOf()) { it.id }
        val fresh = try {
            Profiles.freshStorage(prefs.sites)
        } catch (_: Exception) {
            null
        } ?: return Result.FAILED
        try {
            closeTabs?.invoke(ids)
            if (Downloads.hasActive) return Result.BUSY
            if (!prefs.resetBrowsingData(confirmed, fresh)) return Result.FAILED
        } catch (_: Exception) {
            return Result.FAILED
        }
        // Already detached, even when this version of WebView needs a full
        // process restart before it can finish erasing the old disk contents.
        runCatching { Profiles.retireStorage(old, prefs.sites) }
        return Result.RESET
    }
}
