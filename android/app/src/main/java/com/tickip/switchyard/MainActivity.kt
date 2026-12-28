package com.tickip.switchyard

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityNodeInfo
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlin.math.hypot

/**
 * The sites, one on screen at a time, and the round button that swaps between them.
 *
 * What to show always comes from [Prefs.currentId]: other screens and home screen icons
 * only change that (or the list), and [catchUp] brings the screen in line on resume.
 */
class MainActivity : Activity(), SiteTab.Host, SitePicker.Actions, Downloads.Listener {

    companion object {
        /** Normal idle-cache count including the current site; active owners are exempt. */
        private const val MAX_LOADED = 4
        private const val REQUEST_FILES = 1
        private const val FILES_PENDING = "file_chooser_pending"
        private const val REQUEST_NOTIFICATIONS = 2
    }

    private lateinit var prefs: Prefs
    private lateinit var logins: LoginStore
    private lateinit var prompter: LoginPrompter
    private lateinit var links: LinkPrompter
    private lateinit var picker: SitePicker
    private lateinit var pageTools: PageTools
    private lateinit var fullscreen: FullscreenView
    private var updates: ChannelUpdates? = null
    private lateinit var downloadBar: Bar
    private data class DownloadNotice(val text: String, val actionRes: Int? = null,
                                      val action: () -> Unit = {}, val autoDismiss: Boolean = false)
    private var downloadProgressText: String? = null
    private var lastDownloadNotice: DownloadNotice? = null
    private var collectingExport: SiteTab? = null
    private val completedDialogs by lazy { CompletedDownloadDialogs(this) }

    private lateinit var content: View
    private lateinit var sitesPane: FrameLayout
    private var wide = false
    private var panePointer = false

    private lateinit var stage: View
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var pages: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var switchButton: ImageButton
    private lateinit var notice: View

    private val tabs = mutableMapOf<String, SiteTab>()

    /** Track visible and hidden tabs; explicit work can temporarily exceed the idle-cache cap. */
    private val recent = RecentSites(MAX_LOADED - 1, ::keepLoaded)

    /** History of sites that are not loaded any more; kept in memory only. */
    private var dropped = SavedPages<Bundle>()
    private var shown: SiteTab? = null

    /** A site and the page to open there, from a tapped alert; for the next [catchUp]. */
    private var wanted: Pair<String, String>? = null

    /** A confirmed share, checked again against the current site list just before opening. */
    private var approvedShare: SharedLink? = null

    /** A site and which of its page's notifications was tapped; for the page, once it is on screen. */
    private var tapped: Pair<String, String>? = null

    /** The site whose page waits for Android's own question about notifications. */
    private var askingAndroid: SiteTab? = null

    /** Sites that ran in the background before this screen was rebuilt; to be loaded again. */
    private var revive = emptyList<String>()
    private val settler = { settle() }
    private val resetTabs: (Set<String>) -> Unit = { ids ->
        // Do not preserve history or stale alert-driven navigation for the old profile.
        ids.forEach(::forgetTab)
        revive = revive.filterNot { it in ids }
        if (wanted?.first?.let { it in ids } == true) wanted = null
        if (tapped?.first?.let { it in ids } == true) tapped = null
        if (askingAndroid?.site?.id?.let { it in ids } == true) askingAndroid = null
    }
    private val closeBrowserTabs: (Set<String>) -> Unit = { ids -> ids.forEach(::forgetTab) }
    private var appNotice: AlertDialog? = null
    private var browserDialog: AlertDialog? = null
    private var positionDialog: AlertDialog? = null
    private var noticeKey: Pair<String, String>? = null
    private var pageFocusMode = ViewGroup.FOCUS_BEFORE_DESCENDANTS
    private var pageAccessibilityMode = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private var fileChooser = FileChooserGate<SiteTab, Array<Uri>>()
    private var onScreen = false
    private var rebuildingChrome = false
    private lateinit var chromeConfig: Configuration
    private var edgeWindow: EdgeWindow? = null
    private var gestureMargins = EdgeSides.ZERO
    private var removePlatformBack: (() -> Unit)? = null

    /** True while the first touch of a gesture is being passed around. */
    private var touchIsStarting = false

    // ── life of the screen ───────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A rebuilt Activity no longer owns the old WebView/callback, but
        // the picker may still return its result. Keep that request reserved.
        fileChooser = FileChooserGate(savedInstanceState?.getBoolean(FILES_PENDING) == true)
        setContentView(R.layout.activity_main)
        chromeConfig = Configuration(resources.configuration)
        prefs = Prefs(this)
        Profiles.start(this, prefs)
        logins = LoginStore(this)
        prompter = LoginPrompter(this, logins)
        links = LinkPrompter(this)
        picker = SitePicker(this, prefs, this)
        pageTools = PageTools(this, current = { shown }, openOutside = ::openOutside,
            confirmFullscreen = { tab, generation, address ->
                canAsk(tab) && !isFinishing && !isDestroyed && tab.confirmFullscreen(generation, address)
            })
        fullscreen = FullscreenView(this, findViewById(R.id.main_content), findViewById(R.id.fullscreen_surface))
        updates = ChannelUpdates(this, prefs)
        downloadBar = Bar(findViewById(R.id.download_bar))
        content = findViewById(R.id.main_content)
        sitesPane = findViewById(R.id.sites_pane)
        bindNativeViews()
        // Measured rectangle, not a device class. The inset listener may change
        // padding without changing outer bounds, so inspect after global layout.
        content.viewTreeObserver.addOnGlobalLayoutListener { updateWidePane() }
        content.viewTreeObserver.addOnGlobalFocusChangeListener { old, next ->
            val wasPane = picker.belongsToPane(old)
            val isPane = picker.belongsToPane(next)
            if (isPane && !wasPane) shown?.revokeFullscreenAuthorization()
            // Only departure from the whole current pane (not an internal row/
            // search/group focus change) permits a queued detail prompt retry.
            if (wasPane && !isPane) pickerClosed()
        }
        stage.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) placeButton()
        }
        setUpSwipe()
        edgeWindow = EdgeWindow.attach(this, findViewById(R.id.main_root), findViewById(R.id.main_content)) {
            gestureMargins = it
            if (stage.width > 0 && stage.height > 0) placeButton()
        }

        // For an unavoidable Activity recreation, transfer history in memory. After process
        // death only each site's previously saved last address can be restored.
        @Suppress("DEPRECATION")
        (lastNonConfigurationInstance as? Rebuilt)?.let {
            dropped = it.pages
            revive = it.background
        }

        val rebuilt = savedInstanceState != null
        updates?.onCreate(rebuilt)
        Downloads.listener = this
        Background.listener = settler
        SiteDataReset.closeTabs = resetTabs
        SiteChanges.closeBrowserTabs = closeBrowserTabs
        WebNotes.onSwiped = { site, key -> tabs[site]?.noteSwiped(key) }
        if (!rebuilt) {
            takeIntent(intent)
            if (prefs.sites.isEmpty()) edit(null)
        }
    }

    private fun updateWidePane() {
        if (isFinishing || isDestroyed || rebuildingChrome || fullscreen.isShowing || content.width <= 0) return
        val next = WideLayout.usesPane(content.width, content.paddingLeft, content.paddingRight,
            resources.displayMetrics.density)
        if (next == wide) return
        wide = next
        panePointer = false
        shown?.revokeFullscreenAuthorization()
        // A breakpoint change dismisses only native picker state; the detail
        // stage, pages, swipe parent, and WebViews remain mounted in place.
        picker.setPane(if (wide) sitesPane else null)
        sitesPane.visibility = if (wide) View.VISIBLE else View.GONE
        switchButton.visibility = if (wide) View.GONE else View.VISIBLE
    }

    private fun bindNativeViews() {
        stage = findViewById(R.id.stage)
        swipe = findViewById(R.id.swipe)
        pages = findViewById(R.id.pages)
        progress = findViewById(R.id.progress)
        switchButton = findViewById(R.id.switch_button)
        notice = findViewById(R.id.notice)
        setUpSwitchButton()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        val changed = chromeConfig.diff(newConfig)
        chromeConfig = Configuration(newConfig)
        // WebView reads the app theme for its page colour-scheme. Rebase the Activity's
        // two platform themes before dispatching the new configuration to the existing views.
        theme.rebase()
        if (!NativeChrome.needsRebind(changed)) {
            super.onConfigurationChanged(newConfig)
            return
        }
        rebuildingChrome = true
        try {
            super.onConfigurationChanged(newConfig)
            completedDialogs.dismiss()
            // No old native confirmation must survive a theme/language change. Keep the live
            // document, print adapter, file chooser gate, downloads and updater owners.
            tabs.values.forEach { it.revokeFullscreenAuthorization() }
            fullscreen.hide()
            pageTools.dismiss()
            picker.hide()
            picker.setPane(null)
            links.hide()
            prompter.hide()
            positionDialog?.dismiss()
            positionDialog = null
            browserDialog?.dismiss()
            browserDialog = null
            appNotice?.dismiss()
            appNotice = null
            // Restore the previous page's traversal mode before replacing an active notice.
            if (notice.visibility == View.VISIBLE) {
                swipe.importantForAccessibility = pageAccessibilityMode
                swipe.descendantFocusability = pageFocusMode
            }
            noticeKey = null

            // Replace only native chrome. Neither WebView, pages container, swipe parent,
            // nor fullscreen surface is detached/reparented, saved, restored or reloaded.
            val fresh = layoutInflater.inflate(R.layout.activity_main, null)
            for (id in intArrayOf(R.id.page_toolbar, R.id.find_panel, R.id.download_bar,
                R.id.progress, R.id.notice, R.id.switch_button)) replaceNativeView(fresh, id)
            bindNativeViews()
            sitesPane.setBackgroundColor(getColor(R.color.surface))
            // Density changes require a new native pane width and themed rows.
            sitesPane.layoutParams = (sitesPane.layoutParams).apply {
                width = (WideLayout.PANE_WIDTH_DP * resources.displayMetrics.density).toInt()
            }
            if (wide) picker.setPane(sitesPane)
            switchButton.visibility = if (wide) View.GONE else View.VISIBLE
            pageTools.rebind()
            downloadBar.rebind(findViewById(R.id.download_bar))
            updates?.rebind { id -> replaceNativeView(fresh, id) }
            swipe.setColorSchemeResources(R.color.accent)
            swipe.setProgressBackgroundColorSchemeResource(R.color.surface)
            buttonAt = null
            if (stage.width > 0 && stage.height > 0) placeButton()
            updateWindowColours()
            tabs.values.forEach { it.web.invalidate() }
            render()
        } finally {
            rebuildingChrome = false
        }
        // Restart only native prompt presentation, never the page/document.
        window.decorView.post {
            updateWidePane()
            if (onScreen && hasWindowFocus()) {
                shown?.let { tab -> askLogin(tab); askDownload(tab) }
                tellAboutSharedStorage()
                tellAboutPrinterLogin()
                tellAboutFeed()
            }
        }
    }

    private fun replaceNativeView(fresh: View, id: Int): View {
        val old = findViewById<View>(id)
        val replacement = fresh.findViewById<View>(id)
        val parent = old.parent as ViewGroup
        val index = parent.indexOfChild(old)
        val params = replacement.layoutParams
        (replacement.parent as ViewGroup).removeView(replacement)
        parent.removeViewAt(index)
        parent.addView(replacement, index, params)
        return replacement
    }

    @Suppress("DEPRECATION") // API 29 uses classic system UI flags.
    private fun updateWindowColours() {
        window.setBackgroundDrawable(ColorDrawable(getColor(R.color.bg)))
        edgeWindow?.let {
            it.refreshColours()
            return
        }
        window.statusBarColor = getColor(R.color.surface)
        window.navigationBarColor = getColor(R.color.bg)
        val light = resources.getBoolean(R.bool.light_bars)
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController
            if (controller != null) {
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                controller.setSystemBarsAppearance(if (light) mask else 0, mask)
                return
            }
        }
        val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = (window.decorView.systemUiVisibility and mask.inv()) or
            (if (light) mask else 0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        links.hide()
        completedDialogs.dismiss()
        positionDialog?.dismiss()
        shown?.revokeFullscreenAuthorization()
        fullscreen.hide()
        browserDialog?.dismiss()
        browserDialog = null
        pageTools.dismiss()
        takeIntent(intent)
    }

    /** External shortcuts only identify saved sites. A shared address needs an unconsumed, in-memory user approval. */
    private fun takeIntent(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        approvedShare = null
        when (intent.action) {
            HomeScreen.ACTION_OPEN_SITE -> {
                val site = prefs.site(intent.getStringExtra(HomeScreen.EXTRA_SITE_ID))
                if (site != null) {
                    prefs.currentId = site.id
                    wanted = Alerts.opened(this, site, intent.getStringExtra(HomeScreen.EXTRA_ITEM_ID))?.let { site.id to it }
                    intent.getStringExtra(HomeScreen.EXTRA_NOTE_KEY)?.let {
                        WebNotes.close(this, site.id, it)
                        tapped = site.id to it
                    }
                } else Toast.makeText(this, R.string.site_gone, Toast.LENGTH_LONG).show()
                picker.hide()
                links.hide()
            }
            SharedOpen.ACTION -> {
                // MainActivity is exported for launcher shortcuts: an extra containing a URL,
                // even one on a known origin, is not proof that the user approved it.
                val token = try { intent.getStringExtra(SharedOpen.EXTRA_TOKEN) } catch (_: RuntimeException) { null }
                approvedShare = SharedOpen.approvals.take(token, prefs.sites)
                if (approvedShare != null) {
                    wanted = null
                    picker.hide()
                    links.hide()
                }
            }
            else -> updates?.takeIntent(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        onScreen = true
        registerPlatformBack()
        // Settings may have moved the button while this activity was paused.
        buttonAt = null
        if (stage.width > 0 && stage.height > 0) placeButton()
        Background.allowAgain()
        reviveBackground()
        catchUp()
        trimForMemory()
        tapped?.let { (site, key) -> tabs[site]?.noteTapped(key) }
        tapped = null
        updates?.onResume()
        tellAboutSharedStorage()
        tellAboutPrinterLogin()
        tellAboutFeed()
    }

    override fun onPause() {
        onScreen = false
        panePointer = false
        if (wide) picker.hide()
        unregisterPlatformBack()
        links.hide()
        completedDialogs.dismiss()
        fullscreen.hide()
        browserDialog?.dismiss()
        browserDialog = null
        pageTools.dismissMenu()
        settle()
        tabs.values.forEach { it.flush() }
        trimForMemory()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(FILES_PENDING, fileChooser.awaitingResult)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Plain Activity has no newer way to hand things to its rebuilt self")
    override fun onRetainNonConfigurationInstance(): Any {
        tabs.values.forEach { tab -> tab.save()?.let { dropped.put(tab.site, it) } }
        return Rebuilt(dropped, tabs.values.filter { it.site.background }.map { it.site.id })
    }

    private class Rebuilt(val pages: SavedPages<Bundle>, val background: List<String>)

    override fun onDestroy() {
        unregisterPlatformBack()
        completedDialogs.dismiss()
        fullscreen.hide()
        updates?.onDestroy()
        if (Downloads.listener === this) Downloads.listener = null
        if (SiteDataReset.closeTabs === resetTabs) SiteDataReset.closeTabs = null
        if (SiteChanges.closeBrowserTabs === closeBrowserTabs) SiteChanges.closeBrowserTabs = null
        if (Background.listener === settler) {
            Background.listener = null
            WebNotes.onSwiped = null
            Background.keep(this, emptyList(), onScreen = false)
        }
        downloadBar.cancelTimer()
        picker.hide()
        picker.setPane(null)
        links.hide()
        prompter.hide()
        pageTools.dismiss()
        appNotice?.dismiss()
        browserDialog?.dismiss()
        browserDialog = null
        positionDialog?.dismiss()
        fileChooser.cancelAll()
        shown = null
        tabs.values.forEach { it.close() }
        tabs.clear()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimForMemory(level)
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        trimForMemory(forcePressure = true)
    }

    private fun keepLoaded(id: String): Boolean {
        val tab = tabs[id] ?: return true
        return MemoryRule.keepTab(
            current = shown === tab,
            background = tab.site.background,
            foregroundNotes = onScreen && tab.site.notes == NotePermission.ALLOWED,
            pendingInteraction = tab.hasPendingInteraction(),
            chooser = fileChooser.owns(tab),
            printing = ::pageTools.isInitialized && pageTools.ownsPrint(tab),
            // A native transfer can retain a profile or exact picture callback.
            // Until downloads have owner tracking, defer idle eviction for all tabs.
            downloadsActive = Downloads.hasActive,
            pendingSelection = askingAndroid === tab || wanted?.first == id ||
                tapped?.first == id || approvedShare?.site?.id == id || id in revive,
        )
    }

    /**
     * Sample only lifecycle/site-switch events and actual trim callbacks.
     * Newer Android does not send the old running-low trim levels, so an
     * inexpensive system pressure sample is useful even without a callback.
     * No timer, job or foreground service is added for memory monitoring.
     */
    private fun trimForMemory(level: Int? = null, forcePressure: Boolean = false) {
        if (!::prefs.isInitialized || !::pages.isInitialized || isFinishing || isDestroyed) return
        val info = ActivityManager.MemoryInfo()
        val phoneIsShort = try {
            getSystemService(ActivityManager::class.java)?.let {
                it.getMemoryInfo(info)
                info.lowMemory
            } == true
        } catch (_: RuntimeException) { false }
        val pressure = forcePressure || phoneIsShort || level?.let { MemoryRule.shouldDrop(it, phoneIsShort) } == true
        if (pressure) dropped.clear()
        // Do not serialize large WebView history bundles while under pressure.
        // The site's last validated address and dedicated profile remain.
        val count = if (pressure) 0 else MAX_LOADED - 1
        for (id in recent.candidates(count)) {
            if (!keepLoaded(id)) drop(id, retainHistory = !pressure)
        }
    }

    /** API 33+ commits Back through the platform dispatcher, with the same
     * explicit root-background behavior as the legacy Activity callback. */
    private fun registerPlatformBack() {
        if (Build.VERSION.SDK_INT < 33 || removePlatformBack != null) return
        val dispatcher = onBackInvokedDispatcher
        val callback = OnBackInvokedCallback { handleBack() }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        removePlatformBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
    }

    private fun unregisterPlatformBack() {
        removePlatformBack?.invoke()
        removePlatformBack = null
    }

    @Deprecated("Legacy Activity Back on API 29–32")
    override fun onBackPressed() = handleBack()

    /** Native modal ownership is shared by Back and new page consent. */
    private fun competingModal() = picker.isUp || links.isUp || prompter.isUp || pageTools.isMenuUp ||
        positionDialog?.isShowing == true || appNotice?.isShowing == true ||
        browserDialog?.isShowing == true || completedDialogs.isShowing

    /** Only this resumed Activity's unobscured window can navigate its shown page. */
    private fun handleBack() {
        // External Android pickers/permission windows remove our focus or
        // pause us. A retained result tombstone alone is not a visible modal.
        val owned = BackOrder.owns(onScreen && !isFinishing && !isDestroyed,
            hasWindowFocus(), rebuildingChrome, competingModal())
        val imeVisible = Build.VERSION.SDK_INT >= 30 &&
            window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        fun liveTab(): SiteTab? = shown?.takeIf { it.isCurrent() && it.problem == null &&
            it.web.visibility == View.VISIBLE && notice.visibility != View.VISIBLE }
        BackOrder.invoke(
            owned = owned,
            imeVisible = imeVisible,
            hideIme = {
                // IME normally consumes its own Back first. Defensive fallback
                // if a commit arrives while its inset is still visible.
                if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.ime())
            },
            fullscreen = { fullscreen.hide().also { if (it) fullscreenEnded() } },
            healthyPage = { liveTab() != null },
            find = { liveTab() != null && pageTools.closeFind() },
            history = { liveTab()?.goBack() == true },
            // A native notice never invokes hidden page history. Preserve
            // explicit background behavior for launcher/shortcut/share roots.
            background = { moveTaskToBack(true) },
            pane = ::endPaneBack,
        )
    }

    private fun endPaneBack(): Boolean {
        if (!wide || (!panePointer && !picker.ownsPaneInteraction)) return false
        if (panePointer) {
            // An outstanding local gesture must not click a row after Back.
            panePointer = false
            val now = android.os.SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
        }
        picker.endPaneInteraction()
        focusDetail()
        pickerClosed()
        return true
    }

    private fun focusDetail() {
        if (!wide) return
        if (notice.visibility == View.VISIBLE) {
            val button = notice.findViewById<Button>(R.id.notice_1)
            if (button.visibility == View.VISIBLE && button.requestFocus()) return
        } else {
            val web = shown?.takeIf { it.isCurrent() && it.problem == null }?.web
            if (web?.visibility == View.VISIBLE && web.requestFocus()) return
        }
        // Non-touch keyboard navigation may be impossible on an empty notice;
        // focus the existing native detail container, never the covered page.
        findViewById<View>(R.id.detail_content).apply {
            isFocusableInTouchMode = true
            requestFocus()
        }
    }

    // ── showing sites ────────────────────────────────────────────────

    /** Brings the loaded sites in line with the list, then shows the one that should be on screen. */
    private fun catchUp() {
        picker.refreshPane()
        val sites = prefs.sites
        var gone = false
        for ((id, tab) in tabs.toMap()) {
            val site = sites.firstOrNull { it.id == id }
            if (site == null || site.addressInactive || site.externalBrowser || site.url != tab.site.url || site.storage != tab.site.storage) {
                forgetTab(id)
                gone = true
                continue
            }
            val loginChanged = site.loginUrl != tab.site.loginUrl
            tab.site = site
            if (loginChanged && (tab.problem is Problem.NeedsLoginPage || tab.problem is Problem.StillLoggedOut)) tab.reload()
        }
        // Once more now its page is closed: it may have stored something since the site was removed.
        if (gone) Profiles.removeUnused(prefs)
        dropped.keepOnly(sites)
        val approved = approvedShare
        approvedShare = null
        if (approved != null) {
            val site = approved.site
            if (site != null && approved.stillMatches(sites)) {
                // A share is an explicit new navigation, not a request to refresh an
                // existing page. Do not queue JavaScript that could load it after a later action.
                wanted = null
                open(site, approved.url)
                settle()
                return
            } else Toast.makeText(this, R.string.share_list_changed, Toast.LENGTH_LONG).show()
        }
        val target = sites.firstOrNull { it.id == prefs.currentId } ?: sites.firstOrNull()
        val page = wanted?.takeIf { it.first == target?.id }?.second
        wanted = null
        if (target == null) render() else if (page != null) open(target, page, fresh = true) else if (shown?.site?.id != target.id) open(target) else render()
        settle()
    }

    /** After anything that changes which sites are loaded, shown or allowed to go on: lets each run or not. */
    private fun settle() {
        for (tab in tabs.values) {
            val isShown = tab === shown
            val allowed = tab.site.notes == NotePermission.ALLOWED
            tab.run(onScreen && isShown, RunRule.runs(onScreen, isShown, allowed, tab.site.background, Background.isOn))
        }
        Background.keep(this, tabs.values.filter { it.site.background }.map { it.site.name }, onScreen)
    }

    private fun reviveBackground() {
        for (site in prefs.sites.filter { !it.externalBrowser && !it.addressInactive && it.id in revive && it.background && it.id !in tabs }) {
            val tab = tabFor(site)
            recent.mark(site.id)
            start(tab)
        }
        revive = emptyList()
    }

    /** The site's tab, made if need be; out of sight and with nothing in it yet. */
    private fun tabFor(site: Site): SiteTab = tabs.getOrPut(site.id) {
        check(!site.externalBrowser && !site.addressInactive) { "inactive site" }
        SiteTab(this, site, prefs, this).also {
            it.web.visibility = View.GONE
            pages.addView(it.web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    /** Loads a new tab where its site was left. */
    private fun start(tab: SiteTab) {
        val state = dropped.take(tab.site)
        if (state == null || !tab.restore(state)) {
            val saved = PageAddress.from(prefs.lastPage(tab.site), tab.site.url)
            tab.load(saved?.takeIf { !it.otherOrigin }?.url ?: tab.site.url)
        }
    }

    /** Puts [site] on screen where it was left, or at [url], loaded anew if [fresh]; [empty] loads nothing yet. */
    private fun open(site: Site, url: String? = null, fresh: Boolean = false, empty: Boolean = false,
                     preservePaneFocus: Boolean = false) {
        // Renderer recovery is not an explicit site selection; do not steal a
        // native pane interaction from the user just to re-create a dead page.
        val keepPane = preservePaneFocus && wide && (panePointer || picker.ownsPaneInteraction)
        val current = prefs.site(site.id) ?: return
        if (!SiteStorage.sameRevision(current, site)) return
        if (tabs[current.id]?.let { !SiteStorage.sameRevision(current, it.site) } == true) forgetTab(current.id)
        if (current.externalBrowser || current.addressInactive) {
            // All callers, including shares, shortcuts, alerts and website links,
            // can only show the browser-mode choice. An outside launch always
            // requires a separate explicit action, never the supplied URL.
            browserDialog?.dismiss()
            browserDialog = null
            shown?.revokeFullscreenAuthorization()
            fullscreen.hide()
            pageTools.dismiss()
            prompter.hide()
            links.hide()
            shown?.web?.visibility = View.GONE
            shown = null
            prefs.currentId = current.id
            picker.refreshPane()
            forgetTab(current.id)
            dropped.remove(current.id)
            settle()
            trimForMemory()
            render()
            if (!keepPane) focusDetail()
            return
        }
        val isNew = current.id !in tabs
        val tab = tabFor(current)
        val before = shown
        if (before !== tab || url != null || fresh || empty) {
            fullscreen.hide()
            pageTools.dismiss()
            // The visible login belongs to the page being left. On same-tab navigation
            // load() clears that page's queued requests, so dismiss its dialog first.
            prompter.hide()
        }
        shown = tab
        prefs.currentId = site.id
        picker.refreshPane()
        if (before !== tab) {
            links.hide()
            before?.web?.visibility = View.GONE
            tab.web.visibility = View.VISIBLE
            settle()
            if (!keepPane) tab.web.requestFocus()
            swipe.isRefreshing = false
        }
        recent.mark(site.id)
        trimForMemory()
        if (empty || url != null) dropped.remove(site.id)
        when {
            empty -> Unit
            url != null -> if (fresh) tab.loadFresh(url) else tab.load(url)
            isNew -> start(tab)
            // It couldn't be reached last time; it may be back.
            tab.problem is Problem.Unreachable -> tab.reload()
        }
        render()
        if (!keepPane) focusDetail()
        askLogin(tab)
    }

    /** Unloads a site but remembers where it was. */
    private fun drop(id: String, retainHistory: Boolean) {
        val tab = tabs[id] ?: return
        if (keepLoaded(id) || !tab.isCurrent()) return
        val address = PageAddress.from(tab.web.url, tab.site.url)?.takeIf { !it.otherOrigin }
        if (tab.pageToolsReady && address != null && !LoginRule.isLoginPage(address.url, tab.site.loginUrl)) {
            prefs.setLastPage(tab.site, address.url)
        }
        val state = if (retainHistory && tab.pageToolsReady && address != null) runCatching { tab.save() }.getOrNull() else null
        // Recheck after saveState before changing any live owner.
        if (keepLoaded(id) || !tab.isCurrent()) return
        forgetTab(id)
        if (state != null) dropped.put(tab.site, state)
    }

    private fun forgetTab(id: String) {
        dropped.remove(id)
        recent.remove(id)
        val tab = tabs.remove(id) ?: return
        fullscreen.hide(tab)
        fileChooser.cancel(tab)
        if (shown === tab) {
            pageTools.dismiss()
            shown = null
            prompter.hide()
            links.hide()
        }
        pages.removeView(tab.web)
        tab.close()
        settle()
    }

    private fun render() {
        val tab = shown
        val problem = tab?.problem
        if (tab != null && fullscreen.documentChanged(tab)) fullscreen.hide(tab)
        pageTools.update()
        progress.visibility = if (tab != null && tab.loading >= 0 && problem == null) View.VISIBLE else View.GONE
        progress.progress = tab?.loading ?: 0
        if (tab == null || tab.loading < 0) swipe.isRefreshing = false
        swipe.isEnabled = tab != null && problem == null && tab.site.pullToRefresh
        val inactive = if (tab == null) prefs.site(prefs.currentId) else null
        when {
            tab == null && inactive != null && AddressReviews.blocks(inactive.id) -> showNotice(
                getString(R.string.address_review_title, displayLabel(inactive.name)), getString(R.string.address_review_restart),
                R.string.open_list to { picker.show() },
            )
            tab == null && inactive?.requiresAddressReview == true -> showNotice(
                getString(R.string.address_review_title, displayLabel(inactive.name)), getString(R.string.address_review_text),
                R.string.edit_site to { edit(inactive) }, R.string.open_list to { picker.show() },
            )
            tab == null && inactive?.externalBrowser == true -> showNotice(
                getString(R.string.external_site_title, displayLabel(inactive.name)), getString(R.string.external_site_text),
                R.string.external_browser_open to { confirmBrowser(inactive) },
                R.string.edit_site to { edit(inactive) }, R.string.open_list to { picker.show() },
            )
            tab == null -> showNotice(
                getString(R.string.no_sites_title), getString(R.string.no_sites_text),
                R.string.add_site to { edit(null) }, R.string.settings_title to { settings() },
            )
            problem == null -> hideNotice()
            else -> showProblem(tab, problem)
        }
    }

    private fun showProblem(tab: SiteTab, problem: Problem) {
        val site = tab.site
        val retry = R.string.retry to { tab.reload() }
        val edit = R.string.edit_site to { edit(site) }
        val list = R.string.open_list to { picker.show() }
        val anyway = R.string.show_anyway to { tab.showPageAnyway() }
        val address = displayAddress(Address.display(problem.url))
        when (problem) {
            is Problem.Unreachable ->
                showNotice(getString(R.string.unreachable_title, displayLabel(site.name)), address + "\n\n" + reason(problem), retry, edit, list)
            is Problem.Certificate ->
                showNotice(getString(R.string.certificate_title), getString(certificateText(problem.error), displayLabel(site.name), address), retry, edit, list)
            is Problem.NeedsLoginPage ->
                showNotice(getString(R.string.needs_login_title), getString(R.string.needs_login_text, displayLabel(site.name)), edit, retry, anyway, list)
            is Problem.StillLoggedOut ->
                showNotice(
                    getString(R.string.logged_out_title, displayLabel(site.name)), getString(R.string.logged_out_text),
                    R.string.open_login_page to { tab.openLoginPage() }, edit, anyway, list,
                )
            is Problem.LoginCancelled ->
                showNotice(getString(R.string.login_cancelled_title, displayLabel(site.name)), getString(R.string.login_cancelled_text), R.string.log_in to { tab.reload() }, anyway, edit, list)
            is Problem.Moved ->
                showNotice(
                    getString(R.string.moved_title), getString(R.string.moved_text, displayLabel(site.name), displayAddress(problem.newAddress)),
                    R.string.moved_use to { useNewAddress(site, problem.newAddress) }, edit, list,
                )
            is Problem.NotSecure ->
                showNotice(
                    getString(R.string.http_title, displayLabel(site.name)), getString(R.string.http_text, displayLabel(site.name), address),
                    R.string.http_use_https to { Route.secureAddress(site)?.let { useNewAddress(site, it) } },
                    R.string.http_accept to { acceptHttp(tab, problem.url) }, edit, list,
                )
            is Problem.BrowserSignIn -> {
                prompter.hide()
                links.hide()
                showNotice(
                    getString(R.string.google_signin_title), getString(R.string.google_signin_text, displayLabel(site.name)),
                    R.string.external_browser_open to { confirmBrowser(site) }, edit, retry, list,
                )
            }
            is Problem.Crashed ->
                showNotice(getString(R.string.crashed_title), getString(R.string.crashed_text, displayLabel(site.name)), retry, edit, list)
        }
    }

    private fun confirmBrowser(site: Site) {
        fun current() = onScreen && prefs.currentId == site.id && BrowserOpening.sameSelection(prefs.site(site.id), site) &&
            (site.externalBrowser || shown?.site == site)
        if (!current() || browserDialog?.isShowing == true) return
        val offer = BrowserOpening.offer(site)
        if (offer == null) {
            Toast.makeText(this, R.string.external_browser_invalid, Toast.LENGTH_LONG).show()
            return
        }
        fun send(url: String) {
            if (!current()) return
            if (!ExternalBrowser.launch(this, url)) Toast.makeText(this, R.string.external_browser_missing, Toast.LENGTH_LONG).show()
        }
        fun text(url: String, exact: Boolean) = buildString {
            append(getString(R.string.external_browser_address, displayAddress(url)))
            append("\n\n").append(getString(R.string.external_browser_privacy))
            if (exact) append("\n\n").append(getString(R.string.external_browser_address_warning))
            if (!Address.isHttps(url)) append("\n\n").append(getString(R.string.external_browser_http_warning))
        }
        // Keep the origin root as the default. The full saved URL requires a
        // second confirmation because even a path can carry a private token.
        fun exact(url: String) {
            if (!current()) return
            browserDialog = AlertDialog.Builder(this)
                .setTitle(R.string.external_browser_exact_title)
                .setMessage(text(url, true))
                .setPositiveButton(R.string.external_browser_open) { _, _ -> send(url) }
                .setNegativeButton(R.string.cancel, null)
                .show().also {
                    it.holdYes()
                    it.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
                }
        }
        val box = AlertDialog.Builder(this)
            .setTitle(R.string.external_browser_title)
            .setMessage(text(offer.root, false))
            .setPositiveButton(R.string.external_browser_open) { _, _ -> send(offer.root) }
            .setNegativeButton(R.string.cancel, null)
        offer.saved?.let { url ->
            box.setNeutralButton(R.string.external_browser_exact) { _, _ -> exact(url) }
        }
        browserDialog = box.show().also {
            it.holdYes()
            it.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
            it.getButton(AlertDialog.BUTTON_NEUTRAL)?.filterTouchesWhenObscured = true
        }
    }

    /** A full-screen message with up to four buttons, the first one being the likely choice. */
    private fun showNotice(title: String, text: String, vararg choices: Pair<Int, () -> Any?>) {
        val changed = noticeKey != (title to text)
        if (changed) {
            noticeKey = title to text
            notice.findViewById<TextView>(R.id.notice_title).text = title
            notice.findViewById<TextView>(R.id.notice_text).text = text
            notice.accessibilityPaneTitle = title
        }
        val buttons = listOf(R.id.notice_1, R.id.notice_2, R.id.notice_3, R.id.notice_4).map { notice.findViewById<Button>(it) }
        buttons.forEachIndexed { i, button ->
            val choice = choices.getOrNull(i)
            button.visibility = if (choice == null) View.GONE else View.VISIBLE
            if (choice != null) {
                button.setText(choice.first)
                button.setOnClickListener { choice.second() }
            }
        }
        // A message replaces the WebView visually. Also remove its entire subtree from
        // TalkBack and keyboard traversal without unloading it or disturbing page history.
        val pageHadFocus = swipe.hasFocus()
        if (notice.visibility != View.VISIBLE) {
            pageFocusMode = swipe.descendantFocusability
            pageAccessibilityMode = swipe.importantForAccessibility
        }
        swipe.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        swipe.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        notice.visibility = View.VISIBLE
        if (changed && !panePointer && !picker.ownsPaneInteraction && (pageHadFocus || !notice.hasFocus())) {
            buttons.firstOrNull { it.visibility == View.VISIBLE }?.requestFocus()
        }
    }

    private fun hideNotice() {
        if (notice.visibility != View.VISIBLE) return
        val messageHadFocus = notice.hasFocus()
        notice.visibility = View.GONE
        notice.accessibilityPaneTitle = null
        noticeKey = null
        swipe.importantForAccessibility = pageAccessibilityMode
        swipe.descendantFocusability = pageFocusMode
        if (messageHadFocus) shown?.web?.requestFocus()
    }

    private fun reason(problem: Problem.Unreachable): String = when (problem.code) {
        WebViewClient.ERROR_HOST_LOOKUP -> getString(R.string.reason_not_found)
        WebViewClient.ERROR_CONNECT -> getString(R.string.reason_no_answer)
        WebViewClient.ERROR_TIMEOUT -> getString(R.string.reason_timeout)
        else -> getString(R.string.reason_other, problem.detail ?: problem.code.toString())
    }

    private fun certificateText(error: Int): Int = when (error) {
        SslError.SSL_EXPIRED, SslError.SSL_NOTYETVALID, SslError.SSL_DATE_INVALID -> R.string.certificate_date
        SslError.SSL_IDMISMATCH -> R.string.certificate_name
        else -> R.string.certificate_unknown
    }

    private fun acceptHttp(tab: SiteTab, url: String) {
        if (AddressReviews.uncertain) return sayBlocked(R.string.address_review_restart)
        val site = prefs.site(tab.site.id)?.takeIf { tab.isCurrent() && SiteStorage.sameRevision(it, tab.site) } ?: return catchUp()
        prefs.sites = SiteList.put(prefs.sites, site.copy(httpAccepted = true))
        tab.site = prefs.site(site.id)!!
        tab.load(url)
    }

    private fun useNewAddress(site: Site, address: String) {
        if (!SiteStorage.sameRevision(prefs.site(site.id), site)) return
        fun moved(page: String?) = (Address.loginPage(Address.parse(page)?.let { it.path + (it.query?.let { q -> "?$q" } ?: "") } ?: "", address)
            as? Address.LoginPage.Ok)?.url
        val new = site.copy(url = address, loginUrl = moved(site.loginUrl), feedUrl = moved(site.feedUrl))
        val sites = prefs.sites
        val proposed = SiteList.put(sites, new)
        SiteFile.changeLimit(sites, proposed)?.let {
            Toast.makeText(this, it.messageRes(), Toast.LENGTH_LONG).show()
            return
        }
        if (!SiteChanges.listChanged(this, prefs, proposed)) return
        catchUp()
    }

    // ── SiteTab.Host ─────────────────────────────────────────────────

    override fun isShown(tab: SiteTab) = shown === tab
    override fun pageExportVisible(tab: SiteTab) = onScreen && shown === tab && !fullscreen.isShowing

    override fun onTabChanged(tab: SiteTab) {
        // Once a notice replaced the chooser's document, its delayed result must
        // not be deliverable even if the page later recovers. Other owners are untouched.
        if (tab.problem != null) fileChooser.cancel(tab)
        if (shown === tab) render()
    }

    override fun onTabGone(tab: SiteTab, crashed: Boolean) {
        val site = tab.site
        val wasShown = shown === tab
        fullscreen.hide(tab, notifyBrowser = false)
        if (wasShown) pageTools.dismissDeadPage()
        forgetTab(site.id)
        if (!wasShown) return
        if (crashed) {
            // Loading it again by itself could go round in circles.
            open(site, empty = true, preservePaneFocus = true)
            shown?.showCrashed()
        } else if (onScreen) {
            open(site, preservePaneFocus = true)
        } // else onResume opens it.
    }

    override fun showFullscreen(tab: SiteTab, view: View, callback: WebChromeClient.CustomViewCallback) {
        // Check again at the actual Activity boundary, not just at the WebView callback.
        // Background sites or requests arriving behind an app dialog never take over the screen.
        if (!canAsk(tab) || !hasWindowFocus() || isFinishing || isDestroyed ||
            tab.problem != null || tab.web.visibility != View.VISIBLE) {
            callback.onCustomViewHidden()
            return
        }
        pageTools.dismiss()
        if (fullscreen.show(tab, view, callback)) {
            Toast.makeText(this, R.string.fullscreen_back_hint, Toast.LENGTH_SHORT).show()
        } else callback.onCustomViewHidden()
    }

    override fun hideFullscreen(tab: SiteTab) {
        if (fullscreen.hide(tab, notifyBrowser = false)) fullscreenEnded()
    }

    private fun fullscreenEnded() {
        // Return focus before resuming waiting prompts. A posted action re-checks the actual
        // foreground site so a tab switch or app pause cannot revive an old prompt.
        shown?.takeIf { it.problem == null }?.web?.requestFocus()
        window.decorView.post {
            if (onScreen && hasWindowFocus() && !fullscreen.isShowing) {
                updateWidePane()
                shown?.let { tab -> askLogin(tab); askDownload(tab) }
            }
        }
    }

    override fun canAsk(tab: SiteTab) = onScreen && !isFinishing && !isDestroyed && hasWindowFocus() &&
        !panePointer && !picker.blocksPagePrompts && !rebuildingChrome && shown === tab && tab.isCurrent() && !fullscreen.isShowing && !competingModal()

    override fun askToOpen(tab: SiteTab, siteId: String?, uri: Uri) {
        val url = uri.toString()
        val target = siteId?.let { prefs.site(it) ?: return }
        links.ask(tab.site.name, target?.name, url) {
            if (shown !== tab || !tab.isCurrent()) return@ask
            if (target != null) {
                val current = prefs.site(target.id)
                if (current != null && SiteStorage.sameRevision(current, target)) open(current, url)
            } else openOutside(uri)
        }
    }

    override fun askNotes(tab: SiteTab) = links.askNotes(tab.site) answer@{ answer ->
        if (shown !== tab || !tab.isCurrent()) return@answer
        val site = prefs.site(tab.site.id)
        if (answer != null && AddressReviews.uncertain) {
            sayBlocked(R.string.address_review_restart)
            tab.notesAnswered()
            return@answer
        }
        if (answer != null && site != null && SiteStorage.sameRevision(site, tab.site)) {
            prefs.sites = SiteList.put(prefs.sites, site.copy(notes = answer))
            tab.site = prefs.site(site.id)!!
        }
        if (answer == NotePermission.ALLOWED && Alerts.askPermission(this, REQUEST_NOTIFICATIONS)) askingAndroid = tab else tab.notesAnswered()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQUEST_NOTIFICATIONS) return
        askingAndroid?.takeIf { it.isCurrent() }?.notesAnswered()
        askingAndroid = null
    }

    override fun sayBlocked(messageRes: Int) = Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()

    /** Once, and always in Settings: this phone can't keep the sites' logins apart. */
    private fun tellAboutSharedStorage() {
        if (Profiles.supported || prefs.sharedStorageNoticeShown || prefs.sites.isEmpty() || links.isUp || prompter.isUp) return
        if (appNotice?.isShowing == true) return
        appNotice = AlertDialog.Builder(this)
            .setTitle(R.string.shared_storage_title)
            .setMessage(R.string.shared_storage_text)
            .setPositiveButton(R.string.ok) { _, _ -> prefs.sharedStorageNoticeShown = true }
            .setCancelable(false)
            .show()
    }

    /** Once: printer alerts can't work without a login. The site's settings keep saying it. */
    private fun tellAboutPrinterLogin() {
        if (links.isUp || prompter.isUp || appNotice?.isShowing == true) return
        val (site, refused) = Alerts.takeLoginProblem(this) ?: return
        appNotice = AlertDialog.Builder(this)
            .setTitle(getString(R.string.printer_login_title, displayLabel(site.name)))
            .setMessage(if (refused) R.string.printer_login_refused else R.string.printer_login_missing)
            .setPositiveButton(R.string.printer_login_open) { _, _ -> prefs.site(site.id)?.let { open(it) } }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Once per change: a site's own alerts can't work like this. Its settings keep saying it. */
    private fun tellAboutFeed() {
        if (links.isUp || prompter.isUp || appNotice?.isShowing == true) return
        val (site, problem) = Alerts.takeFeedProblem(this) ?: return
        appNotice = AlertDialog.Builder(this)
            .setTitle(getString(R.string.feed_problem_title, displayLabel(site.name)))
            .setMessage(
                when (problem) {
                    FeedCheck.Result.KEY_REFUSED -> R.string.feed_key_refused
                    FeedCheck.Result.NOT_SET_UP -> R.string.feed_not_set_up
                    else -> R.string.feed_no_key
                },
            )
            .setPositiveButton(R.string.edit_site) { _, _ -> edit(site) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    override fun openOutside(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if ((scheme == "http" || scheme == "https") &&
            (!Address.safeNetworkUrl(uri.toString()) || AddressReviews.blocksOrigin(Address.origin(uri.toString())))) {
            sayBlocked(R.string.bad_address)
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_app_for, displayAddress(uri.toString())), Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, getString(R.string.no_app_for, displayAddress(uri.toString())), Toast.LENGTH_SHORT).show()
        }
    }

    override fun askLogin(tab: SiteTab) {
        // Site-list filters and nested dialogs must not be displaced by an HTTP login.
        // onWindowFocusChanged and pickerClosed resume queued prompts after dismissal.
        if (canAsk(tab)) prompter.showNext(tab)
    }

    override fun askDownload(tab: SiteTab) {
        if (!canAsk(tab)) return
        val file = tab.nextDownload() ?: return
        // Consent belongs to this exact resumed tab and the native dialog's
        // own focused window, not the obscured Activity window.
        links.askDownload(tab.site, file, active = {
            onScreen && !rebuildingChrome && shown === tab && tab.isCurrent() && !fullscreen.isShowing
        }) { tab.downloadAnswered(file, it) }
    }

    /** The screen is free again, whatever box was in front of it: on to what else waits for an answer. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) panePointer = false
        val tab = shown
        if (!hasFocus || tab == null) return
        askLogin(tab)
        askDownload(tab)
    }

    /** Any kind of file: sites often name types (".abc") the phone's file picker doesn't know, which would hide them. */
    override fun chooseFiles(tab: SiteTab, callback: ValueCallback<Array<Uri>>, multiple: Boolean): Boolean {
        // Launch is a new native modal, not a continuation of a prior approval.
        if (!canAsk(tab) || tab.problem != null || !hasWindowFocus()) return false
        val revision = tab.site
        val document = tab.pageToolsGeneration
        val current = {
            // Results can arrive before onResume or focus restoration. Validate
            // the exact live document, not focus or canAsk at delivery time.
            tabs[revision.id] === tab && tab.isCurrent() && tab.problem == null &&
                SiteStorage.sameRevision(tab.site, revision) && tab.pageToolsGeneration == document
        }
        if (!fileChooser.begin(tab, current, { callback.onReceiveValue(it) })) return false
        val intent = Intent(Intent.ACTION_GET_CONTENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        return try {
            startActivityForResult(intent, REQUEST_FILES)
            true
        } catch (_: ActivityNotFoundException) {
            fileChooser.launchFailed()
            Toast.makeText(this, R.string.no_file_picker, Toast.LENGTH_SHORT).show()
            false
        } catch (_: SecurityException) {
            fileChooser.launchFailed()
            Toast.makeText(this, R.string.no_file_picker, Toast.LENGTH_SHORT).show()
            false
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_FILES) return super.onActivityResult(requestCode, resultCode, data)
        fileChooser.complete {
            val clip = data?.clipData
            val uris = when {
                resultCode != RESULT_OK || data == null -> emptyList()
                clip != null -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                else -> listOfNotNull(data.data)
            }
            // Another app could answer with this app's own private files; only real picks go to the site.
            val safe = uris.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
            safe.toTypedArray().takeIf { it.isNotEmpty() }
        }
    }

    override fun contextMenu(tab: SiteTab, target: ContextTarget): Boolean =
        canAsk(tab) && hasWindowFocus() && tab.problem == null && pageTools.showContext(tab, target)

    override fun downloadPicture(tab: SiteTab, picture: ContextTarget.Picture, stamp: ContextStamp, share: Boolean) {
        if (!onScreen || shown !== tab || tab.contextStamp() != stamp) return
        Downloads.startPicture(this, tab.site, picture, tab.web.settings.userAgentString) { file ->
            if (!share) return@startPicture
            // The user chose Save and share for this exact picture before the
            // download. Keep the original document and foreground-visit guard,
            // then use the same verified-row grant path as ordinary files.
            if (isFinishing || isDestroyed || !hasWindowFocus() || !canAsk(tab) || tab.contextStamp() != stamp ||
                !file.mime.equals(picture.kind.mime, ignoreCase = true)) {
                Toast.makeText(applicationContext, R.string.picture_saved_not_shared, Toast.LENGTH_LONG).show()
                return@startPicture
            }
            CompletedDownloads.launch(this, file, share = true)
        }
    }

    override fun download(tab: SiteTab, proof: ObservedHttpGet, name: String, userAgent: String?, mimeType: String?) {
        if (tab.takeDownloadGet(proof)) Downloads.start(this, tab.site, proof.url, name, userAgent, mimeType)
        else pageExportFailed(tab, R.string.download_method_unknown)
    }

    override fun saveDataUrl(dataUrl: String, name: String) = Downloads.saveDataUrl(this, dataUrl, name)

    override fun downloadFailed(messageRes: Int) = onDownloadResult(getString(messageRes), ok = false, file = null)

    override fun pageExportFailed(tab: SiteTab, messageRes: Int) {
        if (!tab.isCurrent()) return
        if (shown !== tab) return downloadFailed(messageRes)
        val site = tab.site
        lastDownloadNotice = DownloadNotice(getString(messageRes), R.string.external_browser_open, {
            if (shown === tab && tab.isCurrent()) confirmBrowser(site)
        })
        renderDownloadBar()
    }

    override fun pageExportProgress(tab: SiteTab, active: Boolean) {
        if (active) collectingExport = tab
        else if (collectingExport === tab) collectingExport = null
        renderDownloadBar()
    }

    private fun cancelDownloads() {
        // The bounded page-generated collector may not have entered the native
        // download queue yet. Stop its exact pending owner as well.
        tabs.values.toList().forEach { it.cancelGeneratedExport() }
        Downloads.cancelAll()
    }

    private fun renderDownloadBar() {
        if (isFinishing || isDestroyed || !::downloadBar.isInitialized) return
        val progress = downloadProgressText ?: collectingExport?.let { getString(R.string.download_collecting) }
        if (progress != null) {
            // Concurrent completion/failure cannot hide the active cancellation affordance.
            downloadBar.show(progress, R.string.cancel, ::cancelDownloads)
            return
        }
        val notice = lastDownloadNotice
        if (notice == null) downloadBar.hide() else {
            downloadBar.show(notice.text, notice.actionRes, notice.action, onClose = {
                if (lastDownloadNotice === notice) lastDownloadNotice = null
                renderDownloadBar()
            })
            if (notice.autoDismiss) downloadBar.afterAWhile {
                if (lastDownloadNotice === notice) lastDownloadNotice = null
                renderDownloadBar()
            }
        }
    }

    override fun onDownloadProgress(text: String?) {
        downloadProgressText = text
        renderDownloadBar()
    }

    override fun onDownloadResult(text: String, ok: Boolean, file: CompletedFile?) {
        // Keep the latest completed file available; earlier completed rows remain in Settings.
        lastDownloadNotice = if (file != null) DownloadNotice(text, R.string.download_file_options, {
            if (onScreen && !isFinishing && !isDestroyed && hasWindowFocus() &&
                !rebuildingChrome && !fullscreen.isShowing && !competingModal()) {
                completedDialogs.showFile(file)
            }
        }) else DownloadNotice(text, autoDismiss = ok)
        renderDownloadBar()
    }

    // ── SitePicker.Actions ───────────────────────────────────────────

    override fun pickerClosed() {
        // Dismissal can precede window-focus restoration; the focus callback retries if so.
        window.decorView.post {
            if (onScreen && hasWindowFocus()) shown?.let { tab -> askLogin(tab); askDownload(tab) }
        }
    }

    override fun pick(site: Site) = open(site)

    override fun startPage(site: Site) = open(site, site.url)

    override fun reloadPage() { fullscreen.hide(); pageTools.dismiss(); focusDetail(); shown?.reload() }

    override fun edit(site: Site?) =
        startActivity(Intent(this, EditSiteActivity::class.java).putExtra(HomeScreen.EXTRA_SITE_ID, site?.id))

    override fun delete(site: Site) = SiteChanges.remove(this, prefs, site) { catchUp() }

    override fun settings() = startActivity(Intent(this, SettingsActivity::class.java))

    // ── pull down to refresh ─────────────────────────────────────────

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touchIsStarting = event.actionMasked == MotionEvent.ACTION_DOWN
        if (touchIsStarting) panePointer = false
        if (touchIsStarting && wide && sitesPane.isShown) {
            val location = IntArray(2)
            sitesPane.getLocationOnScreen(location)
            val bounds = android.graphics.Rect(location[0], location[1],
                location[0] + sitesPane.width, location[1] + sitesPane.height)
            if (bounds.contains(event.rawX.toInt(), event.rawY.toInt())) {
                panePointer = true
                shown?.revokeFullscreenAuthorization()
            }
        }
        return super.dispatchTouchEvent(event).also {
            touchIsStarting = false
            if (panePointer && (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL)) {
                panePointer = false
                pickerClosed()
            }
        }
    }

    private fun setUpSwipe() {
        swipe.setColorSchemeResources(R.color.accent)
        swipe.setProgressBackgroundColorSchemeResource(R.color.surface)
        // Only at the very top. The page is asked about its own scrolling parts as the finger
        // goes down (see SiteTab); until it answers, a pull counts as scrolling. The first touch
        // itself must pass, or SwipeRefreshLayout ignores the rest of the gesture.
        swipe.setOnChildScrollUpCallback { _, _ ->
            val tab = shown
            tab == null || tab.web.scrollY > 0 || (!touchIsStarting && tab.pageScrolled)
        }
        swipe.setOnRefreshListener { shown?.reload() }
    }

    // ── the round button ─────────────────────────────────────────────

    @SuppressLint("ClickableViewAccessibility") // A tap ends in performClick, which TalkBack uses too.
    private fun setUpSwitchButton() {
        switchButton.setOnClickListener { pageTools.dismiss(); picker.show() }
        // TalkBack exposes a separate named action while the ordinary click still opens Sites.
        switchButton.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                    R.id.action_move_switch_button, getString(R.string.move_switch_button),
                ))
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action != R.id.action_move_switch_button) return super.performAccessibilityAction(host, action, args)
                return showButtonPosition()
            }
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var fromX = 0f
        var fromY = 0f
        var dragging = false
        switchButton.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX; startY = event.rawY
                    fromX = view.x; fromY = view.y
                    dragging = false
                    view.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (!dragging && hypot(dx, dy) > slop) { dragging = true; view.isPressed = false }
                    if (dragging) {
                        buttonAt = Pair(
                            horizontalTrack(view.width).share(fromX + dx),
                            verticalTrack(view.height).share(fromY + dy),
                        )
                        placeButton()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    if (dragging) savePlace() else view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    if (dragging) savePlace()
                }
            }
            true
        }
    }

    private fun showButtonPosition(): Boolean {
        if (wide || isFinishing || isDestroyed || positionDialog?.isShowing == true || picker.isUp ||
            links.isUp || prompter.isUp || appNotice?.isShowing == true) return false
        pageTools.dismiss()
        positionDialog = ButtonPositionDialog.show(this, prefs) {
            buttonAt = null
            placeButton()
        }
        positionDialog?.setOnDismissListener { positionDialog = null }
        return true
    }

    /** Where the button is, as shares of the screen; refreshed after Settings. */
    private var buttonAt: Pair<Float, Float>? = null

    private fun savePlace() {
        val (x, y) = buttonAt ?: return
        prefs.buttonX = x
        prefs.buttonY = y
    }

    private fun placeButton() {
        val (x, y) = buttonAt ?: Pair(prefs.buttonX, prefs.buttonY).also { buttonAt = it }
        val size = resources.getDimensionPixelSize(R.dimen.switch_button)
        switchButton.x = horizontalTrack(size).pixels(x)
        switchButton.y = verticalTrack(size).pixels(y)
    }

    private fun horizontalTrack(size: Int) = EdgeGeometry.track(
        stage.width - size, buttonMargin(), gestureMargins.left, gestureMargins.right)

    private fun verticalTrack(size: Int) = EdgeGeometry.track(
        stage.height - size, buttonMargin(), gestureMargins.top, gestureMargins.bottom)

    private fun buttonMargin() = resources.getDimensionPixelSize(R.dimen.switch_button_margin)
}
