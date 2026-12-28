package com.tickip.switchyard

import android.app.UiModeManager
import android.content.ContentUris
import android.content.res.Configuration
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.WindowInsets
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.regex.Pattern
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * A clean-emulator smoke test of the real Activity, WebView, pop-up login and download.
 * Two HTTP servers on the same loopback host but different ports model two home sites.
 * No public web service, real account, external download, or signing material is used.
 */
@RunWith(AndroidJUnit4::class)
class SiteFlowsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val pkg = context.packageName
    private val timeout = 30_000L

    private fun find(selector: BySelector): UiObject2 =
        device.wait(Until.findObject(selector), timeout) ?: error("Timed out waiting for $selector")

    private fun text(value: String) = find(By.text(value))
    private fun res(id: String) = find(By.res(pkg, id))
    private fun label(id: Int) = context.getString(id)
    private fun row(site: Site, current: Boolean) = By.res(pkg, "site_details").desc(
        context.getString(if (current) R.string.site_row_current_label else R.string.site_row_label,
            site.name, Address.display(site.url)),
    )

    private fun pick(site: Site) {
        res("switch_button").click()
        find(row(site, Prefs(context).currentId == site.id)).click()
    }

    private fun confirmShare(url: String, beforeConfirm: () -> Unit = {}) {
        context.startActivity(Intent(context, ShareLinkActivity::class.java)
            .setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        text(label(R.string.share_open_title))
        beforeConfirm()
        eventually("Share approval button did not become enabled") {
            device.findObject(By.res("android", "button1"))?.isEnabled == true
        }
        find(By.res("android", "button1")).click()
    }

    private fun eventually(message: String, check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < deadline) {
            if (check()) return
            SystemClock.sleep(100)
        }
        assertTrue(message, check())
    }

    /**
     * The accessibility tree may briefly describe the old document during a
     * reload or approved share. Require the exact visible fixture WebView, a
     * completed DOM and the real native link node before performing the tap.
     * JavaScript only observes our local fixture; it never clicks or navigates.
     */
    private fun clickLoginFixture(phase: String, expectedHome: String) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        var homeWebView = false
        var domReady = false
        var textNode = false
        var descriptionNode = false
        var loginDialog = false
        var notice = false
        while (SystemClock.elapsedRealtime() < deadline) {
            val completed = CountDownLatch(1)
            val ready = AtomicBoolean(false)
            homeWebView = false
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().singleOrNull()
                val pages = activity?.findViewById<FrameLayout>(R.id.pages)
                val web = pages?.let { frame ->
                    (0 until frame.childCount).mapNotNull { frame.getChildAt(it) as? WebView }
                        .singleOrNull { it.visibility == View.VISIBLE }
                }
                homeWebView = web?.url == expectedHome
                if (!homeWebView || web == null) {
                    completed.countDown()
                } else {
                    web.evaluateJavascript("""
                        (function () {
                          const link = document.querySelector('a[href="/auth"]');
                          if (document.readyState !== 'complete' || location.pathname !== '/' || !link ||
                              link.textContent.trim() !== 'Open login fixture') return false;
                          const rect = link.getBoundingClientRect();
                          return rect.width > 0 && rect.height > 0;
                        })()
                    """.trimIndent()) {
                        ready.set(it == "true")
                        completed.countDown()
                    }
                }
            }
            val remaining = deadline - SystemClock.elapsedRealtime()
            domReady = remaining > 0 && completed.await(minOf(remaining, 1_000), TimeUnit.MILLISECONDS) && ready.get()
            val byText = device.findObject(By.text("Open login fixture"))
            textNode = byText != null
            val byDescription = if (byText == null) device.findObject(By.desc("Open login fixture")) else null
            descriptionNode = byDescription != null
            loginDialog = device.hasObject(By.res(pkg, "user"))
            notice = device.hasObject(By.res(pkg, "notice"))
            val link = byText ?: byDescription
            if (homeWebView && domReady && !loginDialog && !notice && link != null) {
                try {
                    if (link.isEnabled) {
                        link.click()
                        return
                    }
                } catch (_: StaleObjectException) {
                    // The accessibility node was replaced between observation
                    // and action. Reobserve within the same original deadline.
                }
            }
            SystemClock.sleep(100)
        }
        // Fixed fixture-only labels and booleans: never dump a page, URL,
        // cookie, auth header, DOM text or password into hosted build logs.
        error("Login link not ready at $phase: homeWebView=$homeWebView domReady=$domReady " +
            "nativeText=$textNode nativeDescription=$descriptionNode loginDialog=$loginDialog notice=$notice")
    }

    private data class ThemeSnapshot(
        val activity: MainActivity,
        val web: WebView,
        val toolbar: View,
        val mode: Int,
        val siteText: Int,
        val expectedText: Int,
    )

    private fun themeSnapshot(): ThemeSnapshot? {
        var result: ThemeSnapshot? = null
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull() ?: return@runOnMainSync
            val pages = activity.findViewById<FrameLayout>(R.id.pages)
            val web = (0 until pages.childCount).mapNotNull { pages.getChildAt(it) as? WebView }
                .singleOrNull { it.visibility == View.VISIBLE } ?: return@runOnMainSync
            result = ThemeSnapshot(activity, web, activity.findViewById(R.id.page_toolbar),
                activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK,
                activity.findViewById<TextView>(R.id.page_site_name).currentTextColor, activity.getColor(R.color.text))
        }
        return result
    }

    /** Check actual platform-dispatched insets without introducing another real service or test Activity. */
    private fun checkEdgeInsets() {
        if (Build.VERSION.SDK_INT < 30) return
        eventually("Main content or movable switch control is outside the dispatched safe area") {
            var correct = false
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().singleOrNull() ?: return@runOnMainSync
                val root = activity.findViewById<View>(R.id.main_root)
                val content = activity.findViewById<View>(R.id.main_content)
                val stage = activity.findViewById<View>(R.id.stage)
                val button = activity.findViewById<View>(R.id.switch_button)
                val fullscreen = activity.findViewById<View>(R.id.fullscreen_surface)
                // Root insets are unconsumed; the normal child receives its
                // safe area once and the fullscreen sibling remains unpadded.
                val insets = root.rootWindowInsets ?: return@runOnMainSync
                val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
                val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                val area = EdgeGeometry.content(EdgeSides(bars.left, bars.top, bars.right, bars.bottom),
                    EdgeSides(cutout.left, cutout.top, cutout.right, cutout.bottom),
                    EdgeSides(ime.left, ime.top, ime.right, ime.bottom))
                val gesture = insets.getInsets(WindowInsets.Type.systemGestures())
                val mandatory = insets.getInsets(WindowInsets.Type.mandatorySystemGestures())
                val margin = EdgeGeometry.gestureMargins(
                    EdgeSides(gesture.left, gesture.top, gesture.right, gesture.bottom),
                    EdgeSides(mandatory.left, mandatory.top, mandatory.right, mandatory.bottom), area)
                val baseMargin = activity.resources.getDimensionPixelSize(R.dimen.switch_button_margin)
                val x = EdgeGeometry.track(stage.width - button.width, baseMargin, margin.left, margin.right)
                val y = EdgeGeometry.track(stage.height - button.height, baseMargin, margin.top, margin.bottom)
                correct = stage.width > 0 && stage.height > 0 && button.width > 0 && button.height > 0 &&
                    content.paddingLeft == area.left && content.paddingTop == area.top &&
                    content.paddingRight == area.right && content.paddingBottom == area.bottom &&
                    fullscreen.paddingLeft == 0 && fullscreen.paddingTop == 0 &&
                    fullscreen.paddingRight == 0 && fullscreen.paddingBottom == 0 &&
                    button.x >= x.start - 1f && button.x <= x.end + 1f &&
                    button.y >= y.start - 1f && button.y <= y.end + 1f
            }
            correct
        }
    }

    private fun evaluate(web: WebView, script: String): String? {
        val done = CountDownLatch(1)
        var answer: String? = null
        instrumentation.runOnMainSync {
            web.evaluateJavascript(script) { answer = it; done.countDown() }
        }
        assertTrue("Local fixture did not answer JavaScript", done.await(10, TimeUnit.SECONDS))
        return answer
    }

    private fun waitHistoryPage(before: ThemeSnapshot, phase: String, expectedUrl: String, expectedPath: String, title: String, requireBack: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        var sameOwner = false
        var exactAddress = false
        var historyReady = false
        var domReady = false
        var focusReady = false
        while (SystemClock.elapsedRealtime() < deadline) {
            val snapshot = themeSnapshot()
            sameOwner = snapshot != null && snapshot.activity === before.activity && snapshot.web === before.web
            instrumentation.runOnMainSync {
                exactAddress = sameOwner && before.web.url == expectedUrl
                historyReady = sameOwner && before.web.canGoBack()
                focusReady = sameOwner && before.activity.hasWindowFocus()
            }
            domReady = sameOwner && evaluate(before.web,
                "document.readyState === 'complete' && location.pathname === '$expectedPath' && document.title === '$title'") == "true"
            if (sameOwner && exactAddress && domReady && focusReady && (!requireBack || historyReady)) return
            SystemClock.sleep(100)
        }
        error("History fixture $phase not ready: sameOwner=$sameOwner exactAddress=$exactAddress " +
            "canGoBack=$historyReady domReady=$domReady focused=$focusReady")
    }

    /**
     * A real user-tapped, same-origin loopback page creates a browser history
     * entry. Chromium can skip script-created history entries without user
     * activation, and WebView.getUrl may lag same-document changes; neither
     * is needed to test native modal ownership and ordinary committed Back.
     */
    private fun checkHistoryBack(server: FixtureServer) {
        val before = requireNotNull(themeSnapshot())
        val start = server.url
        val target = start + "edge-back-fixture"
        val initialRequests = server.requests.count { it.path == "/edge-back-fixture" }
        waitHistoryPage(before, "home before link", start, "/", "Home A", false)
        text("Open Back fixture").click()
        eventually("History fixture GET did not reach local server") {
            server.requests.count { it.path == "/edge-back-fixture" } > initialRequests
        }
        waitHistoryPage(before, "destination before modal", target, "/edge-back-fixture", "Back fixture A", true)
        // A competing native modal must own its Back, not the WebView.
        res("switch_button").click()
        res("site_list")
        device.pressBack()
        eventually("Site list did not dismiss on its own Back") {
            var focused = false
            instrumentation.runOnMainSync { focused = before.activity.hasWindowFocus() }
            focused && device.findObject(By.res(pkg, "site_list")) == null
        }
        // Both the actual page and its history entry must survive the modal.
        waitHistoryPage(before, "destination after modal Back", target, "/edge-back-fixture", "Back fixture A", true)
        device.pressBack()
        waitHistoryPage(before, "home after detail Back", start, "/", "Home A", false)
    }

    /**
     * Exercise the real measured-layout breakpoint without an emulator display
     * override or a second Activity. Deliberately synthesize a content width,
     * not a claim of actual tablet/foldable posture coverage.
     */
    private fun checkWideContinuity(server: FixtureServer) {
        val before = requireNotNull(themeSnapshot())
        val activity = before.activity
        val content = activity.findViewById<View>(R.id.main_content)
        val stage = activity.findViewById<View>(R.id.stage)
        val pages = activity.findViewById<View>(R.id.pages)
        val swipe = activity.findViewById<View>(R.id.swipe)
        val pane = activity.findViewById<View>(R.id.sites_pane)
        val button = activity.findViewById<View>(R.id.switch_button)
        var originalWidth = 0
        instrumentation.runOnMainSync { originalWidth = content.layoutParams.width }
        assertEquals("\"wide fixture draft\"", evaluate(before.web,
            "document.getElementById('theme_draft').value='wide fixture draft';document.getElementById('theme_draft').value;"))
        val requests = server.requests.count { it.path == "/" }
        fun resize(safeDp: Int) {
            instrumentation.runOnMainSync {
                content.layoutParams = content.layoutParams.apply {
                    width = (safeDp * activity.resources.displayMetrics.density).toInt() +
                        content.paddingLeft + content.paddingRight
                }
            }
        }
        fun verify(wide: Boolean) {
            eventually("Measured wide breakpoint did not settle") {
                var matched = false
                instrumentation.runOnMainSync {
                    matched = (pane.visibility == View.VISIBLE) == wide &&
                        (button.visibility == View.GONE) == wide &&
                        ((pane.findViewById<View>(R.id.site_list) != null) == wide) &&
                        (!wide || pane.width > 0)
                }
                matched
            }
            val after = requireNotNull(themeSnapshot())
            assertSame(activity, after.activity)
            assertSame(before.web, after.web)
            instrumentation.runOnMainSync {
                assertSame(stage, activity.findViewById<View>(R.id.stage))
                assertSame(pages, activity.findViewById<View>(R.id.pages))
                assertSame(swipe, activity.findViewById<View>(R.id.swipe))
                if (wide) assertNotNull(pane.findViewById<View>(R.id.site_list))
            }
            assertEquals("\"wide fixture draft\"", evaluate(after.web, "document.getElementById('theme_draft').value"))
            assertEquals(requests, server.requests.count { it.path == "/" })
        }
        try {
            resize(960)
            verify(true)
            resize(700)
            verify(false)
            // Prove draft/no-reload continuity before leaving the document. Tap
            // the actual link while the pane is closed, so the synthetic wide
            // surface does not put the accessibility target off the phone screen.
            val home = server.url
            val target = home + "edge-back-fixture"
            val initialRequests = server.requests.count { it.path == "/edge-back-fixture" }
            waitHistoryPage(before, "wide fixture home before link", home, "/", "Home A", false)
            text("Open Back fixture").click()
            eventually("Wide history fixture GET did not reach local server") {
                server.requests.count { it.path == "/edge-back-fixture" } > initialRequests
            }
            waitHistoryPage(before, "wide fixture destination", target, "/edge-back-fixture", "Back fixture A", true)
            resize(960)
            eventually("Wide pane did not return for history destination") {
                var visible = false
                instrumentation.runOnMainSync {
                    visible = pane.visibility == View.VISIBLE && button.visibility == View.GONE &&
                        pane.width > 0 && pane.findViewById<View>(R.id.site_list) != null
                }
                visible
            }
            waitHistoryPage(before, "destination after wide resize", target, "/edge-back-fixture", "Back fixture A", true)
            fun paneBack(viewId: Int) {
                instrumentation.runOnMainSync {
                    val control = pane.findViewById<View>(viewId)
                    if (control is android.widget.EditText) {
                        // The fixture has two rows; expose the otherwise hidden
                        // eight-site search solely to exercise its keyboard owner.
                        // IME-first ordering is separately covered by the pure test.
                        control.visibility = View.VISIBLE
                        control.showSoftInputOnFocus = false
                    }
                    assertTrue("Native pane control did not accept focus", control.requestFocusFromTouch())
                    assertTrue(pane.hasFocus())
                }
                device.pressBack()
                eventually("Pane Back did not return focus to the live detail") {
                    var departed = false
                    instrumentation.runOnMainSync { departed = !pane.hasFocus() && before.web.hasFocus() }
                    departed
                }
                waitHistoryPage(before, "destination after pane Back", target, "/edge-back-fixture", "Back fixture A", true)
            }
            paneBack(R.id.site_list)
            paneBack(R.id.site_search)
            // Now that the pane has yielded focus, a further Back is the detail's.
            device.pressBack()
            waitHistoryPage(before, "home after wide detail Back", home, "/", "Home A", false)
        } finally {
            instrumentation.runOnMainSync {
                content.layoutParams = content.layoutParams.apply { width = originalWidth }
            }
        }
        // Actual document navigation may legitimately reset the form or issue
        // another request; do not assert the old draft after navigating Back.
        eventually("Phone layout did not return after fixture resize") {
            var narrow = false
            instrumentation.runOnMainSync {
                narrow = pane.visibility == View.GONE && button.visibility == View.VISIBLE &&
                    pane.findViewById<View>(R.id.site_list) == null
            }
            narrow
        }
        waitHistoryPage(before, "home after restoring phone width", server.url, "/", "Home A", false)
    }

    private fun checkThemeContinuity(server: FixtureServer) {
        // The hosted smoke emulator is API 35; this public API changes only the test app's mode.
        if (Build.VERSION.SDK_INT < 31) return
        val manager = requireNotNull(context.getSystemService(UiModeManager::class.java))
        val before = requireNotNull(themeSnapshot())
        val dark = before.mode == Configuration.UI_MODE_NIGHT_YES
        val originalMode = if (dark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
        val newMode = if (dark) UiModeManager.MODE_NIGHT_NO else UiModeManager.MODE_NIGHT_YES
        val expected = if (dark) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
        assertEquals("\"fixture draft\"", evaluate(before.web,
            "document.getElementById('theme_draft').value='fixture draft';document.getElementById('theme_draft').value;"))
        val requests = server.requests.count { it.path == "/" }
        try {
            manager.setApplicationNightMode(newMode)
            eventually("App did not receive night-mode change") { themeSnapshot()?.mode == expected }
            val after = requireNotNull(themeSnapshot())
            assertSame("Theme change recreated MainActivity", before.activity, after.activity)
            assertSame("Theme change replaced the site's WebView", before.web, after.web)
            assertNotSame("Theme change kept old native controls", before.toolbar, after.toolbar)
            assertEquals(after.expectedText, after.siteText)
            assertNotEquals("Native text colour did not change", before.siteText, after.siteText)
            eventually("Page colour scheme did not follow app theme") {
                evaluate(after.web, "matchMedia('(prefers-color-scheme: dark)').matches") ==
                    (expected == Configuration.UI_MODE_NIGHT_YES).toString()
            }
            assertEquals("\"fixture draft\"", evaluate(after.web, "document.getElementById('theme_draft').value"))
            assertEquals("Theme switch reloaded the fixture page", requests, server.requests.count { it.path == "/" })
        } finally {
            // The fixture uses a disposable emulator. Return it to the starting appearance.
            manager.setApplicationNightMode(originalMode)
            eventually("App did not return to initial mode") { themeSnapshot()?.mode == before.mode }
        }
    }

    @Test
    fun openSwitchCookiesLoginDeleteAndDownload() {
        // Do not silently skip the isolation check on an obsolete WebView. A CI image without
        // MULTI_PROFILE cannot validate this security property and should fail with a diagnosis.
        instrumentation.runOnMainSync {
            assertTrue("CI needs WebView MULTI_PROFILE support", Profiles.supported)
        }
        val downloadName = "switchyard-ci-${UUID.randomUUID()}.txt"
        val payload = "Switchyard fixture download\n"
        val authValue = "Basic " + Base64.encodeToString("fixture:secret".toByteArray(), Base64.NO_WRAP)
        var downloadUri: Uri? = null
        FixtureServer("A", downloadName, payload, authValue).use { a ->
            FixtureServer("B", downloadName, payload, authValue).use { b ->
                val first = Site(Prefs.newId(), "Fixture A", a.url)
                val second = Site(Prefs.newId(), "Fixture B", b.url, display = SiteDisplay(115, true, true))
                val prefs = Prefs(context)
                // Seed the list before launch; opening/switching/deleting is done through
                // the real user interface. Fresh CI AVD has no real site data.
                instrumentation.runOnMainSync {
                    check(prefs.sites.isEmpty()) { "Run on a fresh emulator with no saved sites." }
                    // Suppress automatic checks on the GitHub channel; the store build
                    // contains no updater or updater preference implementation.
                    context.getSharedPreferences("switchyard", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean("automatic_update_checks", false).apply()
                    prefs.sites = listOf(first, second)
                    prefs.currentId = first.id
                }
                try {
                    context.startActivity(Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    text("Home A")
                    eventually("First site loaded") { a.requests.any { it.path == "/" } }
                    checkEdgeInsets()
                    checkHistoryBack(a)
                    checkThemeContinuity(a)
                    checkWideContinuity(a)
                    checkEdgeInsets()

                    pick(second)
                    text("Home B")
                    eventually("Second site loaded") { b.requests.any { it.path == "/" } }
                    val firstB = b.requests.first { it.path == "/" }
                    assertFalse("A's cookie reached B", firstB.cookie.contains("session=A"))
                    val firstA = a.requests.first { it.path == "/" }
                    assertTrue("Fixture did not receive a real WebView UA", firstA.userAgent.contains("Android"))
                    assertFalse("Default site identified the app", firstA.userAgent.contains("SwitchyardApp/"))
                    assertEquals("Desktop layout request changed more than the mobile indicator",
                        SiteDisplay.desktopAgent(firstA.userAgent), firstB.userAgent)
                    assertFalse("Desktop preference implicitly identified the app", firstB.userAgent.contains("SwitchyardApp/"))

                    pick(first)
                    text("Home A")
                    val before = a.requests.count { it.path == "/" }
                    res("switch_button").click()
                    find(By.res("android", "button2")).click()
                    eventually("Reload did not preserve site A's cookie") {
                        a.requests.filter { it.path == "/" }.drop(before).any { it.cookie.contains("session=A") }
                    }
                    assertFalse("B's cookie reached A",
                        a.requests.filter { it.path == "/" }.drop(before).any { it.cookie.contains("session=B") })
                    assertTrue("Desktop preference leaked into A",
                        a.requests.filter { it.path == "/" }.drop(before).all { it.userAgent == firstA.userAgent })
                    text("Home A")

                    // A same-site share must leave the pending HTTP login behind, not let its
                    // old dialog survive and accept credentials for the wrong page.
                    clickLoginFixture("after site reload, before pending-login share", a.url)
                    res("user")
                    confirmShare(a.url + "shared") {
                        assertFalse("Shared page loaded before confirmation", a.requests.any { it.path == "/shared" })
                    }
                    text("Shared page A")
                    assertNull("Old login dialog survived navigation", device.findObject(By.res(pkg, "user")))
                    assertFalse("Unanswered old login was sent", a.requests.any {
                        it.path == "/auth" && it.authorization.isNotEmpty()
                    })

                    // A later confirmed share should remain the current page even after the
                    // old loadFresh asynchronous fallback would have fired.
                    confirmShare(a.url)
                    text("Home A")
                    SystemClock.sleep(1_700)
                    text("Home A")
                    assertTrue("Confirmed shared page was not requested", a.requests.any { it.path == "/shared" })

                    clickLoginFixture("after confirmed share back home, before credential entry", a.url)
                    res("user").text = "fixture"
                    res("password").text = "secret"
                    find(By.res("android", "button1")).click()
                    text("Authenticated A")
                    eventually("Server never received the entered login") {
                        a.requests.any { it.path == "/auth" && it.authorization == authValue }
                    }

                    text("Download fixture").click()
                    // Auto-start on a user tap is normal. If the page produces a confirmation,
                    // accept just this fixture and then verify the exact saved file contents.
                    eventually("Fixture download did not finish") {
                        if (device.hasObject(By.text(label(R.string.download_ask_title)))) {
                            device.findObject(By.res("android", "button1"))
                                ?.takeIf { it.isEnabled }?.click()
                        }
                        downloadUri = findDownload(downloadName)
                        downloadUri != null
                    }
                    val actual = context.contentResolver.openInputStream(requireNotNull(downloadUri))!!
                        .bufferedReader().use { it.readText() }
                    assertEquals(payload, actual)
                    val completed = CompletedDownloads.read(context.contentResolver, requireNotNull(downloadUri),
                        payload.toByteArray().size.toLong())
                    assertNotNull("Expected a verified non-pending saved row", completed)
                    assertEquals(downloadName, completed?.name)
                    assertEquals("text/plain", completed?.mime)
                    assertNull(CompletedDownloads.read(context.contentResolver, requireNotNull(downloadUri), 1))
                    // The app offers actions, but never launches another app on completion alone.
                    fileOptions(requireNotNull(completed)).click()
                    assertTrue(find(By.res("android", "button1")).text.equals(label(R.string.download_file_open), ignoreCase = true))
                    assertTrue(find(By.res("android", "button3")).text.equals(label(R.string.download_file_share), ignoreCase = true))
                    find(By.res("android", "button2")).click()
                    assertTrue("Download did not use the site's cookie",
                        a.requests.any { it.path == "/file" && it.cookie.contains("session=A") })
                    assertFalse("Download used another site's cookie",
                        a.requests.any { it.path == "/file" && it.cookie.contains("session=B") })
                    assertTrue("Normal HTTP attachment is a GET", a.requests.any {
                        it.path == "/file" && it.method == "GET"
                    })

                    // A form attachment cannot be repeated as a blind GET.
                    text("Form export fixture").click()
                    eventually("Synthetic form POST did not arrive") {
                        a.requests.any { it.path == "/form-export" && it.method == "POST" && it.fixtureBody }
                    }
                    text(label(R.string.download_method_unknown))
                    assertFalse("Form response was speculatively fetched as GET",
                        a.requests.any { it.path == "/form-export" && it.method == "GET" })
                    assertNull(findDownload(downloadName + ".post.txt"))

                    res("switch_button").click()
                    find(By.desc(context.getString(R.string.more_for, second.name))).click()
                    text(label(R.string.delete_site)).click()
                    find(By.res("android", "button1")).click()
                    eventually("Deleted site still present") { prefs.site(second.id) == null }
                    assertNotNull(prefs.site(first.id))
                    res("switch_button").click()
                    find(row(first, true))
                    assertNull(device.findObject(row(second, false)))
                    assertNull(device.findObject(row(second, true)))
                } finally {
                    downloadUri?.let { context.contentResolver.delete(it, null, null) }
                    findDownload(downloadName + ".post.txt")?.let { context.contentResolver.delete(it, null, null) }
                }
            }
        }
    }

    /** Require the actual saved-file action, not just the appearance of a MediaStore row. */
    private fun fileOptions(expected: CompletedFile): UiObject2 {
        val label = label(R.string.download_file_options)
        val selector = By.res(pkg, "bar_action").text(Pattern.compile(
            Pattern.quote(label), Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
        ))
        val action = device.wait(Until.findObject(selector), timeout)
        // If the bar is absent, tell the next run whether publication proof,
        // pending work or native accessibility/visibility is missing. Never
        // log the URI, filename, contents, displayed message or credentials.
        var remembered = false
        var available = false
        var active = false
        var barShown = false
        var actionShown = false
        var actionMatches = false
        var actionEnabled = false
        var savedMessage = false
        var noActionsMessage = false
        var focused = false
        instrumentation.runOnMainSync {
            val exact = CompletedDownloads.snapshot().firstOrNull { saved ->
                // Some providers return an aggregate rather than a concrete
                // URI for the insert. Resolve that exact URI independently
                // before comparing every field; no filename-only fallback.
                saved == expected || (concreteDownloadRow(saved.uri) == expected.uri &&
                    saved == expected.copy(uri = saved.uri))
            }
            remembered = exact != null
            active = Downloads.hasActive
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull() ?: return@runOnMainSync
            available = exact != null && CompletedDownloads.available(activity, exact)
            focused = activity.hasWindowFocus()
            val bar = activity.findViewById<View>(R.id.download_bar)
            val button = bar.findViewById<TextView>(R.id.bar_action)
            val message = bar.findViewById<TextView>(R.id.bar_text)
            barShown = bar.isShown
            actionShown = button.isShown
            actionEnabled = button.isEnabled
            actionMatches = button.text.toString().equals(label, ignoreCase = true)
            savedMessage = message.text.toString() == activity.getString(R.string.download_done, activity.displayLabel(expected.name))
            noActionsMessage = message.text.toString() == activity.getString(
                R.string.download_done_no_actions, activity.displayLabel(expected.name),
            )
        }
        val diagnostics = "remembered=$remembered available=$available active=$active bar=$barShown " +
            "actionShown=$actionShown actionEnabled=$actionEnabled actionMatches=$actionMatches " +
            "savedMessage=$savedMessage noActionsMessage=$noActionsMessage focused=$focused"
        check(action != null && remembered && available && barShown && actionShown && actionEnabled &&
            actionMatches && savedMessage) { "Verified completion action not ready: $diagnostics" }
        return requireNotNull(action)
    }

    private fun concreteDownloadRow(uri: Uri): Uri? =
        context.contentResolver.query(uri, arrayOf(MediaStore.Downloads._ID, MediaStore.MediaColumns.VOLUME_NAME),
            null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(1)) null else {
                val row = ContentUris.withAppendedId(MediaStore.Downloads.getContentUri(cursor.getString(1)), cursor.getLong(0))
                if (cursor.moveToNext()) null else row
            }
        }

    private fun findDownload(name: String): Uri? {
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        return context.contentResolver.query(collection, arrayOf(MediaStore.Downloads._ID, MediaStore.MediaColumns.VOLUME_NAME),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.IS_PENDING}=0",
            arrayOf(name), null)?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(1)) null else {
                // The external collection is a synthetic aggregate. The insert
                // resolves to a concrete volume; independently obtain the row's
                // provider identity instead of manufacturing an aggregate URI.
                val row = ContentUris.withAppendedId(MediaStore.Downloads.getContentUri(cursor.getString(1)), cursor.getLong(0))
                if (cursor.moveToNext()) null else row // ambiguous fixture rows are not a match
            }
        }
    }

    private data class Request(val path: String, val cookie: String, val authorization: String, val userAgent: String,
                               val method: String, val fixtureBody: Boolean)

    private class FixtureServer(
        private val site: String,
        private val filename: String,
        private val payload: String,
        private val authValue: String,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}/"
        val requests = CopyOnWriteArrayList<Request>()
        private val listener = thread(isDaemon = true, name = "fixture-$site") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: java.io.IOException) { break }
                // Chrome may pre-open idle sockets. Don't let one block another request.
                thread(isDaemon = true) {
                    socket.use {
                        try { reply(it) } catch (_: java.io.IOException) { /* client closed */ }
                    }
                }
            }
        }

        private fun reply(socket: Socket) {
            socket.soTimeout = 5_000
            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val line = reader.readLine() ?: return
            val method = line.substringBefore(' ')
            val path = line.split(' ').getOrNull(1) ?: return
            val headers = mutableMapOf<String, String>()
            while (true) {
                val header = reader.readLine()?.takeIf { it.isNotEmpty() } ?: break
                headers[header.substringBefore(':').lowercase()] = header.substringAfter(':').trim()
            }
            var fixtureBody = false
            if (method == "POST") {
                val length = headers["content-length"]?.toIntOrNull()?.takeIf { it in 0..128 } ?: return
                val chars = CharArray(length)
                var pos = 0
                while (pos < chars.size) {
                    val got = reader.read(chars, pos, chars.size - pos)
                    if (got <= 0) return
                    pos += got
                }
                fixtureBody = String(chars) == "fixture=demo"
            }
            val request = Request(path, headers["cookie"].orEmpty(), headers["authorization"].orEmpty(),
                headers["user-agent"].orEmpty(), method, fixtureBody)
            requests += request
            val extra = mutableListOf<String>()
            var status = "200 OK"
            var type = "text/html; charset=utf-8"
            val body = when (path) {
                "/" -> {
                    extra += "Set-Cookie: session=$site; Path=/"
                    page("Home $site", "<a href='/auth'>Open login fixture</a><br><a href='/edge-back-fixture'>Open Back fixture</a>")
                }
                "/edge-back-fixture" -> page("Back fixture $site", "Local history destination")
                "/shared" -> page("Shared page $site", "<a href='/auth'>Open login fixture</a>")
                "/auth" -> if (request.authorization == authValue) {
                    page("Authenticated $site", """<a href='/file'>Download fixture</a>
                        <form method='post' action='/form-export'>
                        <input type='hidden' name='fixture' value='demo'>
                        <button type='submit'>Form export fixture</button></form>""")
                } else {
                    status = "401 Unauthorized"
                    extra += "WWW-Authenticate: Basic realm=\"Switchyard fixture $site\""
                    "Login required"
                }
                "/file" -> {
                    type = "application/octet-stream"
                    extra += "Content-Disposition: attachment; filename=\"$filename\""
                    payload
                }
                "/form-export" -> {
                    type = "application/octet-stream"
                    extra += "Content-Disposition: attachment; filename=\"$filename.post.txt\""
                    if (method == "POST" && request.fixtureBody) "synthetic POST result" else "unexpected speculative GET"
                }
                else -> { status = "404 Not Found"; "" }
            }.toByteArray(Charsets.UTF_8)
            val out = socket.getOutputStream()
            out.write(("HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                "Content-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                extra.joinToString("") { "$it\r\n" } + "\r\n").toByteArray(Charsets.US_ASCII))
            out.write(body)
            out.flush()
        }

        private fun page(title: String, link: String) = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <meta name="color-scheme" content="light dark">
            <title>$title</title></head><body><h1>$title</h1><p>$link</p>
            <input id="theme_draft" type="text" aria-label="Theme draft"></body></html>
        """.trimIndent()

        override fun close() {
            server.close()
            listener.join(1_000)
        }
    }
}
