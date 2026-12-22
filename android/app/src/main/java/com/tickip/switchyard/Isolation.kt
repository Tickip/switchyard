package com.tickip.switchyard

/*
 * The rules that keep sites apart, as plain code without Android in it, so they can be tested on the JVM.
 */

/**
 * Which storage (cookies, databases, cache) each site gets.
 *
 * - One storage per website, where a website is an origin: scheme, host and port. Two entries
 *   on the same origin are the same website and share one; anything else never does.
 * - A name is given once and stays with the entries on that origin, whatever is renamed,
 *   reordered or deleted. An entry that moves to another origin gets a new one.
 * - The name of a removed storage is never given out again.
 */
object SiteStorage {
    /** [after] with every storage name filled in; [before] is the list as saved. [token] must be new each time. */
    fun assign(before: List<Site>, after: List<Site>, token: () -> String): List<Site> {
        val named = before.filter { it.storage.isNotEmpty() }
        val taken = named.flatMap { listOf(it.id, it.storage) }.toSet()
        // Only entries that are still there, on the same origin, pass their storage on.
        val byOrigin = HashMap<String?, String>()
        for (old in named) {
            val origin = Address.origin(old.url)
            if (after.any { it.id == old.id && Address.origin(it.url) == origin }) byOrigin.putIfAbsent(origin, old.storage)
        }
        return after.map { site ->
            val storage = byOrigin.getOrPut(Address.origin(site.url)) {
                if (site.id in taken) "${site.id}-${token()}" else site.id
            }
            site.copy(storage = storage)
        }
    }
}

/** What a page may load from. */
object RequestRule {
    /**
     * True when a request from the site on [own] must not go out: files on the phone, and any
     * address of another site in the list ([listed] holds their origins).
     */
    fun isBlocked(url: String, own: String?, listed: Set<String>): Boolean {
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme == "content" || scheme == "file") return true
        val origin = Address.origin(url) ?: return false
        return origin != own && origin in listed
    }

    /**
     * Whether the app's own downloads may send [own]'s cookies to [url]. A browser sends a
     * host's cookies to all its ports; here another port on the same host gets none.
     */
    fun mayCarryCookies(url: String, own: String): Boolean {
        val to = Address.parse(url) ?: return false
        val from = Address.parse(own) ?: return false
        return to.origin == from.origin || to.host != from.host
    }
}

/** Whose pop-up login a page ran into. */
enum class LoginOwner {
    /** The site itself. */
    OWN,
    /** The site's host, but the port isn't certain: a typed login may go there, a saved one not. */
    UNSURE,
    /** Somewhere else. A page doesn't get to ask for another address's login. */
    FOREIGN;

    companion object {
        fun of(host: String, port: Int?, siteUrl: String): LoginOwner {
            val site = Address.parse(siteUrl) ?: return FOREIGN
            return when {
                host.lowercase() != site.host -> FOREIGN
                port == null -> UNSURE
                port == site.port -> OWN
                else -> FOREIGN
            }
        }
    }
}

/**
 * Decides whether a page may lead away from its site. It takes a tap, and each tap is good
 * for one box or one trip to the browser, so a page can't pile them up. Main thread.
 */
class LinkGate {
    enum class Decision { ASK, OPEN, BLOCK }

    /** What set the page going: nothing (a script by itself), a tap in the page, or the user opening the site. */
    private enum class Cause { NONE, TAP, APP }

    private var cause = Cause.NONE

    /** How many touches so far, and which of them was used up, and told about. */
    private var touches = 0
    private var usedAt = -1
    private var toldAt = -1

    /** The user opened or reloaded the site from the app itself. */
    fun onAppLoad() {
        cause = Cause.APP
        usedAt = -1
        toldAt = -1
    }

    fun onTouch() { touches++ }

    /** The page goes to another address. A redirect belongs to whatever started it. */
    fun onNavigation(isRedirect: Boolean, hasGesture: Boolean) {
        if (hasGesture) cause = Cause.TAP else if (!isRedirect) cause = Cause.NONE
    }

    /** The page is there; whatever it does from now on is its own doing. */
    fun onArrived() { if (cause == Cause.APP) cause = Cause.NONE }

    /** A tap opened a new window. */
    fun onWindow() { cause = Cause.TAP }

    /** True while the user has just opened the site, and it is only being redirected. */
    val isFirstLoad: Boolean get() = cause == Cause.APP

    /**
     * [toListedSite]: the link leads to another site in the list, not to the browser.
     * [free]: this site is on screen and no box is up.
     */
    fun decide(toListedSite: Boolean, free: Boolean): Decision {
        if (!free || cause == Cause.NONE || usedAt == touches) return Decision.BLOCK
        usedAt = touches
        // Opening a site isn't a tap on a link, so a redirect that follows from it is asked about too.
        return if (toListedSite || cause == Cause.APP) Decision.ASK else Decision.OPEN
    }

    /** Whether to tell the user something was blocked: once until the next touch. */
    fun tellBlocked(): Boolean = (toldAt != touches && usedAt != touches).also { toldAt = touches }
}

/** Where dropped sites were, each tied to its storage and address, so it can't come back in another one. */
class SavedPages<T> {
    private class Saved<T>(val storage: String, val url: String, val state: T)

    private val byId = mutableMapOf<String, Saved<T>>()

    fun put(site: Site, state: T) { byId[site.id] = Saved(site.storage, site.url, state) }

    /** Takes it out; null when there is none, or when the site has another address or storage by now. */
    fun take(site: Site): T? = byId.remove(site.id)?.takeIf { it.storage == site.storage && it.url == site.url }?.state

    fun remove(id: String) { byId.remove(id) }

    fun keepOnly(sites: List<Site>) { byId.keys.retainAll(sites.map { it.id }.toSet()) }
}
