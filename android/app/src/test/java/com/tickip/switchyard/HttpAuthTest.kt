package com.tickip.switchyard

import com.tickip.switchyard.PopupRule.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpAuthTest {
    @Test fun savedLoginIsTriedOnceThenAsked() {
        assertEquals(Action.USE_SAVED, PopupRule.decide(firstTry = true, ready = true, cancelled = false))
        assertEquals(Action.ASK, PopupRule.decide(firstTry = false, ready = true, cancelled = false))
        assertEquals(Action.ASK, PopupRule.decide(firstTry = true, ready = false, cancelled = false))
        assertEquals(Action.REFUSE, PopupRule.decide(firstTry = true, ready = false, cancelled = true))
        assertEquals(Action.REFUSE, PopupRule.decide(firstTry = false, ready = true, cancelled = true))
    }

    private val login = Login("me", "secret")
    private val router = LoginScope("192.0.2.10", 80, "Router")

    @Test fun onHttpALoginNeedsAYesOncePerRun() {
        val run = LoginsInUse()
        assertFalse(run.maySend(router, secure = false))
        assertTrue(run.maySend(router, secure = true))
        run.use(router, login, secure = false)
        assertTrue(run.maySend(router, secure = false))
        assertEquals(login, run.login(router))
        // The yes is for this login area only, and a new run starts without it.
        assertFalse(run.maySend(router.copy(realm = "Other"), secure = false))
        assertFalse(run.maySend(router.copy(port = 81), secure = false))
        assertFalse(run.maySend(router.copy(host = "192.0.2.11"), secure = false))
        assertFalse(LoginsInUse().maySend(router, secure = false))
    }

    @Test fun aLoginUsedOnHttpsIsNoYesForHttp() {
        val run = LoginsInUse()
        run.use(router, login, secure = true)
        assertFalse(run.maySend(router, secure = false))
        run.use(router, login, secure = false)
        run.use(router, Login("me", "newer"), secure = true)
        assertFalse(run.maySend(router, secure = false))
    }

    @Test fun aRefusedLoginWaitsForANewOne() {
        for (secure in listOf(true, false)) {
            val run = LoginsInUse()
            run.use(router, login, secure)
            run.refuse(router)
            assertTrue(run.wasRefused(router))
            assertFalse(run.maySend(router, secure))
            run.use(router, Login("me", "right"), secure)
            assertFalse(run.wasRefused(router))
            assertTrue(run.maySend(router, secure))
        }
    }

    @Test fun forgettingTakesTheYesAlong() {
        val run = LoginsInUse()
        val other = router.copy(host = "192.0.2.11")
        run.use(router, login, secure = false)
        run.use(other, login, secure = false)
        run.forget { it == router }
        assertFalse(run.maySend(router, secure = false))
        assertNull(run.login(router))
        assertTrue(run.maySend(other, secure = false))
        assertFalse(run.any { it == router })
    }

    @Test fun scopeIsHostPortAndRealm() {
        val scope = LoginScope("192.0.2.10", 80, "Router | \"API\" é")
        assertEquals(scope, LoginScope.decode(scope.encode()))
        assertNotEquals(scope.encode(), scope.copy(port = 81).encode())
        assertNotEquals(scope.encode(), scope.copy(realm = "").encode())
        assertNotEquals(scope.encode(), scope.copy(host = "192.0.2.11").encode())
        assertEquals(LoginScope("[2001:db8::1]", 80, ""), LoginScope.decode(LoginScope("[2001:db8::1]", 80, "").encode()))
        assertNull(LoginScope.decode("nonsense"))
        assertNull(LoginScope.decode("a|b|"))
        assertTrue(scope.isFor("http://192.0.2.10/x"))
        assertFalse(scope.isFor("http://192.0.2.10:81/"))
        assertFalse(scope.isFor("https://192.0.2.10/"))
    }

    @Test fun readsChallenges() {
        val c = HttpAuth.parse(listOf("""Basic realm="a, \"b\"", Digest realm="p", qop="auth,auth-int", nonce=abc==, algorithm=MD5""", "Bearer"))
        assertEquals(listOf("basic", "digest", "bearer"), c.map { it.scheme })
        assertEquals("a, \"b\"", c[0].realm)
        assertEquals("auth,auth-int", c[1].params["qop"])
        assertEquals("abc==", c[1].params["nonce"])
        assertEquals("digest", HttpAuth.pick(c)!!.scheme)
        assertEquals("basic", HttpAuth.pick(HttpAuth.parse(listOf("""Digest realm="x", algorithm=ODD""", "Basic realm=x")))!!.scheme)
        assertNull(HttpAuth.pick(HttpAuth.parse(listOf("Bearer", "", "=,\"")))) 
    }

    @Test fun popupOnlyForBasicAndDigest() {
        assertTrue(HttpAuth.offersPopup(mapOf("www-authenticate" to "Basic realm=\"x\"")))
        assertTrue(HttpAuth.offersPopup(mapOf("WWW-Authenticate" to "Digest realm=\"x\", nonce=\"1\"")))
        assertFalse(HttpAuth.offersPopup(mapOf("WWW-Authenticate" to "Bearer")))
        assertFalse(HttpAuth.offersPopup(mapOf("Content-Type" to "text/plain")))
        assertFalse(HttpAuth.offersPopup(null))
    }

    @Test fun basicAnswer() {
        val c = HttpAuth.parse(listOf("Basic realm=x")).single()
        assertEquals("Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==", HttpAuth.answer(c, Login("Aladdin", "open sesame"), "GET", "/", ""))
    }

    private val mufasa = "nonce=\"7ypf/xlj9XXwfDPEoM4URrv/xwf94BcCAzFZH4GiTo0v\", opaque=\"FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS\""

    @Test fun digestAnswersFromTheStandard() {
        // RFC 7616, section 3.9.1.
        val cnonce = "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ"
        for ((algorithm, want) in listOf(
            "MD5" to "8ca523f5e9506fed4657c9700eebdbec",
            "SHA-256" to "753927fa0e85d155564e2e272a28d1802ca10daf4496794697cf8db5856cb6c1",
        )) {
            val c = HttpAuth.parse(listOf("""Digest realm="http-auth@example.org", qop="auth, auth-int", algorithm=$algorithm, $mufasa""")).single()
            val answer = HttpAuth.answer(c, Login("Mufasa", "Circle of Life"), "GET", "/dir/index.html", cnonce)
            assertTrue(answer, answer.contains("response=\"$want\""))
            assertTrue(answer, answer.contains("qop=auth, nc=00000001, cnonce=\"$cnonce\""))
        }
    }

    @Test fun oldDigestWithoutQop() {
        // RFC 2069's example, with its corrected answer.
        val c = HttpAuth.parse(listOf("""Digest realm="testrealm@host.com", nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093"""")).single()
        val answer = HttpAuth.answer(c, Login("Mufasa", "CircleOfLife"), "GET", "/dir/index.html", "x")
        assertTrue(answer, answer.contains("response=\"1949323746fe6a43ef61f9606e7febea\""))
        assertFalse(answer.contains("cnonce"))
    }

    // ── several requests, one box ────────────────────────────────────

    private val api = LoginKey("192.0.2.10", LoginScope("192.0.2.10", 80, "API"))

    @Test fun requestsForTheSameLoginShareOneAnswer() {
        val q = LoginQueue<String>()
        assertNull(q.next())
        val otherRealm = LoginKey("192.0.2.10", LoginScope("192.0.2.10", 80, "Camera"))
        val otherPort = LoginKey("192.0.2.10", LoginScope("192.0.2.10", 81, "API"))
        val unsurePort = LoginKey("192.0.2.10", null)
        q.add(api, false, "status")
        q.add(otherRealm, false, "camera")
        q.add(api, false, "job")
        q.add(otherPort, false, "other")
        q.add(unsurePort, false, "unsure")
        assertEquals(api to false, q.next())
        // One that arrives while the box is up gets the same answer.
        q.add(api, true, "files")
        assertEquals(api to true, q.next())
        assertEquals(listOf("status", "job", "files"), q.answer(api))
        assertEquals(otherRealm to false, q.next())
        assertEquals(listOf("camera"), q.answer(otherRealm))
        assertEquals(listOf("other"), q.answer(otherPort))
        assertEquals(listOf("unsure"), q.clear())
        assertNull(q.next())
    }

    @Test fun cancelHoldsUntilTheNextPage() {
        val q = LoginQueue<String>()
        q.add(api, false, "status")
        q.add(api, false, "job")
        assertEquals(listOf("status", "job"), q.cancel(api))
        assertNull(q.next())
        // The page keeps asking in the background: refused without a box.
        assertTrue(q.isCancelled(api))
        assertEquals(Action.REFUSE, PopupRule.decide(firstTry = true, ready = false, cancelled = q.isCancelled(api)))
        assertFalse(q.isCancelled(api.copy(scope = null)))
        q.newPage()
        assertFalse(q.isCancelled(api))
    }

    @Test fun answeringAgainAfterAWrongLogin() {
        val q = LoginQueue<String>()
        q.add(api, false, "status")
        assertEquals(listOf("status"), q.answer(api))
        q.add(api, true, "status")
        assertEquals(api to true, q.next())
    }
}
