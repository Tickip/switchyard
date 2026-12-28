package com.tickip.switchyard

/** One entry in the list. [id] never changes and is never reused, so home screen icons can rely on it. */
data class Site(
    val id: String,
    val name: String,
    val url: String,
    /** Opened when the site answers "not logged in" without showing a login page itself. */
    val loginUrl: String? = null,
    val pullToRefresh: Boolean = true,
    /** Index into [Site.COLORS]. */
    val color: Int = 0,
    /** The name of the site's own storage; see [SiteStorage]. Filled in when the list is saved, never exported. */
    val storage: String = "",
    /** Tell the user when it stops answering. */
    val alertDown: Boolean = false,
    /** Tell the user about prints; for PrusaLink printers. */
    val alertPrinter: Boolean = false,
    /** Show the alerts that the site offers itself at [feedUrl], which is on its own origin. */
    val alertFeed: Boolean = false,
    val feedUrl: String? = null,
    /** Whether its pages may show notifications. Belongs to the origin, and is never exported; see [NotePermission]. */
    val notes: NotePermission = NotePermission.ASK,
    /** Keep it running after the app leaves the screen. Never exported either. */
    val background: Boolean = false,
    /** The user accepted that this site on the internet goes over plain http. Belongs to the origin, and is never exported. */
    val httpAccepted: Boolean = false,
    /** Tell this site the app name and version. Off until chosen on this phone; never exported. */
    val identifyApp: Boolean = false,
    val display: SiteDisplay = SiteDisplay(),
    /** Optional local list group; travels with a complete backup, never a sanitized share. */
    val group: String? = null,
    /** Browser-only preference on this phone; no automatic external launch and never exported. */
    val externalBrowser: Boolean = false,
    /** Local decorative override. Neither field travels in a site-list export. */
    val iconLetter: String? = null,
    val iconImage: String? = null,
) {
    /** Retain legacy identity and profile, but never use an address with a differing browser identity. */
    val requiresAddressReview: Boolean get() = !Address.safeNetworkUrl(url)
    internal val addressInactive: Boolean get() = requiresAddressReview || AddressReviews.blocks(id)

    /** Nothing is loaded from it or sent to it until the user has accepted that. */
    val needsHttpYes: Boolean get() = !httpAccepted && !Address.isHttps(url) && !PrivateHost.isIn(url)

    val hasAlerts: Boolean get() = alertDown || alertPrinter || alertFeed

    /** The first letter or digit of the name, for the icon. */
    val letter: String
        get() {
            SiteIconChoice.letter(iconLetter)?.let { return it }
            var i = 0
            while (i < name.length) {
                val c = name.codePointAt(i)
                if (Character.isLetterOrDigit(c)) return String(Character.toChars(c)).uppercase()
                i += Character.charCount(c)
            }
            return "?"
        }

    val argb: Int get() = COLORS[Math.floorMod(color, COLORS.size)]

    companion object {
        const val MAX_NAME = 60
        const val MAX_GROUP = 40

        /** Icon colours, all dark enough for a white letter. */
        val COLORS = intArrayOf(
            0xFF1F5C7A.toInt(), 0xFFB23A2E.toInt(), 0xFF2E7D4F.toInt(), 0xFF6A3FA0.toInt(), 0xFF9A5B00.toInt(),
            0xFFAD2F6B.toInt(), 0xFF2F55C4.toInt(), 0xFF00757A.toInt(), 0xFF5D6B1E.toInt(), 0xFF5A5F6B.toInt(),
        )

        fun cleanName(input: String): String =
            input.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().replace(Regex(" {2,}"), " ").take(MAX_NAME).trim()
        fun cleanGroup(input: String?): String? = input?.map {
            if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it
        }?.joinToString("")?.trim()?.replace(Regex(" {2,}"), " ")?.take(MAX_GROUP)?.trim()?.ifEmpty { null }
    }
}

/** Changes to the list. Plain functions, tested on the JVM. */
object SiteList {
    /** The colour the fewest sites have, so neighbours look different. */
    fun nextColor(sites: List<Site>): Int =
        Site.COLORS.indices.minByOrNull { c -> sites.count { it.color == c } } ?: 0

    /** Replaces the entry with the same id, or adds it at the end. */
    fun put(sites: List<Site>, site: Site): List<Site> =
        if (sites.any { it.id == site.id }) sites.map { if (it.id == site.id) site else it } else sites + site

    fun remove(sites: List<Site>, id: String): List<Site> = sites.filterNot { it.id == id }

    /** All groups in their first appearance order; differing capitalization is one group. */
    fun groupNames(sites: List<Site>): List<String> =
        sites.mapNotNull { it.group }.distinctBy { it.lowercase(java.util.Locale.ROOT) }

    /** The full list is never regrouped or reordered by a view. Null = all, empty = ungrouped. */
    fun visible(sites: List<Site>, query: String, group: String?): List<Site> {
        val search = query.trim()
        return sites.filter { site ->
            (group == null || (site.group ?: "").equals(group, ignoreCase = true)) &&
                (search.isEmpty() || site.name.contains(search, ignoreCase = true) ||
                    site.url.contains(search, ignoreCase = true) ||
                    (site.group ?: "").contains(search, ignoreCase = true))
        }
    }

    /** A drop places the moved item at the target's former position, preserving all other order. */
    fun moveTo(sites: List<Site>, id: String, targetId: String): List<Site> {
        val from = sites.indexOfFirst { it.id == id }
        val to = sites.indexOfFirst { it.id == targetId }
        if (from < 0 || to < 0 || from == to) return sites
        return sites.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** Moves an entry up (-1) or down (+1); unchanged at either end. */
    fun move(sites: List<Site>, id: String, by: Int): List<Site> {
        val from = sites.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in sites.indices) return sites
        return sites.toMutableList().apply { add(to, removeAt(from)) }
    }
}
