package com.tickip.switchyard

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Opt-in only, on a freshly cleared disposable hosted emulator. */
@RunWith(AndroidJUnit4::class)
class ReadmeCaptureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val pkg = context.packageName
    private val prefs = Prefs(context)
    private val timeout = 30_000L

    private data class Demo(val name: String, val port: Int, val group: String, val heading: String,
        val facts: List<String>, val color: String) {
        val url get() = "http://127.0.0.1:$port/"
    }

    private val demos = listOf(
        Demo("Home Dashboard", 18760, "Home", "Demo home", listOf("Indoor temperature · 21°C", "3 lights off", "Window closed"), "#20665c"),
        Demo("Documents", 18761, "Home", "Demo documents", listOf("Garden notes", "Sample calendar"), "#375d94"),
        Demo("Router", 18762, "Network", "Demo network", listOf("4 connected devices", "Status · Online"), "#314a70"),
        Demo("DNS Monitor", 18763, "Network", "Demo DNS", listOf("24 example queries today", "Status · Ready"), "#6850a7"),
        Demo("Greenhouse", 18764, "Home", "Demo greenhouse", listOf("Soil moisture · 42%", "Air · 19°C"), "#427a39"),
        Demo("Print Queue", 18765, "Workshop", "Demo print queue", listOf("Sample cube · 38%", "Example job"), "#9b5b21"),
        Demo("Media Library", 18766, "Home", "Demo media library", listOf("Test clip", "Sample gallery"), "#934568"),
        Demo("Workshop Notes", 18767, "Workshop", "Demo workshop", listOf("Label drawer", "Sort fasteners"), "#745a38"),
    )

    private fun find(selector: BySelector): UiObject2 =
        device.wait(Until.findObject(selector), timeout) ?: error("Expected synthetic capture control missing")
    private fun res(id: String) = find(By.res(pkg, id))
    private fun text(value: String) = find(By.text(value))
    private fun label(id: Int) = context.getString(id)

    private fun eventually(message: String, test: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            if (test()) return
            SystemClock.sleep(100)
        }
        assertTrue(message, test())
    }

    /** Fail closed even if the hosted image ignores its airplane-mode switch. */
    private fun assertOffline() {
        val connectivity = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        check(connectivity.allNetworks.isEmpty()) { "Capture requires no Android network" }
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: error("No interface inventory")
        check(interfaces.none { iface ->
            iface.isUp && !iface.isLoopback && iface.inetAddresses.toList().any { !it.isLoopbackAddress }
        }) { "Capture requires loopback-only interfaces" }
    }

    private fun mode(dark: Boolean) {
        requireNotNull(context.getSystemService(UiModeManager::class.java)).setApplicationNightMode(
            if (dark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
        )
        eventually("Capture theme did not change") {
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        device.waitForIdle()
    }

    private fun assertDemoSites(expected: Int) {
        val sites = prefs.sites
        assertEquals(expected, sites.size)
        assertTrue(sites.zip(demos).all { (site, demo) ->
            site.name == demo.name && site.url == demo.url && !site.alertDown && !site.alertFeed &&
                !site.alertPrinter && !site.background && site.notes != NotePermission.ALLOWED &&
                site.loginUrl == null && site.feedUrl == null && !site.externalBrowser && !site.identifyApp
        })
    }

    private fun pickerVisible() = device.hasObject(By.res(pkg, "site_list"))

    private fun openPicker() {
        assertFalse("Unexpected existing picker", pickerVisible())
        res("switch_button").click()
        res("site_list")
    }

    /** Back can dismiss the IME first; do not accidentally leave the app on a second Back. */
    private fun closePicker() {
        repeat(2) {
            if (!pickerVisible()) return
            device.pressBack()
            device.waitForIdle()
        }
        eventually("Site picker did not close") { !pickerVisible() }
    }

    private fun add(demo: Demo, first: Boolean) {
        if (!first) {
            openPicker()
            find(By.res("android", "button1")).click()
        }
        res("name").text = demo.name
        scrollTo(By.res(pkg, "address")).text = demo.url
        scrollTo(By.res(pkg, "save")).click()
        eventually("Synthetic site not saved") { prefs.sites.any { it.name == demo.name && it.url == demo.url } }
        res("switch_button")
    }

    private fun scrollTo(selector: BySelector): UiObject2 {
        repeat(24) {
            device.findObject(selector)?.let { return it }
            val scroll = device.findObject(By.scrollable(true)) ?: error("Editor not scrollable")
            scroll.scroll(Direction.DOWN, 0.7f)
        }
        error("Synthetic editor control was not reachable")
    }

    private fun rowSelector(demo: Demo): BySelector {
        val saved = prefs.sites.single { it.name == demo.name }
        val label = context.getString(if (saved.id == prefs.currentId) R.string.site_row_current_label
            else R.string.site_row_label, demo.name, Address.display(demo.url))
        val description = saved.group?.let { context.getString(R.string.site_row_group, label, it) } ?: label
        return By.res(pkg, "site_details").desc(description)
    }

    private fun row(demo: Demo): UiObject2 = find(rowSelector(demo))

    private fun more(demo: Demo) = find(By.desc(context.getString(R.string.more_for, demo.name)))
    private fun selectSearch(demo: Demo) { res("site_search").text = demo.name; more(demo) }

    private fun groupAll() {
        openPicker()
        for (demo in demos) {
            selectSearch(demo)
            more(demo).click()
            text(label(R.string.change_group)).click()
            find(By.clazz("android.widget.EditText").focused(true)).text = demo.group
            find(By.res("android", "button1")).click()
            eventually("Synthetic group not saved") { prefs.sites.any { it.name == demo.name && it.group == demo.group } }
            res("site_search")
        }
        res("site_search").text = ""
        closePicker()
    }

    private fun select(demo: Demo) {
        openPicker()
        selectSearch(demo)
        row(demo).click()
        eventually("Selection did not dismiss picker") { !pickerVisible() }
        text(demo.heading)
    }

    private fun shot(directory: File, name: String, dark: Boolean) {
        device.waitForIdle()
        assertOffline()
        assertDemoSites(8)
        assertEquals(pkg, device.currentPackageName)
        assertEquals(if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO,
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        assertTrue("Capture failed", device.takeScreenshot(File(directory, name), 1f, 100))
    }

    @Test
    fun captureSyntheticReadme() {
        assumeTrue("Opt-in hosted capture only", InstrumentationRegistry.getArguments().getString("readmeCapture") == "true")
        assertEquals(35, Build.VERSION.SDK_INT)
        assertTrue("Disposable emulator required", Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
        assertOffline()
        instrumentation.runOnMainSync {
            assertTrue("Clean multi-profile capture required", prefs.sites.isEmpty() && Profiles.supported)
        }
        assertEquals("en", context.resources.configuration.locales[0].language)
        assertTrue(context.getSharedPreferences("switchyard", Context.MODE_PRIVATE)
            .edit().putBoolean("automatic_update_checks", false).commit())
        val directory = File(context.filesDir, "readme-capture")
        assertTrue("New capture directory required", directory.mkdir())
        val fixtures = mutableListOf<Fixture>()
        try {
            demos.forEach { fixtures += Fixture(it) }
            mode(false)
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            for ((index, demo) in demos.withIndex()) {
                add(demo, index == 0)
                assertDemoSites(index + 1)
            }
            groupAll()
            assertEquals(demos.map { it.group }, prefs.sites.map { it.group })
            select(demos.first())
            res("page_toolbar")
            assertFalse("Picker obscures home screenshot", pickerVisible())
            text("Illustrative demo data")
            shot(directory, "home-dashboard-light.png", false)

            mode(true)
            openPicker()
            res("site_search")
            res("group_filter")
            demos.forEach { row(it) }
            shot(directory, "site-switcher-dark.png", true)
            res("group_filter").click()
            text(context.getString(R.string.site_group_label, "Network")).click()
            row(demos[2])
            row(demos[3])
            assertFalse(device.hasObject(rowSelector(demos[4])))
            shot(directory, "site-search-dark.png", true)
            closePicker()

            mode(false)
            assertFalse("Picker obscures page tools screenshot", pickerVisible())
            res("page_menu").click()
            assertEquals(demos.first().url, res("page_url").text)
            shot(directory, "page-tools-light.png", false)
            device.pressBack()

            openPicker()
            selectSearch(demos[4])
            more(demos[4]).click()
            text(label(R.string.edit_site)).click()
            assertFalse("Picker obscures editor screenshot", pickerVisible())
            assertEquals("Greenhouse", res("name").text)
            shot(directory, "edit-site-light.png", false)

            assertOffline()
            val webview = requireNotNull(WebView.getCurrentWebViewPackage())
            File(directory, "device.json").writeText(JSONObject()
                .put("api", Build.VERSION.SDK_INT).put("appVersion", BuildConfig.VERSION_NAME)
                .put("webViewPackage", webview.packageName).put("webViewVersion", webview.versionName)
                .put("width", device.displayWidth).put("height", device.displayHeight).toString())
        } finally {
            fixtures.forEach { it.close() }
        }
    }

    /** Eight loopback-only, credential-free HTML/CSS pages; no remote links. */
    private class Fixture(private val demo: Demo) : AutoCloseable {
        private val server = ServerSocket(demo.port, 8, InetAddress.getByName("127.0.0.1"))
        init {
            thread(isDaemon = true, name = "readme-fixture") {
                while (!server.isClosed) {
                    val socket = try { server.accept() } catch (_: IOException) { break }
                    thread(isDaemon = true) {
                        socket.use { try { reply(it) } catch (_: IOException) { /* Closed client */ } }
                    }
                }
            }
        }
        private fun reply(socket: Socket) {
            socket.soTimeout = 5_000
            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val request = reader.readLine() ?: return
            var ended = false
            for (i in 0 until 128) {
                if (reader.readLine().isNullOrEmpty()) { ended = true; break }
            }
            if (!ended) return
            val root = request.split(' ').getOrNull(1) == "/"
            val html = if (root) page() else ""
            val data = html.toByteArray(Charsets.UTF_8)
            val status = if (root) "200 OK" else "404 Not Found"
            socket.getOutputStream().apply {
                write(("HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\nContent-Length: ${data.size}\r\n" +
                    "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'\r\n\r\n")
                    .toByteArray(Charsets.US_ASCII))
                write(data); flush()
            }
        }
        private fun page() = """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="color-scheme" content="light dark"><title>${demo.heading}</title>
            <style>
            *{box-sizing:border-box}body{font:16px system-ui,sans-serif;margin:0;padding:22px;background:#f2f5f4;color:#172823}
            header{background:${demo.color};color:white;border-radius:18px;padding:26px 20px;margin-bottom:18px}
            h1{margin:0 0 10px;font-size:30px}header p{margin:0;font-size:13px}
            section{padding:20px;background:white;border:1px solid #d8e1dd;border-radius:15px;margin:12px 0;font-weight:600}
            @media(prefers-color-scheme:dark){body{background:#101816;color:#edf5f1}section{background:#1b2b25;border-color:#334940}}
            </style></head><body><header><h1>${demo.heading}</h1><p>Illustrative demo data</p></header>
            ${demo.facts.joinToString("") { "<section>$it</section>" }}
            </body></html>
        """.trimIndent()
        override fun close() = server.close()
    }
}
