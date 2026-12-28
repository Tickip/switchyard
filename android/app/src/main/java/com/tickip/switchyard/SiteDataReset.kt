package com.tickip.switchyard

/** The user-confirmed reset of dedicated browsing storage, on the app's main thread. */
internal object SiteDataReset {
    // Registered only while the MainActivity owns tabs (including when it is
    // paused under EditSiteActivity). On destruction the owner clears it.
    var closeTabs: ((Set<String>) -> Unit)? = null

    enum class Result { RESET, RESTART_REQUIRED, CLEANUP_FAILED, UNSUPPORTED, CHANGED, BUSY, FAILED, UNCERTAIN }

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
        val written = try {
            closeTabs?.invoke(ids)
            if (Downloads.hasActive) return Result.BUSY
            prefs.resetBrowsingData(confirmed, fresh)
        } catch (_: Exception) {
            return Result.FAILED
        }
        if (written == ResetWrite.Result.FAILED) return Result.FAILED
        if (written == ResetWrite.Result.UNCERTAIN) return Result.UNCERTAIN
        // Mark retired even if physical cleanup is not safe or Android fails.
        return when (Profiles.retireStorage(old, prefs.sites, written == ResetWrite.Result.ROTATED)) {
            Profiles.Retirement.REQUESTED -> Result.RESET
            Profiles.Retirement.RESTART_REQUIRED -> Result.RESTART_REQUIRED
            Profiles.Retirement.CLEANUP_FAILED -> Result.CLEANUP_FAILED
        }
    }
}
