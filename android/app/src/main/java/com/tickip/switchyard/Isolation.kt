package com.tickip.switchyard

import java.net.IDN
import java.net.InetAddress
import java.net.UnknownHostException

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
    /** Every entry on this origin must share exactly one dedicated profile. Fail closed if the saved list is inconsistent. */
    fun resetGroup(sites: List<Site>, selectedId: String): List<Site>? {
        val selected = sites.firstOrNull { it.id == selectedId } ?: return null
        val origin = Address.origin(selected.url) ?: return null
        if (selected.storage.isEmpty()) return null
        val affected = sites.filter { it.storage == selected.storage || Address.origin(it.url) == origin }
        return affected.takeIf { group ->
            group.all { it.storage == selected.storage && Address.origin(it.url) == origin }
        }
    }

    /** Rotating a profile starts from empty storage without removing, renaming or otherwise changing an entry. */
    fun reset(sites: List<Site>, confirmed: List<Site>, fresh: String): List<Site>? {
        if (confirmed.isEmpty() || fresh.isEmpty() || sites.any { fresh == it.id || fresh == it.storage }) return null
        val current = resetGroup(sites, confirmed.first().id)
        if (current != confirmed) return null // Do not clear another profile after the confirmation was shown.
        val ids = confirmed.map { it.id }.toSet()
        return sites.map { if (it.id in ids) it.copy(storage = fresh) else it }
    }

    /** Ignore a delayed write from a WebView that belonged to an old address/profile. */
    fun sameRevision(current: Site?, from: Site): Boolean =
        current != null && current.id == from.id && current.url == from.url && current.storage == from.storage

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

/** Separate the durable cleanup guard from the write of a fresh profile. */
internal object ResetWrite {
    enum class Result { FAILED, UNCERTAIN, ROTATED, ROTATED_PROTECTED }

    fun persist(
        protect: () -> Boolean,
        rotate: () -> Boolean,
        rollback: () -> Boolean,
        unprotect: () -> Boolean,
    ): Result {
        fun attempt(write: () -> Boolean) = try { write() } catch (_: Exception) { false }
        if (!attempt(protect)) return Result.FAILED
        if (!attempt(rotate)) {
            if (!attempt(rollback)) return Result.UNCERTAIN
            attempt(unprotect) // The old list is durably restored; it can safely be used again.
            return Result.FAILED
        }
        return if (attempt(unprotect)) Result.ROTATED else Result.ROTATED_PROTECTED
    }
}

/**
 * One outstanding Android file chooser, tied to its exact owner and revision.
 * With an invalidated owner we retain a result tombstone: the next chooser
 * cannot accidentally receive a previous activity's delayed result.
 */
internal class FileChooserGate<Owner : Any, Value : Any>(awaiting: Boolean = false) {
    private class Pending<Owner, Value>(
        val owner: Owner,
        val current: () -> Boolean,
        val deliver: (Value?) -> Unit,
    )

    private var pending: Pending<Owner, Value>? = null
    var awaitingResult = awaiting
        private set

    fun begin(owner: Owner, current: () -> Boolean, deliver: (Value?) -> Unit): Boolean {
        if (awaitingResult || !(try { current() } catch (_: Exception) { false })) return false
        awaitingResult = true
        pending = Pending(owner, current, deliver)
        return true
    }

    /** Pending result owner, not a tombstone after invalidation. */
    fun owns(owner: Owner): Boolean = pending?.owner === owner

    /** Only this owner is being invalidated; a different owner's chooser is untouched. */
    fun cancel(owner: Owner) {
        if (pending?.owner === owner) cancelAll()
    }

    /** Cancel while the WebView still exists, but do not reuse its pending request code. */
    fun cancelAll() {
        val old = pending
        pending = null
        // A renderer may already be gone. Cancellation must not abort tab cleanup.
        try { old?.deliver?.invoke(null) } catch (_: Exception) { }
    }

    /** The chooser was never launched; Android cannot send a result for it. */
    fun launchFailed() {
        pending = null
        awaitingResult = false
    }

    fun complete(value: () -> Value?) {
        val old = pending
        pending = null
        awaitingResult = false
        if (old == null) return
        // Never inspect a stale chooser's returned content.
        val valid = try { old.current() } catch (_: Exception) { false }
        val result = if (valid) try { value() } catch (_: Exception) { null } else null
        try { old.deliver(result) } catch (_: Exception) { }
    }
}

/** What a page may load from. */
object RequestRule {
    /**
     * True when a request from the site on [own] must not go out: files on the phone, any address
     * of another site in the list ([listed] holds their origins), and for a site with a public
     * address any private one: a page from the internet has no business on the home network.
     */
    fun isBlocked(url: String, own: String?, listed: Set<String>): Boolean {
        // A retired/uncertain source must make no new requests, not merely
        // requests to the held old/new origin.
        if (AddressReviews.blocksOrigin(own)) return true
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme == "content" || scheme == "file") return true
        if ((scheme == "http" || scheme == "https") && !Address.safeNetworkUrl(url)) return true
        val origin = Address.origin(url) ?: return false
        if (AddressReviews.blocksOrigin(origin)) return true
        if (origin == own) return false
        return origin in listed || (own != null && PrivateHost.isIn(url) && !PrivateHost.isIn(own))
    }

    /**
     * Whether the app's own downloads may send [own]'s cookies to [url]. A browser sends a
     * host's cookies to all its ports; here another port on the same host gets none.
     */
    fun mayCarryCookies(url: String, own: String): Boolean {
        if (!Address.safeNetworkUrl(url) || !Address.safeNetworkUrl(own)) return false
        val to = Address.parse(url) ?: return false
        val from = Address.parse(own) ?: return false
        return to.origin == from.origin || to.host != from.host
    }
}

/** Addresses that only mean something on this phone or its own network. Goes by what is written; nothing is looked up. */
object PrivateHost {
    private val endings = listOf("localhost", "local", "lan", "home.arpa", "internal")

    fun isIn(url: String): Boolean = Address.parse(url)?.let { isPrivate(it.host) } == true

    fun isPrivate(written: String): Boolean {
        // Letters from other scripts can stand for plain ones; whoever connects would read them like that.
        val plain = if (written.all { it.code < 128 }) written else try { IDN.toASCII(written) } catch (_: IllegalArgumentException) { return true }
        val host = plain.lowercase().removeSuffix(".")
        if (host.startsWith("[")) return isPrivate(numbers(host.removeSurrounding("[", "]")) ?: return true)
        if ('.' !in host || endings.any { host.endsWith(".$it") }) return true
        // Browsers read a name that ends in a number as an IPv4 address, whatever way it is written.
        if (!host.substringAfterLast('.').matches(Regex("[0-9]+|0x[0-9a-f]*"))) return false
        val parts = host.split('.').map { p -> p.takeIf { it == "0" || !it.startsWith("0") }?.toIntOrNull()?.takeIf { it in 0..255 } ?: return true }
        return parts.size != 4 || isPrivate(InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() }))
    }

    /** An IPv6 address; only the characters of one get this far, so Java doesn't take it for a name. */
    private fun numbers(ip: String): InetAddress? =
        if (':' !in ip || ip.any { it !in "0123456789abcdef:." }) null
        else try { InetAddress.getByName(ip) } catch (_: UnknownHostException) { null }

    private fun isPrivate(address: InetAddress): Boolean {
        val b = address.address
        if (b.size == 4 && b[0].toInt() == 0) return true
        // IPv4 inside IPv6: the old form that is all zeros up front (:: and ::1 too), and 64:ff9b::, which some networks translate.
        if (b.size == 16 && (b.take(12).all { it.toInt() == 0 } || b.take(12) == translated)) {
            return isPrivate(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
        return NetKind.of(address) != NetKind.INTERNET
    }

    private val translated = listOf(0, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0).map { it.toByte() }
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

    /** Optional in-memory history can be large; the validated last address survives separately. */
    fun clear() = byId.clear()

    fun keepOnly(sites: List<Site>) { byId.keys.retainAll(sites.map { it.id }.toSet()) }
}
