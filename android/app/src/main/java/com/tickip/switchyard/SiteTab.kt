package com.tickip.switchyard

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import kotlin.math.hypot

/** Why the page can't be shown; MainActivity puts it on screen in plain words. */
sealed class Problem {
    abstract val url: String

    data class Unreachable(override val url: String, val code: Int, val detail: String?) : Problem()
    data class Certificate(override val url: String, val error: Int) : Problem()
    data class NeedsLoginPage(override val url: String) : Problem()
    data class StillLoggedOut(override val url: String) : Problem()
    data class LoginCancelled(override val url: String) : Problem()
    /** Keep only the saved site's URL, not the interrupted authorization request. */
    data class BrowserSignIn(override val url: String) : Problem()
    data class Moved(override val url: String, val newAddress: String) : Problem()
    /** On the internet without https, and the user hasn't accepted that. */
    data class NotSecure(override val url: String) : Problem()
    data class Crashed(override val url: String) : Problem()

    /** Whether a page that does load later on makes this one moot. */
    val clearsItself: Boolean get() = this !is Certificate && this !is Moved && this !is NotSecure && this !is Crashed && this !is BrowserSignIn
}

/** One loaded site: its WebView and what the app knows about it. Main thread, except where noted. */
class SiteTab(private val activity: Activity, site: Site, private val prefs: Prefs, private val host: Host) {

    interface Host {
        fun isShown(tab: SiteTab): Boolean
        fun pageExportVisible(tab: SiteTab): Boolean
        /** Loading, or the problem, changed. */
        fun onTabChanged(tab: SiteTab)
        fun onTabGone(tab: SiteTab, crashed: Boolean)
        fun showFullscreen(tab: SiteTab, view: View, callback: WebChromeClient.CustomViewCallback)
        fun hideFullscreen(tab: SiteTab)
        /** Whether a box may come up for this site: it is on screen and there is none yet. */
        fun canAsk(tab: SiteTab): Boolean
        /** Asks before opening [uri] at the site with [siteId], or in the browser when null. */
        fun askToOpen(tab: SiteTab, siteId: String?, uri: Uri)
        fun openOutside(uri: Uri)
        /** Asks whether the site may show notifications; [SiteTab.notesAnswered] follows. */
        fun askNotes(tab: SiteTab)
        fun sayBlocked(messageRes: Int)
        fun askLogin(tab: SiteTab)
        fun chooseFiles(tab: SiteTab, callback: ValueCallback<Array<Uri>>, multiple: Boolean): Boolean
        /** Asks about the next of [SiteTab.downloads], now or once this site is on screen; [SiteTab.downloadAnswered] follows. */
        fun askDownload(tab: SiteTab)
        fun download(tab: SiteTab, proof: ObservedHttpGet, name: String, userAgent: String?, mimeType: String?)
        fun contextMenu(tab: SiteTab, target: ContextTarget): Boolean
        fun downloadPicture(tab: SiteTab, picture: ContextTarget.Picture, stamp: ContextStamp, share: Boolean)
        fun saveDataUrl(dataUrl: String, name: String)
        fun downloadFailed(messageRes: Int)
        fun pageExportFailed(tab: SiteTab, messageRes: Int)
        fun pageExportProgress(tab: SiteTab, active: Boolean)
    }

    var site: Site = site
        set(value) {
            val identityChanged = field.identifyApp != value.identifyApp || field.display.desktop != value.display.desktop
            val displayChanged = field.display != value.display
            field = value
            notes.update(value)
            if (displayChanged) setDisplay(web)
            if (identityChanged) setIdentity(web)
        }

    /** With the site's own storage from the very first moment. */
    val web = SiteWebView(activity).also { Profiles.attach(it, site) }
    private val cookies = Profiles.cookies(site)
    private val defaultTextZoom = web.settings.textZoom

    var problem: Problem? = null
        private set

    /** 0–100 while a page loads, else -1. */
    var loading = -1
        private set

    private var pageFinished = false
    /** Distinguishes new documents even when reloading the same address. */
    var pageToolsGeneration = 0L
        private set
    /** Printing needs a loaded document, not just progress at 100. */
    val pageToolsReady: Boolean get() = pageFinished && loading < 0 && problem == null && !closed

    /** Requests waiting for the username and password box; it is only shown while this site is on screen. */
    val popupLogins = LoginQueue<HttpAuthHandler>()

    /** Files waiting for the user's yes. */
    val downloads = DownloadGate<FileOffer>(requireConfirmation = BuildConfig.STORE_BUILD)

    /** True unless the page has said it is at its very top where the finger went down. */
    var pageScrolled = true
        private set
    private var touches = 0

    private val logins = LoginStore(activity)
    private val ports = PortsSeen()
    private val guard = LoginGuard()
    private val gate = LinkGate()
    private val fullscreenActivation = FullscreenActivation()
    private val notes = PageNotes(activity, web, site, touches = { touches }, active = { isCurrent() }) {
        host.canAsk(this).also { if (it) host.askNotes(this) }
    }

    /** Read on other threads. A tab never changes origin: that makes it another tab. */
    private val ownOrigin = Address.origin(site.url)

    /** The page the app last asked for, the last one anything asked for, and the last one that failed or answered with an error. */
    private var requested: String? = null
    private var askedUrl: String? = null
    private var failedUrl: String? = null

    /** The page that was asked for and isn't there yet. */
    private var arriving: String? = null

    /** A 401 already dealt with. When it has no text, WebView reports it a second time, as a page that can't be reached. */
    private var loggedOutUrl: String? = null
    private var popup: WebView? = null
    @Volatile private var closed = false
    private val freshNavigation = DeferredNavigation()
    private val downloadMethods = DownloadMethodEvidence(SystemClock::elapsedRealtime)

    internal fun takeDownloadGet(proof: ObservedHttpGet): Boolean = healthyDownloadDocument() && downloadMethods.take(proof)

    private fun expectDownloadRequest(url: String, method: String) {
        downloadMethods.expect(url, method)
        web.postDelayed(downloadMethods::expire, DownloadMethodEvidence.TTL_MS)
    }

    private fun requestGet(url: String) {
        expectDownloadRequest(url, "GET")
        web.loadUrl(url)
    }
    private val contextEpoch = ContextEpoch()

    fun contextStamp(): ContextStamp? {
        if (!isCurrent() || !pageToolsReady || !host.isShown(this)) return null
        val page = web.url ?: return null
        if (!Address.sameOrigin(page, site.url)) return null
        return ContextStamp(site, page, pageToolsGeneration, contextEpoch.value)
    }

    fun offerPicture(picture: ContextTarget.Picture, stamp: ContextStamp, share: Boolean) {
        if (contextStamp() != stamp ||
            ContextTarget.picture(picture.url, site.url) != picture) return
        val name = "picture." + picture.kind.extension
        val file = FileOffer(name, picture.kind.mime, 0, picture.url, start = {
            // The existing download confirmation may have outlived this document.
            if (contextStamp() == stamp) host.downloadPicture(this, picture, stamp, share)
        }, pictureShare = share, current = { contextStamp() == stamp })
        val now = SystemClock.elapsedRealtime()
        downloads.onTap(now) // explicit native choice, consumed by this force-confirmed offer
        when (downloads.decide(file, file.installable, host.isShown(this), now, forceAsk = true)) {
            DownloadGate.Decision.ASK -> host.askDownload(this)
            DownloadGate.Decision.BLOCK -> if (downloads.tellBlocked()) host.sayBlocked(R.string.download_blocked)
            DownloadGate.Decision.START -> Unit // forceAsk must never auto-start
        }
    }
    private var cancelPageExport: (() -> Unit)? = null
    private var dropPageExport: (() -> Unit)? = null

    fun cancelGeneratedExport() { dropPageExport?.invoke() }

    /** Pending native/website work must not be silently cancelled by a cache eviction. */
    fun hasPendingInteraction(): Boolean =
        popupLogins.next() != null || downloads.next() != null || popup != null ||
            cancelPageExport != null || freshNavigation.pending || downloadMethods.hasPending()
    private var exportEpoch = 0L
    private var exportTapAt: Long? = null

    private fun invalidatePageExport() {
        exportEpoch++
        exportTapAt = null
        cancelPageExport?.invoke()
    }

    private fun healthyDownloadDocument() = isCurrent() && problem == null &&
        Address.sameOrigin(web.url, site.url) && web.visibility == View.VISIBLE && host.pageExportVisible(this)

    /** Main thread: reject callbacks from a closed or superseded profile. */
    internal fun isCurrent() = !closed && prefs.site(site.id)?.let { !it.externalBrowser && !it.addressInactive && SiteStorage.sameRevision(it, site) } == true

    init {
        configure()
    }

    // ── what the app asks of it ──────────────────────────────────────

    /** [byPage]: a link in the page led here, not something the user did in the app. */
    fun load(url: String, byPage: Boolean = false) {
        if (held(url) || blockedSignIn(url)) return
        // Going to another "#" part of the page on screen loads nothing, so nothing would end the progress bar.
        startAfresh(loads = !('#' in url && Address.samePage(url, web.url)), byPage)
        requested = url
        requestGet(url)
    }

    /** Shows [url] as it is now, also when this page is open already, or open at another "#" part. */
    fun loadFresh(url: String) {
        if (held(url) || blockedSignIn(url)) return
        startAfresh(loads = true)
        requested = url
        if (web.url == null) return requestGet(url)
        val ticket = freshNavigation.begin()
        fun load() {
            if (!freshNavigation.take(ticket) || !isCurrent() || problem != null) return
            requestGet(url)
        }
        // Only the browser knows whether two addresses are the same page, and loading one that
        // differs after the "#" would only scroll. Restrict its work to the document/address
        // that was present when the request was made; never reload a subsequently arrived page.
        val from = web.url ?: return load()
        web.evaluateJavascript(freshJs(url, from)) {
            if (it == "true") freshNavigation.take(ticket) else load()
        }
        web.postDelayed(::load, 1_500) // A page that hangs doesn't answer.
    }

    fun reload() {
        val again = problem?.url ?: web.url?.takeIf { it != "about:blank" } ?: prefs.lastPage(site)
        if (held(again) || blockedSignIn(again)) return
        startAfresh(loads = true)
        // reload() rather than loadUrl for the same page: an address with a "#" would only scroll.
        if (Address.samePage(again, web.url)) web.reload()
        else requestGet(Address.withFragment(again, requested, prefs.lastPage(site), site.url))
    }

    fun goBack(): Boolean {
        freshNavigation.cancel()
        downloadMethods.invalidate()
        if (!web.canGoBack()) return false
        startAfresh()
        web.goBack()
        return true
    }

    fun openLoginPage() = site.loginUrl?.let { load(it) }

    /** Shows what the site sent, whatever the app thinks of it. */
    fun showPageAnyway() {
        problem = null
        host.onTabChanged(this)
    }

    fun showCrashed() = fail(Problem.Crashed(prefs.lastPage(site)))

    /** History and place on the page, for coming back after the site was dropped. */
    fun save(): Bundle? = if (problem != null) null else Bundle().takeIf { web.saveState(it) != null }

    fun restore(state: Bundle): Boolean = !site.needsHttpYes && web.restoreState(state) != null

    /** Puts cookies on file now rather than in a while. */
    fun flush() = cookies.flush()

    /** [shown]: it is the one on screen. [runs]: it goes on whether or not it is; see [RunRule]. */
    /** Native confirmation for this exact visible document, not reusable by another tab. */
    internal fun confirmFullscreen(generation: Long, address: String): Boolean {
        if (!pageToolsReady || !host.isShown(this) || generation != pageToolsGeneration ||
            web.url != address || !Address.sameOrigin(address, site.url)) return false
        fullscreenActivation.confirmNext(SystemClock.elapsedRealtime(), generation, address)
        return true
    }

    internal fun revokeFullscreenAuthorization() = fullscreenActivation.clear()

    private fun fullscreenInput() {
        if (!closed && host.isShown(this)) {
            web.url?.let { fullscreenActivation.onInput(SystemClock.elapsedRealtime(), pageToolsGeneration, it) }
        }
    }

    fun run(shown: Boolean, runs: Boolean) {
        if (!shown) {
            fullscreenActivation.clear()
            contextEpoch.invalidate()
            exportTapAt = null
        }
        web.setRuns(runs)
        notes.setAway(!shown)
    }

    fun close() {
        contextEpoch.invalidate()
        closed = true
        freshNavigation.cancel()
        downloadMethods.invalidate()
        invalidatePageExport()
        fullscreenActivation.clear()
        flush()
        popupLogins.clear().forEach { it.cancel() }
        downloads.clear().forEach { it.drop() }
        popup?.destroy()
        popup = null
        web.destroy()
    }

    /** True when [url] must wait for the user's yes to plain http. */
    private fun held(url: String): Boolean {
        val scheme = url.substringBefore(':', "").lowercase()
        if (site.addressInactive || ((scheme == "http" || scheme == "https") &&
            (!Address.safeNetworkUrl(url) || AddressReviews.blocksOrigin(Address.origin(url))))) {
            host.sayBlocked(R.string.bad_address)
            return true
        }
        return site.needsHttpYes.also { if (it) fail(Problem.NotSecure(url)) }
    }

    private fun startAfresh(loads: Boolean = false, byPage: Boolean = false) {
        contextEpoch.invalidate()
        freshNavigation.cancel()
        downloadMethods.invalidate()
        invalidatePageExport()
        fullscreenActivation.clear()
        if (loads) {
            pageToolsGeneration++
            pageFinished = false
            loading = 0
        }
        guard.reset()
        if (!byPage) {
            gate.onAppLoad()
            downloads.onAppLoad().forEach { it.drop() }
        }
        failedUrl = null
        loggedOutUrl = null
        popupLogins.clear().forEach { it.cancel() } // From the page being left.
        popupLogins.newPage()
        problem = null
        host.onTabChanged(this)
    }

    private fun fail(what: Problem) {
        contextEpoch.invalidate()
        freshNavigation.cancel()
        downloadMethods.invalidate()
        invalidatePageExport()
        downloads.onNewPage()
        fullscreenActivation.clear()
        failedUrl = what.url
        problem = what
        loading = -1
        host.onTabChanged(this)
    }

    /** A page (or a new address within one) is on screen: remember it, and trust the login again. */
    private fun settled(url: String?) {
        if (closed || url == null || Address.samePage(url, failedUrl) || !Address.samePage(url, web.url)) return
        gate.onArrived()
        if (!Address.sameOrigin(url, site.url)) return
        guard.onGoodPage(url, site.loginUrl)
        if (problem?.clearsItself == true) {
            contextEpoch.invalidate()
            problem = null
            host.onTabChanged(this)
        }
        // Coming back should show the site, not its login page. WebView's own address has the "#" part.
        if (!LoginRule.isLoginPage(url, site.loginUrl)) prefs.setLastPage(site, web.url ?: url)
    }

    private fun asking(url: String) {
        askedUrl = url
        arriving = url
        if (Address.samePage(url, failedUrl)) failedUrl = null
        if (Address.samePage(url, loggedOutUrl)) loggedOutUrl = null
    }

    // ── links ────────────────────────────────────────────────────────

    /** Known Google authorization pages need a real browser; don't forward their URLs. */
    private fun blockedSignIn(url: String): Boolean {
        if (!BrowserOpening.googleSignIn(url)) return false
        if (isCurrent()) {
            popupLogins.clear().forEach { it.cancel() }
            fail(Problem.BrowserSignIn(site.url))
        }
        return true
    }

    /** True when [uri] was opened somewhere else (or refused), so this page must not follow it. */
    private fun handledElsewhere(uri: Uri): Boolean {
        if (!isCurrent() || blockedSignIn(uri.toString())) return true
        val route = Route.of(uri.toString(), site, prefs.sites)
        if (route == Route.Stay) return false
        loading = -1
        host.onTabChanged(this)
        if (route == Route.Block) return true
        val siteId = (route as? Route.Switch)?.siteId
        when (gate.decide(toListedSite = siteId != null, free = host.canAsk(this))) {
            LinkGate.Decision.ASK -> host.askToOpen(this, siteId, uri)
            LinkGate.Decision.OPEN -> host.openOutside(uri)
            LinkGate.Decision.BLOCK -> if (host.canAsk(this) && gate.tellBlocked()) host.sayBlocked(R.string.link_blocked)
        }
        return true
    }

    // ── notifications ────────────────────────────────────────────────

    /** The box is gone; [site] has the answer, if there was one. */
    fun notesAnswered() { if (isCurrent()) notes.answered(site) }

    fun noteTapped(key: String) { if (isCurrent()) notes.tapped(key) }

    fun noteSwiped(key: String) { if (isCurrent()) notes.closed(key) }

    private fun setIdentity(view: WebView) {
        val defaultAgent = WebSettings.getDefaultUserAgent(activity)
        val agent = SiteIdentity.web(defaultAgent, BuildConfig.VERSION_NAME, site.identifyApp, site.display.desktop)
        // A redundant UA assignment can trigger another load; avoid it.
        if (view.settings.userAgentString != (agent ?: defaultAgent)) {
            view.settings.userAgentString = agent
        }
    }

    private fun setDisplay(view: WebView) {
        val settings = view.settings
        settings.textZoom = site.display.textZoom.takeIf { it != 0 } ?: defaultTextZoom
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, site.display.darkPages)
        }
    }

    // ── WebView ──────────────────────────────────────────────────────

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun configure() {
        if (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            // Many home dashboards have no phone layout: show them whole, and let fingers zoom.
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            // Left on for files picked to upload; pages can't open content: addresses (see intercept).
            allowContentAccess = true
            setGeolocationEnabled(false)
        }
        // Presentation and the separate optional app identity are set before loading.
        setDisplay(web)
        setIdentity(web)
        // The app's background until the page paints, so dark mode has no white flash.
        web.setBackgroundColor(activity.getColor(R.color.bg))
        web.webViewClient = Client()
        web.webChromeClient = Chrome()
        notes.start()
        web.setDownloadListener { url, userAgent, disposition, type, size -> download(url, userAgent, disposition, type, size) }
        web.setOnKeyListener { _, _, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                gate.onTouch()
                if (event.keyCode in enterKeys) {
                    val now = SystemClock.elapsedRealtime()
                    downloads.onTap(now)
                    if (healthyDownloadDocument() && host.canAsk(this)) exportTapAt = now
                }
                if (event.repeatCount == 0 && (event.keyCode in enterKeys || event.keyCode == KeyEvent.KEYCODE_SPACE)) {
                    fullscreenInput()
                }
            }
            false
        }
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var isTap = false
        web.setOnLongClickListener {
            // Do not replace text selection or guess the ambiguous linked-image
            // hit type. The platform supplies the native, synchronous hit URL.
            val hit = web.hitTestResult
            val target = when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> ContextTarget.link(hit.extra)
                WebView.HitTestResult.IMAGE_TYPE -> ContextTarget.picture(hit.extra, site.url)
                else -> null
            }
            if (target == null || contextStamp() == null) false else {
                isTap = false
                fullscreenActivation.clearInput()
                host.contextMenu(this, target)
            }
        }
        web.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) gate.onTouch()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x; downY = event.y
                    isTap = true
                    fullscreenInput()
                    askWhetherScrolled(event.x, event.y)
                }
                MotionEvent.ACTION_MOVE -> if (hypot(event.x - downX, event.y - downY) > slop) {
                    isTap = false
                    fullscreenActivation.clearInput()
                }
                MotionEvent.ACTION_UP -> if (isTap) {
                    val now = SystemClock.elapsedRealtime()
                    downloads.onTap(now)
                    if (healthyDownloadDocument() && host.canAsk(this)) exportTapAt = now
                }
                MotionEvent.ACTION_CANCEL -> fullscreenActivation.clearInput()
                // Two fingers zoom; they never refresh or grant a fullscreen takeover.
                MotionEvent.ACTION_POINTER_DOWN -> { touches++; pageScrolled = true; isTap = false; fullscreenActivation.clearInput() }
            }
            false
        }
    }

    private fun askWhetherScrolled(x: Float, y: Float) {
        val touch = ++touches
        pageScrolled = true
        // CSS pixels inside the visible part of the page, whatever its zoom.
        @Suppress("DEPRECATION")
        val scale = web.scale.takeIf { it > 0 } ?: activity.resources.displayMetrics.density
        web.evaluateJavascript(scrolledJs(x / scale, y / scale)) { if (touch == touches) pageScrolled = it != "false" }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val url = uri.toString()
            // Frames inside the page load what they like, but don't open apps.
            if (!request.isForMainFrame) {
                // A subframe navigation is never proof for a top-level attachment.
                // Retain its target even if WebView intercepts only the initial redirect.
                downloadMethods.reject(url, request.method, mainFrame = false)
                return Address.parse(url) == null && uri.scheme !in setOf("about", "data", "blob")
            }
            downloadMethods.invalidate()
            if (request.isRedirect) downloadMethods.reject(url, request.method)
            contextEpoch.invalidate()
            invalidatePageExport()
            fullscreenActivation.clear()
            if (request.hasGesture()) freshNavigation.cancel()
            if (blockedSignIn(url)) return true
            gate.onNavigation(request.isRedirect, request.hasGesture())
            // Only right after the user opened the site: a page can't bring this screen up later.
            if (request.isRedirect && gate.isFirstLoad && Route.of(url, site, prefs.sites) == Route.Outside && Route.isMove(url, site)) {
                Route.movedAddress(url, site)?.let {
                    fail(Problem.Moved(prefs.lastPage(site), it))
                    return true
                }
            }
            if (handledElsewhere(uri)) return true
            // WebView intercepts only the initial request on redirects; do not
            // invent evidence for a final URL or a form response.
            if (!request.isRedirect) expectDownloadRequest(url, request.method)
            asking(url)
            return false
        }

        /** Not on the main thread. Keeps other sites and the phone's files out of reach, and notes which ports are in use. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            blocked(request)?.let {
                downloadMethods.reject(url, request.method, mainFrame = request.isForMainFrame)
                return it
            }
            // shouldOverrideUrlLoading isn't invoked for every navigation (e.g. POST).
            if (request.isForMainFrame && BrowserOpening.googleSignIn(url)) {
                downloadMethods.reject(url, request.method)
                activity.runOnUiThread { if (!closed) blockedSignIn(url) }
                return Profiles.blockedResponse()
            }
            ports.onRequest(url, newPage = request.isForMainFrame)
            // DownloadListener has no frame/request ID. A subresource observation
            // can poison same-URL evidence but can never establish a main-frame GET.
            if (request.isRedirect) downloadMethods.reject(url, request.method, mainFrame = request.isForMainFrame)
            else downloadMethods.observe(url, request.method, mainFrame = request.isForMainFrame)
            if (request.isForMainFrame) activity.runOnUiThread {
                if (!closed) {
                    contextEpoch.invalidate()
                    invalidatePageExport()
                    asking(url)
                }
            }
            return null
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            downloadMethods.pageStarted(url)
            contextEpoch.invalidate()
            invalidatePageExport()
            fullscreenActivation.clear()
            if (url != null && blockedSignIn(url)) {
                view.stopLoading()
                return
            }
            popupLogins.newPage()
            pageToolsGeneration++
            pageFinished = false
            loading = 0
            host.onTabChanged(this@SiteTab)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            downloadMethods.pageFinished(url)
            settled(url)
            if (Address.samePage(url, web.url)) pageFinished = true
            loading = -1
            host.onTabChanged(this@SiteTab)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            downloadMethods.invalidate()
            // Even A -> B -> A SPA/history transitions invalidate the old menu,
            // picture share, and generated export consent.
            contextEpoch.invalidate()
            invalidatePageExport()
            downloads.onNewPage()
            // Also fires for pages that change address without a full load; those were never asked for.
            if (Address.samePage(url, arriving)) arriving = null
            settled(url)
            // A fragment or SPA history change invalidates an open menu and fullscreen grants.
            fullscreenActivation.clear()
            host.onTabChanged(this@SiteTab)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame || problem is Problem.Certificate) return
            if (Address.samePage(request.url.toString(), loggedOutUrl)) return
            fail(Problem.Unreachable(request.url.toString(), error.errorCode, error.description?.toString()))
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Never let through; a certificate the user installed on the phone does not end up here.
            handler.cancel()
            if (Address.samePage(error.url, askedUrl) || web.url == null) fail(Problem.Certificate(error.url, error.primaryError))
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!isCurrent() || !request.isForMainFrame) return
            val url = request.url.toString()
            failedUrl = url
            if (response.statusCode != 401) return
            val popupLogin = HttpAuth.offersPopup(response.responseHeaders)
            val now = SystemClock.elapsedRealtime()
            val action = LoginRule.decide(url, site.loginUrl, popupLogin, guard.alreadyOpened(now))
            if (action != LoginRule.Action.SHOW_PAGE) loggedOutUrl = url
            when (action) {
                LoginRule.Action.SHOW_PAGE -> Unit
                LoginRule.Action.POPUP_CANCELLED -> fail(Problem.LoginCancelled(url))
                LoginRule.Action.ASK_FOR_ADDRESS -> fail(Problem.NeedsLoginPage(url))
                LoginRule.Action.STILL_LOGGED_OUT -> fail(Problem.StillLoggedOut(url))
                LoginRule.Action.OPEN_LOGIN_PAGE -> {
                    guard.onOpened(now)
                    val login = site.loginUrl!!
                    view.post { if (isCurrent() && Address.safeNetworkUrl(login) && Address.sameOrigin(login, site.url) && !blockedSignIn(login)) web.loadUrl(login) }
                }
            }
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String?) {
            if (!isCurrent()) return handler.cancel()
            val name = host.lowercase()
            // Also called for what a page loads in the background, which may be the only thing with a login.
            val port = ports.portFor(name)
            val owner = LoginOwner.of(name, port, site.url)
            if (owner == LoginOwner.FOREIGN) return handler.cancel()
            val scope = if (owner == LoginOwner.OWN) LoginScope(name, port!!, realm.orEmpty()) else null
            val key = LoginKey(name, scope)
            val firstTry = handler.useHttpAuthUsernamePassword()
            if (!firstTry && scope != null) logins.markRefused(scope)
            val ready = scope?.let { logins.toSend(it, Address.isHttps(site.url)) }
            val refused = scope != null && logins.wasRefused(scope)
            when (PopupRule.decide(firstTry, ready != null, popupLogins.isCancelled(key))) {
                PopupRule.Action.USE_SAVED -> handler.proceed(ready!!.user, ready.password)
                PopupRule.Action.REFUSE -> handler.cancel()
                PopupRule.Action.ASK -> {
                    popupLogins.add(key, wasWrong = !firstTry || refused, handler)
                    this@SiteTab.host.askLogin(this@SiteTab)
                }
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (isCurrent()) host.onTabGone(this@SiteTab, detail.didCrash())
            return true
        }
    }

    /** The answer in place of a request the site may not make, or null when it may. Any thread. */
    private fun blocked(request: WebResourceRequest): WebResourceResponse? =
        if (closed) Profiles.blockedResponse()
        else if (!RequestRule.isBlocked(request.url.toString(), ownOrigin, Prefs.listedOrigins)) null
        // As a page (a form sent to another site), it should say why it is empty.
        else Profiles.blockedResponse(if (request.isForMainFrame) activity.getString(R.string.blocked_page) else "")

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (loading < 0) return
            loading = if (newProgress >= 100) -1 else newProgress
            host.onTabChanged(this@SiteTab)
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
            isCurrent() && host.isShown(this@SiteTab) && host.chooseFiles(this@SiteTab, callback, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            val eligible = !closed && host.isShown(this@SiteTab) && problem == null
            if (fullscreenActivation.consume(SystemClock.elapsedRealtime(), eligible, pageToolsGeneration, web.url)) {
                host.showFullscreen(this@SiteTab, view, callback)
            } else callback.onCustomViewHidden()
        }

        @Deprecated("Legacy WebView overload; never force a page-requested orientation")
        override fun onShowCustomView(view: View, requestedOrientation: Int, callback: CustomViewCallback) =
            onShowCustomView(view, callback)

        override fun onHideCustomView() = host.hideFullscreen(this@SiteTab)

        override fun onPermissionRequest(request: PermissionRequest) = request.deny()

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            callback.invoke(origin, false, false)

        // Message boxes only from the site on screen.
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult) = refuseWhenHidden(result)
        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult) = refuseWhenHidden(result)
        override fun onJsPrompt(view: WebView, url: String?, message: String?, value: String?, result: JsPromptResult) =
            refuseWhenHidden(result)

        private fun refuseWhenHidden(result: JsResult): Boolean {
            if (host.isShown(this@SiteTab)) return false
            result.cancel()
            return true
        }

        /** Links that want a new window follow the same rules as any other link. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isCurrent() || !isUserGesture || !host.isShown(this@SiteTab)) return false
            gate.onWindow()
            popup?.destroy()
            // The new window belongs to the page that opened it, so to the same storage.
            val probe = WebView(activity).also { Profiles.attach(it, site) }
            popup = probe
            fun done() = probe.post {
                if (popup === probe) {
                    popup = null
                    probe.destroy()
                }
            }
            probe.webViewClient = object : WebViewClient() {
                private var first = true

                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    // The tap that opened the window counts for its first address only.
                    if (!first) gate.onNavigation(request.isRedirect, request.hasGesture())
                    first = false
                    if (!handledElsewhere(request.url)) load(request.url.toString(), byPage = true)
                    done()
                    return true
                }

                override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest) = blocked(request)

                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                    done()
                    return true
                }
            }
            probe.setDownloadListener { url, userAgent, disposition, type, size ->
                download(url, userAgent, disposition, type, size, source = probe)
                done()
            }
            (resultMsg.obj as WebView.WebViewTransport).webView = probe
            resultMsg.sendToTarget()
            return true
        }
    }

    // ── downloads ────────────────────────────────────────────────────

    private fun download(url: String, userAgent: String?, disposition: String?, type: String?, size: Long, source: WebView = web) {
        if (!isCurrent()) return
        val scheme = url.substringBefore(':', "").lowercase()
        if ((scheme == "http" || scheme == "https") && !DownloadRules.allowedHop(url, site.url, Prefs.listedOrigins)) {
            host.downloadFailed(R.string.download_unknown)
            return
        }
        val generated = url.startsWith("blob:") || url.startsWith("data:")
        if (generated && (problem != null || source !== web || !Address.sameOrigin(web.url, site.url))) {
            downloads.onNewPage()
            host.pageExportFailed(this, R.string.download_blob_changed)
            return
        }
        if ((url.startsWith("data:") && url.length > PageExport.MAX_ENCODED) ||
            (url.startsWith("blob:") && url.length > 8192)) {
            host.pageExportFailed(this, R.string.download_blob_big)
            return
        }
        if (generated && ((url.startsWith("data:") && url.indexOf(',') !in 5 until PageExport.HEADER_MAX) ||
                (type?.length ?: 0) > PageExport.HEADER_MAX)) {
            host.pageExportFailed(this, R.string.download_blob_failed)
            return
        }
        // Do not keep a potentially huge data URL as a failed page address.
        if (!generated) failedUrl = url // Not a page to come back to.
        loading = -1
        host.onTabChanged(this)
        val at = if (generated) null else Address.parse(url)
        val own = Address.parse(site.url)!!.base
        val file = when {
            url.startsWith("blob:") -> {
                // A temporary popup has no durable document to retrieve this object from.
                // Never read a blob in a different WebView, even one sharing site storage.
                val page = source.url
                if (source !== web || page == null || !Address.sameOrigin(url.removePrefix("blob:"), page)) {
                    host.pageExportFailed(this, R.string.download_blob_failed)
                    return
                }
                blob(url, disposition, type, own, page)
            }
            url.startsWith("data:") -> {
                val kind = type?.ifEmpty { null } ?: DownloadRules.dataType(url)
                val name = Downloads.nameFor("", disposition?.takeIf { it.length <= 8192 }, kind)
                dataOffer(url, source, name, kind, own)
            }
            at != null -> {
                val proof = if (source === web && problem == null && Address.sameOrigin(web.url, site.url))
                    downloadMethods.claim(url) else null
                if (proof == null) {
                    downloads.onNewPage()
                    host.pageExportFailed(this, R.string.download_method_unknown)
                    return
                }
                val name = Downloads.nameFor(url, disposition, type)
                val revision = site
                var reported = false
                fun current(): Boolean {
                    val valid = healthyDownloadDocument() && source === web &&
                        SiteStorage.sameRevision(prefs.site(revision.id), revision) && downloadMethods.current(proof)
                    if (!valid && !reported && isCurrent()) {
                        reported = true
                        host.pageExportFailed(this, R.string.download_method_unknown)
                    }
                    return valid
                }
                FileOffer(name, type, size, at.base, start = {
                    if (current()) host.download(this, proof, name, userAgent, type)
                }, current = ::current)
            }
            else -> return host.downloadFailed(R.string.download_unknown)
        }
        val now = SystemClock.elapsedRealtime()
        val visibleConsent = if (generated) {
            val tapped = exportTapAt?.let { now - it in 0L..DownloadGate.TAP_MS } == true
            exportTapAt = null
            tapped && healthyDownloadDocument() && host.canAsk(this)
        } else healthyDownloadDocument() && host.canAsk(this)
        when (downloads.decide(file, file.installable, visibleConsent, now)) {
            DownloadGate.Decision.START -> { file.prepare(); file.start() }
            DownloadGate.Decision.ASK -> { file.prepare(); host.askDownload(this) }
            DownloadGate.Decision.BLOCK -> if (host.isShown(this) && downloads.tellBlocked()) host.sayBlocked(R.string.download_blocked)
        }
    }

    fun nextDownload(): FileOffer? {
        while (true) {
            val next = downloads.next() ?: return null
            if (next.current()) return next
            downloads.answer(next, true).forEach { it.drop() }
        }
    }

    fun downloadAnswered(file: FileOffer, yes: Boolean) {
        if (!isCurrent()) return
        downloads.answerCurrent(file, yes, { it.current() }, { it.drop() })
            .forEach { if (yes && it.current()) it.start() else it.drop() }
    }

    /** Data addresses already contain their bytes, but still hold the exact page's consent. */
    private fun dataOffer(url: String, source: WebView, name: String, kind: String?, own: String): FileOffer {
        val size = DownloadRules.dataSize(url)
        val generation = exportEpoch
        val page = web.url
        val deadline = SystemClock.elapsedRealtime() + PageExport.TIME_MS
        val token = Any()
        var payload: String? = url
        var failure = R.string.download_blob_changed
        var reported = false
        lateinit var file: FileOffer
        lateinit var cancel: () -> Unit
        fun report(res: Int) {
            if (reported || !isCurrent()) return
            reported = true
            host.pageExportFailed(this, res)
        }
        fun end(notify: Boolean) {
            payload = null
            PageExport.release(token)
            if (cancelPageExport === cancel) {
                cancelPageExport = null
                dropPageExport = null
            }
            if (downloads.discard(file) && notify && host.pageExportVisible(this)) report(failure)
        }
        cancel = { end(true) }
        fun prepare() {
            if (source !== web || page == null) { cancel(); return }
            if (!PageExport.reserve(token)) { failure = R.string.download_blob_busy; cancel(); return }
            cancelPageExport = cancel
            dropPageExport = { end(false) }
            web.postDelayed({ if (cancelPageExport === cancel) cancel() }, PageExport.TIME_MS)
        }
        fun start() {
            val data = payload
            end(false)
            if (data == null || !healthyDownloadDocument() || web.url != page || exportEpoch != generation ||
                SystemClock.elapsedRealtime() >= deadline) {
                report(failure)
            } else if (!PageExport.validData(data) ||
                (DownloadRules.isInstallable(name, DownloadRules.dataType(data)) && !DownloadRules.isInstallable(name, kind))) {
                report(R.string.download_blob_failed)
            } else host.saveDataUrl(data, name)
        }
        fun current(): Boolean {
            if (payload != null && isCurrent() && problem == null && web.url == page &&
                exportEpoch == generation && SystemClock.elapsedRealtime() < deadline) return true
            end(true)
            if (host.pageExportVisible(this)) report(failure)
            return false
        }
        file = FileOffer(name, kind, size, own, ::prepare, ::start, { end(false) }, current = ::current)
        return file
    }

    /**
     * blob: files exist only inside the page. The page is asked to turn one into text, and
     * the app then collects that text in pieces. The page gets no way to call the app. The
     * asking is done at once, as pages often throw the file away right after offering it.
     */
    private fun blob(url: String, disposition: String?, type: String?, own: String, page: String): FileOffer {
        val name = Downloads.nameFor("", disposition?.takeIf { it.length <= 8192 }, type)
        val generation = exportEpoch
        val state = BlobRead(generation, page, SystemClock.elapsedRealtime())
        val key = "window['_sy${UUID.randomUUID().toString().replace("-", "")}']"
        var prepared = false
        var failure = R.string.download_blob_changed
        var reported = false
        lateinit var file: FileOffer
        lateinit var cancel: () -> Unit

        // Once approved, collection may finish while hidden, but only from the
        // same healthy original document of the saved site's own origin.
        fun sameDocument() = isCurrent() && problem == null && Address.sameOrigin(page, site.url) &&
            web.url == page && exportEpoch == generation
        fun live() = sameDocument() && state.live(exportEpoch, web.url, SystemClock.elapsedRealtime())
        fun report(res: Int) {
            if (reported || !isCurrent()) return
            reported = true
            host.pageExportFailed(this, res)
        }
        fun terminal(res: Int?, data: String? = null) {
            if (!state.finish()) return
            if (cancelPageExport === cancel) {
                cancelPageExport = null
                dropPageExport = null
            }
            if (state.approved) host.pageExportProgress(this, active = false)
            PageExport.release(state)
            val waiting = downloads.discard(file)
            // Only delete our random scratch key, not page data; no capture on the new document.
            if (prepared && isCurrent() && Address.sameOrigin(web.url, page)) {
                try { web.evaluateJavascript("delete $key", null) } catch (_: RuntimeException) { }
            }
            if (res != null) {
                failure = res
                if (state.approved || waiting && host.pageExportVisible(this)) report(res)
            } else if (data != null && sameDocument()) {
                host.saveDataUrl(data, name)
            }
        }
        cancel = { terminal(R.string.download_blob_changed) }
        fun check(): Boolean {
            if (live()) return true
            terminal(if (sameDocument()) R.string.download_blob_failed else R.string.download_blob_changed)
            return false
        }
        fun collect() {
            if (!check()) return
            if (state.remaining == 0) {
                val data = state.data()
                val actual = data?.let(PageExport::blobType)
                // Don't bypass app-download confirmation under an earlier generic name.
                if (data == null || actual == null ||
                    (DownloadRules.isInstallable(name, actual) && !DownloadRules.isInstallable(name, type))) {
                    terminal(R.string.download_blob_failed)
                } else terminal(null, data)
                return
            }
            try {
                web.evaluateJavascript("$key.d.substr(${state.offset}, ${PageExport.PIECE})") { result ->
                    if (!check()) return@evaluateJavascript
                    if (result == null || result.length > PageExport.PIECE * 6 + 2 || !state.append(jsText(result))) terminal(R.string.download_blob_failed)
                    else collect()
                }
            } catch (_: RuntimeException) { terminal(R.string.download_blob_failed) }
        }
        fun poll() {
            if (!check()) return
            try {
                web.evaluateJavascript("$key ? $key.s + ':' + ($key.d || '').length : 'bad:0'") { result ->
                    if (!check()) return@evaluateJavascript
                    val answer = result?.takeIf { it.length <= 64 }?.let(::jsText).orEmpty().split(':')
                    when (answer[0]) {
                        "ok" -> if (state.begin(answer.getOrNull(1)?.toIntOrNull() ?: 0)) collect()
                            else terminal(R.string.download_blob_failed)
                        "big" -> terminal(R.string.download_blob_big)
                        "wait" -> web.postDelayed(::poll, 200)
                        else -> terminal(R.string.download_blob_failed)
                    }
                }
            } catch (_: RuntimeException) { terminal(R.string.download_blob_failed) }
        }
        fun prepare() {
            if (!check()) return
            // One bounded pending generated payload across tabs, not many 20 MiB strings.
            if (!PageExport.reserve(state)) { terminal(R.string.download_blob_busy); return }
            cancelPageExport = cancel
            dropPageExport = { terminal(null) }
            prepared = true
            web.postDelayed({ if (cancelPageExport === cancel) terminal(R.string.download_blob_failed) }, PageExport.TIME_MS)
            try {
                web.evaluateJavascript(
                    """
                    (function () {
                      if (location.href !== ${JSONObject.quote(page)}) return;
                      $key = {s: 'wait'};
                      fetch(${JSONObject.quote(url)}).then(function (r) { return r.blob(); }).then(function (b) {
                        if (!$key) return;
                        if (b.size > ${PageExport.MAX_BYTES}) { $key = {s: 'big'}; return; }
                        var r = new FileReader();
                        r.onload = function () { if ($key) $key = {s: 'ok', d: r.result}; };
                        r.onerror = function () { if ($key) $key = {s: 'bad'}; };
                        r.readAsDataURL(b);
                      }).catch(function () { if ($key) $key = {s: 'bad'}; });
                    })()
                    """.trimIndent(), null,
                )
            } catch (_: RuntimeException) { terminal(R.string.download_blob_failed) }
        }
        fun start() {
            if (state.approved) return
            if (!healthyDownloadDocument()) { terminal(R.string.download_blob_changed); report(failure); return }
            if (!state.approve()) { report(failure); return }
            if (check()) {
                host.pageExportProgress(this, active = true)
                poll()
            }
        }
        // Discard explicitly declined offers without reporting a failure.
        fun drop() { terminal(null) }
        fun current(): Boolean {
            if (live()) return true
            val res = if (sameDocument()) R.string.download_blob_failed else R.string.download_blob_changed
            terminal(res)
            if (host.pageExportVisible(this)) report(res)
            return false
        }
        file = FileOffer(name, type, 0, own, ::prepare, ::start, ::drop, current = ::current)
        return file
    }

    private fun jsText(result: String?): String? = try {
        JSONTokener(result ?: "null").nextValue() as? String
    } catch (_: JSONException) {
        null
    }

    private companion object {
        val enterKeys = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER)

        fun freshJs(url: String, from: String) = """
            (function (to, from) {
              try {
                if (new URL(from).href !== location.href) return false;
                var u = new URL(to);
                if (u.href.split('#')[0] !== location.href.split('#')[0]) return false;
                history.replaceState(null, '', u.href);
                location.reload();
                return true;
              } catch (err) { return false; }
            })(${JSONObject.quote(url)}, ${JSONObject.quote(from)})
        """.trimIndent()

        /**
         * True when the page, or a scrolling part of it under the finger, is not at its top.
         * A frame from another site can't be asked, so it counts as scrolled.
         */
        fun scrolledJs(x: Float, y: Float) = """
            (function (x, y) {
              function down(e) {
                if (!(e.scrollTop > 0)) return false;
                var o = getComputedStyle(e).overflowY;
                return o === 'auto' || o === 'scroll' || o === 'overlay';
              }
              function look(doc, x, y) {
                var s = doc.scrollingElement || doc.documentElement;
                if (s && s.scrollTop > 0) return true;
                if (doc.body && doc.body.scrollTop > 0) return true;
                var e = doc.elementFromPoint(x, y);
                while (e && e.shadowRoot) {
                  var i = e.shadowRoot.elementFromPoint(x, y);
                  if (!i || i === e) break;
                  e = i;
                }
                if (e && e.tagName === 'IFRAME') {
                  var r = e.getBoundingClientRect();
                  if (!e.contentDocument || look(e.contentDocument, x - r.left, y - r.top)) return true;
                }
                while (e) {
                  if (e !== doc.body && e !== doc.documentElement && down(e)) return true;
                  e = e.parentElement || (e.getRootNode && e.getRootNode().host) || null;
                }
                return false;
              }
              try { return look(document, x, y); } catch (err) { return true; }
            })($x, $y)
        """.trimIndent()
    }
}
