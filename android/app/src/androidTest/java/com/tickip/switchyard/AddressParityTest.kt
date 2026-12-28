package com.tickip.switchyard

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Compare accepted authorities with the actual Chromium URL parser. No navigation
 * or DNS for the synthetic URLs: load one empty data document with network/files
 * disabled and execute the parser only.
 */
@RunWith(AndroidJUnit4::class)
class AddressParityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @SuppressLint("SetJavaScriptEnabled")
    @Test fun acceptedSubsetMatchesRealWebViewOriginAndLegacyAliasesAreGuarded() {
        lateinit var web: WebView
        val ready = CountDownLatch(1)
        instrumentation.runOnMainSync {
            web = WebView(instrumentation.targetContext)
            with(web.settings) {
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = true
            }
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) { ready.countDown() }
            }
            web.loadDataWithBaseURL(null, "<!doctype html><title>Origin parity</title>", "text/html", "UTF-8", null)
        }
        try {
            assertTrue("Synthetic document did not load", ready.await(15, TimeUnit.SECONDS))
            val accepted = listOf(
                "https://fa\u00df.example/",
                "https://B\u00dcCHER.example:8443/path",
                "https://a\u03c2.example/",
                "https://b\u00fccher\u3002example/",
                "https://xn--fa-hia.example/",
                "https://fass.example/",
                "https://\u212a.example/",
                "http://my_box:8080/",
                "https://EXAMPLE.invalid.:443/",
                "http://192.0.2.123:80/",
                "http://[0:0:0:0:0:0:0:1]:81/",
                "https://[2001:0DB8:000:0:0:ff00:0042:8329]/",
                "https://[::ffff:192.0.2.1]/",
                "http://[0:0:1:0:0:2:3:4]/",
            )
            for (raw in accepted) {
                val normalized = requireNotNull(Address.normalize(raw)) { "Strict input refused $raw" }
                assertTrue("Normalized authority not accepted at runtime: $raw", Address.safeNetworkUrl(normalized))
                assertEquals(raw, browserOrigin(web, raw), Address.origin(normalized))
                assertEquals(raw, browserOrigin(web, normalized), Address.origin(normalized))
            }
            assertEquals("https://xn--fa-hia.example/", Address.normalize("https://fa\u00df.example/"))
            assertEquals("http://[::1]:81/", Address.normalize("http://[0:0:0:0:0:0:0:1]:81/"))
            assertFalse(Address.safeNetworkUrl("https://\u212a.example/"))

            for (alias in listOf("127.1", "0177.0.0.1", "0x7f000001", "2130706433", "127.0.0.1.")) {
                val raw = "http://$alias/"
                assertNull("Ambiguous numeric input must be refused: $raw", Address.normalize(raw))
                assertFalse(Address.safeNetworkUrl(raw))
                val actual = requireNotNull(browserOrigin(web, raw))
                assertEquals("http://127.0.0.1:80", actual)
                assertTrue("Legacy endpoint must stay protected", actual in Address.protectedOrigins(raw))
            }
            // Rejection outside our accepted subset need not match a browser.
            // Check both app entry and runtime gates first, independently of
            // whether this Chromium version accepts an excluded input.
            for (raw in listOf("http://[::::]/", "http://[1:2]/", "http://0x100000000/",
                "http://09/", "https://xn--.invalid/", "https://a\u200db.example/",
                "https://xn--ab-m1t.example/", "http://%65xample.invalid/",
                "http://user@example.invalid/", "http://example.invalid:0/")) {
                assertNull("Excluded input must be refused: $raw", Address.normalize(raw))
                assertFalse("Excluded authority must be unavailable: $raw", Address.safeNetworkUrl(raw))
            }

            // Chromium has accepted context-invalid joiners and empty A-labels
            // on API 35. Observe their canonical form when accepted, without
            // requiring permissive behavior or matching browser rejection.
            for ((raw, expected) in listOf(
                "https://a\u200db.example/" to "https://xn--ab-m1t.example:443",
                "https://xn--ab-m1t.example/" to "https://xn--ab-m1t.example:443",
                "https://xn--.invalid/" to "https://xn--.invalid:443",
                "http://%65xample.invalid/" to "http://example.invalid:80",
                "http://user@example.invalid/" to "http://example.invalid:80",
                "http://example.invalid:0/" to "http://example.invalid:0",
            )) browserOrigin(web, raw)?.let { assertEquals(raw, expected, it) }
        } finally {
            instrumentation.runOnMainSync { web.destroy() }
        }
    }

    private fun browserOrigin(web: WebView, input: String): String? {
        val complete = CountDownLatch(1)
        var result: String? = null
        instrumentation.runOnMainSync {
            web.evaluateJavascript(
                """(function (s) {
                  try {
                    const u = new URL(s);
                    const port = u.port || (u.protocol === 'https:' ? '443' : '80');
                    return u.protocol + '//' + u.hostname + ':' + port;
                  } catch (e) { return null; }
                })(""" + JSONObject.quote(input) + ")",
            ) { encoded ->
                result = JSONTokener(encoded ?: "null").nextValue() as? String
                complete.countDown()
            }
        }
        assertTrue("WebView URL parser callback timed out", complete.await(10, TimeUnit.SECONDS))
        return result
    }
}
