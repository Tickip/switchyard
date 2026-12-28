package com.tickip.switchyard

/*
 * The app's decisions, as plain code without Android in it, so they can be tested on the JVM.
 */

/** Where a tapped link goes. */
sealed class Route {
    /** Stays on the current site. */
    object Stay : Route()
    /** Belongs to another site in the list. */
    data class Switch(val siteId: String) : Route()
    /** Opens in the browser, or in the app that handles that kind of link. */
    object Outside : Route()
    /** Not something a page may open here (files on the phone and the like). */
    object Block : Route()

    companion object {
        private val inPage = setOf("about", "data", "blob")
        private val never = setOf("file", "content", "javascript", "android-app", "intent")

        fun of(url: String, current: Site, sites: List<Site>): Route {
            val scheme = url.substringBefore(':', "").lowercase()
            if ((scheme == "http" || scheme == "https") && !Address.safeNetworkUrl(url)) return Block
            val origin = Address.origin(url)
            if (AddressReviews.blocksOrigin(origin)) return Block
            if (origin == null) {
                return when {
                    scheme in inPage -> Stay
                    scheme.isEmpty() || scheme in never -> Block
                    else -> Outside
                }
            }
            if (origin == Address.origin(current.url)) return Stay
            return owner(url, sites)?.let { Switch(it.id) } ?: Outside
        }

        /**
         * The site [url] belongs to: the one on its origin whose path fits best
         * ("/admin/" over "/" for "/admin/x"), else the first one on that origin.
         */
        fun owner(url: String, sites: List<Site>): Site? {
            if (!Address.safeNetworkUrl(url)) return null
            val target = Address.parse(url) ?: return null
            val onOrigin = sites.filter { !it.addressInactive && Address.origin(it.url) == target.origin }
            return onOrigin.filter { covers(Address.parse(it.url)!!.path, target.path) }
                .maxByOrNull { Address.parse(it.url)!!.path.trimEnd('/').length }
                ?: onOrigin.firstOrNull()
        }

        /** Whole path steps only: "/app" covers "/app/x" but not "/apple". */
        private fun covers(sitePath: String, path: String): Boolean {
            val base = sitePath.trimEnd('/')
            return path == base || path.startsWith("$base/")
        }

        /**
         * A site that sends its own address on to another one of its own: http to https, another port,
         * or with "www." to without. Not from https to http on the internet.
         */
        fun isMove(url: String, current: Site): Boolean {
            val to = Address.parse(url) ?: return false
            val from = Address.parse(current.url) ?: return false
            if (to.scheme == "http" && from.scheme == "https" && !PrivateHost.isIn(url)) return false
            return to.host.removePrefix("www.") == from.host.removePrefix("www.") && to.origin != from.origin
        }

        /** The site's address with https instead of http; a port of its own stays. */
        fun secureAddress(current: Site): String? =
            Address.parse(current.url)?.let { movedAddress("https://${it.host}" + if (it.port == 80) "" else ":${it.port}", current) }

        /** The site's address after such a move: same path as before, new scheme and port. */
        fun movedAddress(url: String, current: Site): String? {
            val to = Address.parse(url) ?: return null
            val from = Address.parse(current.url) ?: return null
            return Address.normalize(to.base + from.path + (from.query?.let { "?$it" } ?: "") + (from.fragment?.let { "#$it" } ?: ""))
        }
    }
}

/** Which sites stay loaded: the last [max] used, most recent first, and any that [keep] says must stay. */
class RecentSites(private val max: Int, private val keep: (String) -> Boolean = { false }) {
    private val ids = ArrayList<String>()
    val all: List<String> get() = ids.toList()

    /** Marks [id] as just used and returns the ones that no longer fit. */
    fun use(id: String): List<String> {
        mark(id)
        return trimTo(max)
    }

    /** Track a live tab before planning eviction, without changing ownership. */
    fun mark(id: String) {
        ids.remove(id)
        ids.add(0, id)
    }

    /** Oldest eligible first; the caller revalidates before actually removing each tab. */
    fun candidates(count: Int): List<String> =
        ids.filterNot(keep).drop(count.coerceAtLeast(0)).asReversed()

    fun remove(id: String) { ids.remove(id) }

    /** Keeps the [count] most recent besides those that must stay; returns the dropped ones. */
    fun trimTo(count: Int): List<String> {
        val dropped = ids.filterNot(keep).drop(count)
        ids.removeAll(dropped.toSet())
        return dropped
    }
}

object MemoryRule {
    /** A protected tab can temporarily exceed the cache cap; don't cancel user work to trim memory. */
    fun keepTab(current: Boolean, background: Boolean, foregroundNotes: Boolean,
                pendingInteraction: Boolean, chooser: Boolean, printing: Boolean,
                downloadsActive: Boolean, pendingSelection: Boolean): Boolean =
        current || background || foregroundNotes || pendingInteraction || chooser ||
            printing || downloadsActive || pendingSelection

    /**
     * Whether Android's memory notice is a reason to drop the sites in the background.
     * Newer versions send "background" (40) each time the app is left, so that one only
     * counts when the phone is really short; "hidden" (20) alone does not signal pressure.
     */
    fun shouldDrop(level: Int, phoneIsShort: Boolean): Boolean = when {
        level >= 60 -> true
        level >= 20 -> phoneIsShort
        level >= 10 -> true
        else -> false
    }
}

/** What to do when a site's page answers 401, "not logged in". */
object LoginRule {
    enum class Action { SHOW_PAGE, OPEN_LOGIN_PAGE, ASK_FOR_ADDRESS, STILL_LOGGED_OUT, POPUP_CANCELLED }

    fun decide(url: String, loginUrl: String?, popupLogin: Boolean, alreadyOpened: Boolean): Action = when {
        popupLogin -> Action.POPUP_CANCELLED
        loginUrl == null -> Action.ASK_FOR_ADDRESS
        isLoginPage(url, loginUrl) -> Action.SHOW_PAGE
        alreadyOpened -> Action.STILL_LOGGED_OUT
        else -> Action.OPEN_LOGIN_PAGE
    }

    /** The same path; a query only matters when the login address has one. */
    fun isLoginPage(url: String?, loginUrl: String?): Boolean {
        val a = Address.parse(url) ?: return false
        val b = Address.parse(loginUrl) ?: return false
        return a.origin == b.origin && a.path.trimEnd('/') == b.path.trimEnd('/') && (b.query == null || a.query == b.query)
    }
}

/** Remembers that the login page was already opened by itself, so a site can't send the app round in circles. */
class LoginGuard {
    private var opened = false
    private var openedAt: Long? = null

    fun alreadyOpened(now: Long): Boolean = opened || openedAt?.let { now - it < QUIET_MS } == true

    fun onOpened(now: Long) {
        opened = true
        openedAt = now
    }

    /** A page loaded properly. Any page but the login page means the login worked. */
    fun onGoodPage(url: String?, loginUrl: String?) {
        if (!LoginRule.isLoginPage(url, loginUrl)) opened = false
    }

    /** The user asked for the page again. */
    fun reset() {
        opened = false
        openedAt = null
    }

    private companion object {
        const val QUIET_MS = 10_000L
    }
}

/**
 * Works out the port of a pop-up login. Android names only the host, so this keeps the
 * ports a site's current and previous page asked for, and answers only when there is
 * exactly one for that host. When unsure, no remembered login is used.
 */
class PortsSeen {
    private var before = setOf<Pair<String, Int>>()
    private var now = mutableSetOf<Pair<String, Int>>()

    @Synchronized
    fun onRequest(url: String?, newPage: Boolean) {
        val p = Address.parse(url) ?: return
        if (newPage) {
            before = now
            now = mutableSetOf()
        }
        now.add(p.host to p.port)
    }

    @Synchronized
    fun portFor(host: String?): Int? {
        val h = host?.lowercase() ?: return null
        return (before + now).filter { it.first == h }.map { it.second }.distinct().singleOrNull()
    }
}

/** Where the floating button sits, kept as a share (0 to 1) of the free room so it survives turning the phone. */
object ButtonPlace {
    /** Presets for non-drag input. Order is top, middle and bottom, left to right. */
    val presets: List<Pair<Float, Float>> = listOf(0f, 0.5f, 1f).flatMap { y ->
        listOf(0f, 0.5f, 1f).map { x -> x to y }
    }

    /** A freehand location is not presented as a selected preset. */
    fun presetIndex(x: Float, y: Float): Int = presets.indexOf(x to y)

    /** Pixels from the edge for a [share] of the [room] (screen size minus button size). */
    fun toPixels(share: Float, room: Int, margin: Int): Float {
        val free = room - 2 * margin
        if (free <= 0) return (room / 2f).coerceAtLeast(0f)
        return margin + free * (if (share.isNaN()) 1f else share.coerceIn(0f, 1f))
    }

    fun toShare(pixels: Float, room: Int, margin: Int): Float {
        val free = room - 2 * margin
        return if (free <= 0) 1f else ((pixels - margin) / free).coerceIn(0f, 1f)
    }
}
