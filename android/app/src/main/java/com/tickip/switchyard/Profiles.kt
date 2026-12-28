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
        check(!site.addressInactive) { "inactive site address" }
        if (supported) {
            profile(site)
            WebViewCompat.setProfile(web, nameOf(site))
        }
    }

    /** The site's own cookies. The result may be used on any thread. */
    fun cookies(site: Site): CookieManager {
        check(!site.addressInactive) { "inactive site address" }
        return if (supported) profile(site).cookieManager else CookieManager.getInstance()
    }

    private fun profile(site: Site): Profile {
        val name = nameOf(site)
        // Check even a cached profile. A stale Site must never revive retired storage.
        check(name !in retired) { "retired site storage" }
        return loaded.getOrPut(name) {
            ProfileStore.getInstance().getOrCreateProfile(name).also {
                it.cookieManager.setAcceptCookie(true)
                // A storage name belongs to one origin for good, so this holds for all its sites.
                guardWorkers(it.serviceWorkerController, Address.origin(site.url), name)
            }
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
        removeUnused(prefs)
        if (!prefs.sharedStorageWiped) wipeShared(context, prefs)
    }

    /**
     * Removes the storage of sites that are gone or moved. Android can't delete a profile that
     * was used since the app started; that one is emptied now and deleted at the next start.
     */
    fun removeUnused(prefs: Prefs) {
        if (!supported) return
        val used = prefs.sites.map { nameOf(it) }.toSet() + prefs.protectedResetStorage.map { PREFIX + it }
        val (store, names) = try {
            val store = ProfileStore.getInstance()
            store to store.allProfileNames
        } catch (_: Exception) {
            return // Retry later, without jeopardizing the sites that remain.
        }
        for (name in names) {
            if (!name.startsWith(PREFIX) || name in used) continue
            try {
                try {
                    if (store.deleteProfile(name)) loaded.remove(name)
                } catch (_: IllegalStateException) {
                    store.getProfile(name)?.let { empty(it.cookieManager, it.webStorage) {} }
                }
            } catch (_: Exception) {
                // A failed cleanup must not make the browser unusable on restart.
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

    internal enum class Retirement { REQUESTED, RESTART_REQUIRED, CLEANUP_FAILED }

    /**
     * Block stale references and worker requests before consulting ProfileStore.
     * Detachment is independent of Android's asynchronous physical deletion.
     */
    internal fun retireStorage(storage: String, sites: List<Site>, cleanupAllowed: Boolean): Retirement {
        if (!supported || storage.isEmpty() || sites.any { it.storage == storage }) return Retirement.CLEANUP_FAILED
        val name = PREFIX + storage
        retired.add(name)
        if (!cleanupAllowed) return Retirement.CLEANUP_FAILED
        return try {
            val store = ProfileStore.getInstance()
            if (name !in store.allProfileNames) Retirement.REQUESTED
            else try {
                if (store.deleteProfile(name)) {
                    loaded.remove(name)
                    Retirement.REQUESTED
                } else Retirement.CLEANUP_FAILED
            } catch (_: IllegalStateException) {
                // A loaded profile cannot be deleted by this process.
                val profile = store.getProfile(name) ?: return Retirement.CLEANUP_FAILED
                empty(profile.cookieManager, profile.webStorage) {}
                Retirement.RESTART_REQUIRED
            }
        } catch (_: Exception) {
            Retirement.CLEANUP_FAILED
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
