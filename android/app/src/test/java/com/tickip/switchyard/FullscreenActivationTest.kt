package com.tickip.switchyard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenActivationTest {
    private val page = "https://example.com/video"
    private val other = "https://example.com/other"

    @Test fun noInputOrHiddenPageCannotTakeOver() {
        val gate = FullscreenActivation()
        assertFalse(gate.consume(10, true, 1L, page))
        gate.onInput(100, 1L, page)
        assertFalse(gate.consume(110, false, 1L, page))
        assertFalse(gate.consume(120, true, 1L, page))
    }

    @Test fun recentInputAllowsOnlyOneRequest() {
        val gate = FullscreenActivation()
        gate.onInput(100, 1L, page)
        assertTrue(gate.consume(5_100, true, 1L, page))
        assertFalse(gate.consume(5_100, true, 1L, page))
        gate.onInput(5_200, 1L, page)
        assertFalse(gate.consume(10_201, true, 1L, page))
    }

    @Test fun replacingDocumentOrLeavingPageRevokesInput() {
        val gate = FullscreenActivation()
        gate.onInput(100, 1L, page)
        gate.clear()
        assertFalse(gate.consume(200, true, 1L, page))
        gate.onInput(500, 1L, page)
        assertFalse(gate.consume(499, true, 1L, page))
        gate.onInput(500, 1L, page)
        assertFalse(gate.consume(501, true, 2L, page))
    }

    @Test fun explicitConfirmationIsShortAndOneShotWithoutTouch() {
        val gate = FullscreenActivation()
        gate.confirmNext(100, 1L, page)
        assertTrue(gate.consume(20_100, true, 1L, page))
        assertFalse(gate.consume(20_100, true, 1L, page))
        gate.confirmNext(25_000, 1L, page)
        assertFalse(gate.consume(45_001, true, 1L, page))
    }

    @Test fun confirmationIsDocumentAndAddressBoundAndCannotBeReplayed() {
        val gate = FullscreenActivation()
        gate.confirmNext(100, 1L, page)
        assertFalse(gate.consume(110, true, 2L, page))
        assertFalse(gate.consume(111, true, 1L, page))
        gate.confirmNext(200, 1L, page)
        assertFalse(gate.consume(210, true, 1L, other))
        gate.confirmNext(300, 1L, page)
        assertFalse(gate.consume(310, false, 1L, page))
        assertFalse(gate.consume(311, true, 1L, page))
        gate.confirmNext(400, 1L, page)
        gate.clear()
        assertFalse(gate.consume(410, true, 1L, page))
    }

    @Test fun gestureCancellationDoesNotCreateOrDoubleSpendExplicitConfirmation() {
        val gate = FullscreenActivation()
        gate.onInput(100, 1L, page)
        gate.clearInput()
        assertFalse(gate.consume(110, true, 1L, page))
        gate.confirmNext(200, 1L, page)
        gate.onInput(210, 1L, page)
        gate.clearInput()
        assertTrue(gate.consume(220, true, 1L, page))
        assertFalse(gate.consume(221, true, 1L, page))
        gate.confirmNext(300, 1L, page)
        gate.onInput(310, 1L, page)
        assertTrue(gate.consume(320, true, 1L, page))
        assertFalse(gate.consume(321, true, 1L, page))
    }
}
