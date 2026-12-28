package com.tickip.switchyard

/** The optional app marker. Never poses as a different browser. */
object SiteIdentity {
    fun marker(version: String): String = "SwitchyardApp/$version"

    fun web(defaultAgent: String, version: String, identify: Boolean, desktop: Boolean = false): String? {
        val browser = if (desktop) SiteDisplay.desktopAgent(defaultAgent) else defaultAgent
        return when {
            identify -> "$browser ${marker(version)}"
            browser != defaultAgent -> browser
            else -> null // null restores WebView's unmodified default
        }
    }

    /** The download callback may hold an older UA; use the current choice and the request's own origin. */
    fun download(agent: String?, version: String, site: Site, url: String): String? {
        val plain = agent?.replace(Regex("""(?:^|\s)SwitchyardApp/[^\s]+"""), "")?.trim()?.takeIf { it.isNotEmpty() }
        val identify = site.identifyApp && Address.sameOrigin(site.url, url)
        return if (identify) plain?.let { "$it ${marker(version)}" } ?: marker(version) else plain
    }
}
