package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class DeferredNavigationTest {
    @Test fun pendingProtectsOnlyTheCurrentRefreshUntilConsumedOrCancelled() {
        val fresh = DeferredNavigation()
        assertFalse(fresh.pending)
        assertFalse(fresh.take(0))
        val old = fresh.begin()
        assertTrue(fresh.pending)
        val current = fresh.begin()
        assertFalse(fresh.take(old))
        assertTrue(fresh.pending)
        assertTrue(fresh.take(current))
        assertFalse(fresh.pending)
        assertFalse(fresh.take(current))
        val cancelled = fresh.begin()
        assertTrue(fresh.pending)
        fresh.cancel()
        assertFalse(fresh.pending)
        assertFalse(fresh.take(cancelled))
    }

    @Test fun callbackAndTimeoutCanActOnlyOnce() {
        val fresh = DeferredNavigation()
        val ticket = fresh.begin()
        assertTrue(fresh.take(ticket))
        assertFalse(fresh.take(ticket))
    }

    @Test fun explicitNavigationOrNewRefreshInvalidatesOldCallbackAndTimeout() {
        val fresh = DeferredNavigation()
        val first = fresh.begin()
        fresh.cancel()
        assertFalse(fresh.take(first))
        val second = fresh.begin()
        val third = fresh.begin()
        assertFalse(fresh.take(second))
        assertTrue(fresh.take(third))
        assertFalse(fresh.take(third))
    }
}
