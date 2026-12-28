package com.tickip.switchyard

import com.tickip.switchyard.LoginRule.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    // ── recently used ────────────────────────────────────────────────

    @Test fun leastRecentlyUsedGoesFirst() {
        val r = RecentSites(3)
        assertEquals(emptyList<String>(), r.use("a") + r.use("b") + r.use("c"))
        assertEquals(emptyList<String>(), r.use("a"))
        assertEquals(listOf("b"), r.use("d"))
        assertEquals(listOf("d", "a", "c"), r.all)
        r.remove("a")
        assertEquals(emptyList<String>(), r.use("e"))
        assertEquals(listOf("d", "c"), r.trimTo(1))
        assertEquals(listOf("e"), r.all)
    }

    @Test fun memoryCandidatesAreOldestFirstAndDoNotRemoveProtectedOwners() {
        val protected = mutableSetOf("current", "background", "chooser", "print", "download", "auth", "notes")
        val recent = RecentSites(3) { it in protected }
        for (id in listOf("oldest", "background", "old", "chooser", "print", "download",
            "auth", "notes", "newer", "current")) recent.mark(id)
        assertEquals(listOf("oldest", "old"), recent.candidates(1))
        assertEquals(listOf("oldest", "old", "newer"), recent.candidates(0))
        // The plan does not remove entries; an owner can become protected
        // before the actual drop, and the caller rechecks it.
        protected += "oldest"
        assertTrue("oldest" in recent.all)
        assertEquals(listOf("old", "newer"), recent.candidates(0))
        recent.remove("old")
        assertEquals(listOf("newer"), recent.candidates(0))
    }

    @Test fun everyLiveOwnerIndependentlyPreventsMemoryEviction() {
        fun keep(flags: List<Boolean>) = MemoryRule.keepTab(
            current = flags[0], background = flags[1], foregroundNotes = flags[2],
            pendingInteraction = flags[3], chooser = flags[4], printing = flags[5],
            downloadsActive = flags[6], pendingSelection = flags[7],
        )
        assertFalse(keep(List(8) { false }))
        for (owner in 0..7) assertTrue("Owner $owner must stay", keep(List(8) { it == owner }))
    }

    @Test fun memoryNotices() {
        assertFalse(MemoryRule.shouldDrop(5, true))
        assertTrue(MemoryRule.shouldDrop(10, false))
        assertTrue(MemoryRule.shouldDrop(15, false))
        // Just leaving the app is no reason, unless the phone is short.
        assertFalse(MemoryRule.shouldDrop(20, false))
        assertFalse(MemoryRule.shouldDrop(40, false))
        assertTrue(MemoryRule.shouldDrop(40, true))
        assertTrue(MemoryRule.shouldDrop(80, false))
    }

    // ── login page ───────────────────────────────────────────────────

    private val main = "http://192.0.2.10:8080/"
    private val login = "http://192.0.2.10:8080/login"

    @Test fun opensTheLoginPageOnce() {
        assertEquals(Action.OPEN_LOGIN_PAGE, LoginRule.decide(main, login, popupLogin = false, alreadyOpened = false))
        assertEquals(Action.STILL_LOGGED_OUT, LoginRule.decide(main, login, popupLogin = false, alreadyOpened = true))
        assertEquals(Action.ASK_FOR_ADDRESS, LoginRule.decide(main, null, popupLogin = false, alreadyOpened = false))
        // The login page itself may answer 401 and still hold the form.
        assertEquals(Action.SHOW_PAGE, LoginRule.decide("$login?next=/", login, popupLogin = false, alreadyOpened = false))
        assertEquals(Action.POPUP_CANCELLED, LoginRule.decide(main, login, popupLogin = true, alreadyOpened = false))
    }

    @Test fun recognisesTheLoginPage() {
        assertTrue(LoginRule.isLoginPage("$login/?next=%2F#a", login))
        assertFalse(LoginRule.isLoginPage(main, login))
        assertFalse(LoginRule.isLoginPage("http://192.0.2.10/login", login))
        assertFalse(LoginRule.isLoginPage(main, null))
        assertTrue(LoginRule.isLoginPage("$main?page=login", "$main?page=login"))
        assertFalse(LoginRule.isLoginPage(main, "$main?page=login"))
    }

    @Test fun guardStopsCircles() {
        val g = LoginGuard()
        assertFalse(g.alreadyOpened(0))
        g.onOpened(1_000)
        assertTrue(g.alreadyOpened(1_000_000))
        // The login page loading proves nothing.
        g.onGoodPage(login, login)
        assertTrue(g.alreadyOpened(1_000_000))
        // Another page does, but not within seconds: that could still be a circle.
        g.onGoodPage("http://192.0.2.10:8080/home", login)
        assertTrue(g.alreadyOpened(5_000))
        assertFalse(g.alreadyOpened(20_000))
        g.onOpened(20_000)
        g.reset()
        assertFalse(g.alreadyOpened(20_001))
    }

    // ── ports ────────────────────────────────────────────────────────

    @Test fun portIsKnownOnlyWhenThereIsOne() {
        val p = PortsSeen()
        assertNull(p.portFor("192.0.2.10"))
        p.onRequest("http://192.0.2.10/", newPage = true)
        p.onRequest("http://192.0.2.10/a.js", newPage = false)
        p.onRequest("http://192.0.2.11:81/a.js", newPage = false)
        assertEquals(80, p.portFor("192.0.2.10"))
        assertEquals(81, p.portFor("192.0.2.11"))
        assertNull(p.portFor("192.0.2.12"))
        p.onRequest("http://192.0.2.10:8081/cam", newPage = false)
        assertNull(p.portFor("192.0.2.10"))
        // The page before still counts: its requests may be running.
        p.onRequest("http://192.0.2.10/b", newPage = true)
        assertNull(p.portFor("192.0.2.10"))
        p.onRequest("http://192.0.2.10/c", newPage = true)
        assertEquals(80, p.portFor("192.0.2.10"))
    }

    // ── the round button ─────────────────────────────────────────────

    @Test fun buttonPresetsAreReachableWithoutDragging() {
        val positions = ButtonPlace.presets
        assertEquals(9, positions.size)
        assertEquals(9, positions.toSet().size)
        assertEquals(0f to 0f, positions.first())
        assertEquals(0.5f to 0.5f, positions[4])
        assertEquals(1f to 1f, positions.last())
        positions.forEachIndexed { n, (x, y) ->
            assertEquals(n, ButtonPlace.presetIndex(x, y))
            assertTrue(ButtonPlace.toPixels(x, 200, 8) in 8f..192f)
            assertTrue(ButtonPlace.toPixels(y, 10, 8) in 0f..10f)
        }
        assertEquals(-1, ButtonPlace.presetIndex(0.75f, 0.2f))
        assertEquals(-1, ButtonPlace.presetIndex(Float.NaN, 0f))
    }

    @Test fun buttonStaysOnScreen() {
        assertEquals(8f, ButtonPlace.toPixels(0f, 1000, 8), 0.01f)
        assertEquals(992f, ButtonPlace.toPixels(1f, 1000, 8), 0.01f)
        assertEquals(992f, ButtonPlace.toPixels(7f, 1000, 8), 0.01f)
        assertEquals(500f, ButtonPlace.toPixels(0.5f, 1000, 8), 0.01f)
        assertEquals(992f, ButtonPlace.toPixels(Float.NaN, 1000, 8), 0.01f)
        assertEquals(5f, ButtonPlace.toPixels(1f, 10, 8), 0.01f)
        assertEquals(0f, ButtonPlace.toPixels(1f, -20, 8), 0.01f)
    }

    @Test fun buttonKeepsItsPlaceWhenTurned() {
        val share = ButtonPlace.toShare(746f, 1000, 8)
        assertEquals(746f, ButtonPlace.toPixels(share, 1000, 8), 0.01f)
        assertEquals(8f + 0.75f * 1984, ButtonPlace.toPixels(share, 2000, 8), 0.1f)
        assertEquals(0f, ButtonPlace.toShare(-300f, 1000, 8), 0f)
        assertEquals(1f, ButtonPlace.toShare(3000f, 1000, 8), 0f)
    }
}
