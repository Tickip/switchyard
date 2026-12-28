package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class EdgeGeometryTest {
    @Test fun systemCutoutAndKeyboardOverlapRatherThanAdd() {
        val bars = EdgeSides(0, 24, 0, 30)
        val cutout = EdgeSides(12, 42, 18, 0)
        assertEquals(EdgeSides(12, 42, 18, 30), EdgeGeometry.content(bars, cutout, EdgeSides.ZERO))
        assertEquals(EdgeSides(12, 42, 18, 300), EdgeGeometry.content(bars, cutout, EdgeSides(0, 0, 0, 300)))
        // IME transitions may report a smaller visible inset; do not shrink the safe area past the nav bar.
        assertEquals(EdgeSides(12, 42, 18, 30), EdgeGeometry.content(bars, cutout, EdgeSides(0, 0, 0, 10)))
    }

    @Test fun onlyRemainingGestureSpaceIsAddedToButtonTrack() {
        val safe = EdgeSides(10, 40, 24, 24)
        assertEquals(EdgeSides(12, 0, 0, 6), EdgeGeometry.gestureMargins(
            EdgeSides(22, 0, 18, 30), EdgeSides(0, 10, 0, 20), safe))
        assertEquals(EdgeSides.ZERO, EdgeGeometry.gestureMargins(
            EdgeSides(8, 12, 20, 20), EdgeSides.ZERO, safe))
    }

    @Test fun normalizedButtonPositionClampsToAsymmetricGestureSafeRange() {
        val track = EdgeGeometry.track(200, 8, 18, 2)
        assertEquals(26f, track.pixels(0f), 0f)
        assertEquals(190f, track.pixels(1f), 0f)
        assertEquals(108f, track.pixels(0.5f), 0f)
        assertEquals(0f, track.share(-100f), 0f)
        assertEquals(1f, track.share(500f), 0f)
        assertEquals(0.5f, track.share(108f), 0.0001f)
        assertEquals(190f, track.pixels(Float.NaN), 0f)
        val narrow = EdgeGeometry.track(10, 8, 15, 20)
        assertEquals(5f, narrow.pixels(0f), 0f)
        assertEquals(5f, narrow.pixels(1f), 0f)
        assertEquals(0f, EdgeGeometry.track(-20, 8, 0, 0).pixels(1f), 0f)
    }

    @Test fun unchangedLegacyMarginsMatchExistingButtonPlacement() {
        for (width in listOf(-2, 0, 10, 200, 1000)) {
            val track = EdgeGeometry.track(width, 8, 0, 0)
            for (fraction in listOf(0f, 0.5f, 1f, Float.NaN)) {
                assertEquals(ButtonPlace.toPixels(fraction, width, 8), track.pixels(fraction), 0.0001f)
            }
        }
    }

    @Test fun backConsumesExactlyOneForegroundActionInEstablishedOrder() {
        for (handled in 0..3) {
            val visited = mutableListOf<Int>()
            BackOrder.invoke(
                owned = true, imeVisible = false, hideIme = { fail("Unexpected IME") },
                healthyPage = { true },
                fullscreen = { visited += 0; handled == 0 },
                find = { visited += 1; handled == 1 },
                history = { visited += 2; handled == 2 },
                background = { visited += 3 },
            )
            assertEquals((0..handled).toList(), visited)
        }
    }

    @Test fun modalOrStaleActivityCannotHandleBackAndImeNeverNavigates() {
        assertTrue(BackOrder.owns(active = true, focused = true, rebinding = false, modal = false))
        assertFalse(BackOrder.owns(active = false, focused = true, rebinding = false, modal = false))
        assertFalse(BackOrder.owns(active = true, focused = false, rebinding = false, modal = false))
        assertFalse(BackOrder.owns(active = true, focused = true, rebinding = true, modal = false))
        assertFalse(BackOrder.owns(active = true, focused = true, rebinding = false, modal = true))
        var ime = 0
        BackOrder.invoke(false, true, { ime++ }, { fail("Fullscreen"); false },
            { fail("Covered page"); false }, { fail("Find"); false }, { fail("History"); false }, { fail("Background") })
        assertEquals(0, ime)
        BackOrder.invoke(true, true, { ime++ }, { fail("Fullscreen"); false },
            { fail("Covered page"); false }, { fail("Find"); false }, { fail("History"); false }, { fail("Background") })
        assertEquals(1, ime)
    }

    @Test fun nativeNoticeBackBackgroundsWithoutInvokingCoveredPage() {
        var backgrounded = 0
        BackOrder.invoke(true, false, { fail("IME") }, { false }, { false },
            { fail("Covered find"); false }, { fail("Covered history"); false }, { backgrounded++ })
        assertEquals(1, backgrounded)
    }

    @Test fun focusedPaneConsumesBackAfterImeButBeforeDetail() {
        val visited = mutableListOf<String>()
        fun invoke(owned: Boolean = true, ime: Boolean = false, full: Boolean = false, pane: Boolean = false) {
            BackOrder.invoke(owned, ime, { visited += "ime" },
                { visited += "fullscreen"; full },
                { visited += "healthy"; true },
                { visited += "find"; false },
                { visited += "history"; true },
                { fail("Unexpected background") },
                { visited += "pane"; pane })
        }
        invoke(owned = false, pane = true)
        assertTrue(visited.isEmpty())
        invoke(ime = true, pane = true)
        assertEquals(listOf("ime"), visited)
        visited.clear()
        invoke(full = true, pane = true)
        assertEquals(listOf("fullscreen"), visited)
        visited.clear()
        invoke(pane = true)
        assertEquals(listOf("fullscreen", "pane"), visited)
        visited.clear()
        // Mere visibility with no local engagement leaves ordinary detail Back intact.
        invoke()
        assertEquals(listOf("fullscreen", "pane", "healthy", "find", "history"), visited)
    }

}
