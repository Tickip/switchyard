package com.tickip.switchyard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenActivationTest {
    @Test fun noInputOrHiddenPageCannotTakeOver() {
        val gate = FullscreenActivation()
        assertFalse(gate.consume(10, eligible = true))
        gate.onInput(100)
        assertFalse(gate.consume(110, eligible = false))
        // A rejected hidden request cannot be replayed after switching back.
        assertFalse(gate.consume(120, eligible = true))
    }

    @Test fun recentInputAllowsOnlyOneRequest() {
        val gate = FullscreenActivation()
        gate.onInput(100)
        assertTrue(gate.consume(5_100, eligible = true))
        assertFalse(gate.consume(5_100, eligible = true))
        gate.onInput(5_200)
        assertFalse(gate.consume(10_201, eligible = true))
    }

    @Test fun replacingDocumentOrLeavingPageRevokesInput() {
        val gate = FullscreenActivation()
        gate.onInput(100)
        gate.clear()
        assertFalse(gate.consume(200, eligible = true))
        gate.onInput(500)
        assertFalse(gate.consume(499, eligible = true))
    }
}
