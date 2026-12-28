package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class DeferredNavigationTest {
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
