package com.tickip.switchyard

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Android's side of [SiteStorage]: one WebView profile per storage name. Cookies, databases,
 * cache and service workers all belong to a profile. Main thread.
 *
 * An outdated WebView has no profiles. The app then still works, with one storage for all
 * sites, and says so (see [supported]).
 */
@SuppressLint("RequiresFeature") // Checked once, through [supported]; lint doesn't see that.
object Profiles {
    private const val PREFIX = "site-"

    val supported: Boolean by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }

    private val loaded = mutableMapOf<String, Profile>()
    // A retired profile's workers may outlive a page until WebView destroys
    // the process. Its handler must not send new requests in that window.
    private val retired = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private var started = false

    private fun nameOf(site: Site) = PREFIX + site.storage.also { require(it.isNotEmpty()) { "site without storage" } }

    /** Gives a brand-new WebView the site's storage. Must come before anything else is done with it. */
    fun attach(web: WebView, site: Site) {
        if (supported) {
            profile(site)
            WebViewCompat.setProfile(web, nameOf(site))
        }
    }

    /** The site's own cookies. The result may be used on any thread. */
    fun cookies(site: Site): CookieManager = if (supported) profile(site).cookieManager else CookieManager.getInstance()

    private fun profile(site: Site): Profile = loaded.getOrPut(nameOf(site)) {
        ProfileStore.getInstance().getOrCreateProfile(nameOf(site)).also {
            it.cookieManager.setAcceptCookie(true)
            // A storage name belongs to one origin for good, so this holds for all its sites.
            guardWorkers(it.serviceWorkerController, Address.origin(site.url), nameOf(site))
        }
    }

    /** Service workers load things outside any page, so they get the same rule as pages. */
    private fun guardWorkers(controller: ServiceWorkerController, own: String?, profileName: String? = null) {
        controller.serviceWorkerWebSettings.apply {
            allowContentAccess = false
            allowFileAccess = false
        }
        controller.setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                if (profileName != null && profileName in retired) return blockedResponse()
                // With one storage for all, a worker can't be tied to a site; only the phone's files are kept out.
                val listed = if (own == null) emptySet() else Prefs.listedOrigins
                return if (RequestRule.isBlocked(request.url.toString(), own, listed)) blockedResponse() else null
            }
        })
    }

    fun blockedResponse(text: String = "") =
        WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), text.byteInputStream())

    // ── cleaning up ──────────────────────────────────────────────────

    /** Once per run of the app, before any site is loaded. */
    fun start(context: Context, prefs: Prefs) {
        if (started) return
        started = true
        val sites = prefs.sites
        // Logins for addresses that are no longer (or never were) a site of their own.
        val logins = LoginStore(context)
        fun orphan(scope: LoginScope) = sites.none { scope.isFor(it.url) }
        if (logins.hasAny(::orphan)) logins.forget(::orphan)
        if (!supported) {
            // Everything is shared from here on, so it needs wiping if separate storage comes back.
            prefs.sharedStorageWiped = false
            guardWorkers(ServiceWorkerController.getInstance(), null)
            return
        }
        prefs.sharedStorageNoticeShown = false
        removeUnused(sites)
        if (!prefs.sharedStorageWiped) wipeShared(context, prefs)
    }

    /**
     * Removes the storage of sites that are gone or moved. Android can't delete a profile that
     * was used since the app started; that one is emptied now and deleted at the next start.
     */
    fun removeUnused(sites: List<Site>) {
        if (!supported) return
        val used = sites.map { nameOf(it) }.toSet()
        val store = ProfileStore.getInstance()
        for (name in store.allProfileNames) {
            if (!name.startsWith(PREFIX) || name in used) continue
            try {
                store.deleteProfile(name)
            } catch (_: IllegalStateException) {
                store.getProfile(name)?.let { empty(it.cookieManager, it.webStorage) {} }
            }
        }
    }

    /** Reserve a name not already used by this or any previous profile on this phone. */
    internal fun freshStorage(sites: List<Site>): String? {
        if (!supported) return null
        val names = ProfileStore.getInstance().allProfileNames.toSet()
        repeat(3) {
            val storage = "reset-" + java.util.UUID.randomUUID().toString()
            if (PREFIX + storage !in names && sites.none { it.id == storage || it.storage == storage }) return storage
        }
        return null
    }

    /**
     * Retire exactly this old profile, after the fresh name was saved and its
     * WebViews closed. Never use the default profile or touch a still-used name.
     * Android can defer physical deletion to a later process start.
     */
    internal fun retireStorage(storage: String, sites: List<Site>) {
        if (!supported || storage.isEmpty() || sites.any { it.storage == storage }) return
        val store = ProfileStore.getInstance()
        val name = PREFIX + storage
        if (name !in store.allProfileNames) return
        retired.add(name)
        try {
            store.deleteProfile(name)
            loaded.remove(name)
        } catch (_: IllegalStateException) {
            // A profile loaded into this process cannot be deleted. Empty
            // what this WebView supports, and removeUnused retries at start.
            store.getProfile(name)?.let { empty(it.cookieManager, it.webStorage) {} }
        }
    }

    /** Versions before 0.1.1 kept all sites in Android's default profile. Nothing uses it any more. */
    private fun wipeShared(context: Context, prefs: Prefs) {
        WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
        WebView(context).apply {
            clearCache(true)
            destroy()
        }
        // Marked as done only when it is; closing the app halfway means it runs again.
        empty(CookieManager.getInstance(), WebStorage.getInstance()) { prefs.sharedStorageWiped = true }
    }

    private fun empty(cookies: CookieManager, storage: WebStorage, done: () -> Unit) {
        storage.deleteAllData()
        cookies.removeAllCookies {
            cookies.flush()
            // Also takes the network cache and service workers, where this WebView can.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                WebStorageCompat.deleteBrowsingData(storage) { done() }
            } else {
                done()
            }
        }
    }
}
