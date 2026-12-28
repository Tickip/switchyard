package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class DownloadMethodEvidenceTest {
    private val url = "https://example.com/file?test=fixture"
    private val finalUrl = "https://example.com/final"

    @Test fun pendingRequestProtectsIdleTabUntilProofConsumedOrExpired() {
        var now = 0L
        val evidence = DownloadMethodEvidence { now }
        assertFalse(evidence.hasPending())
        evidence.expect(url, "GET")
        assertTrue(evidence.hasPending())
        evidence.observe(url, "GET")
        val proof = requireNotNull(evidence.claim(url))
        assertTrue(evidence.hasPending())
        assertTrue(evidence.take(proof))
        assertFalse(evidence.hasPending())
        evidence.expect(finalUrl, "GET")
        assertTrue(evidence.hasPending())
        now = DownloadMethodEvidence.TTL_MS
        assertFalse(evidence.hasPending())
    }

    @Test fun exactObservedGetOnlyAndOneUse() {
        val evidence = DownloadMethodEvidence { 100L }
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        evidence.pageStarted(url)
        evidence.pageFinished("https://example.com/earlier")
        val proof = requireNotNull(evidence.claim(url))
        assertTrue(evidence.current(proof))
        assertFalse(evidence.current(ObservedHttpGet(url)))
        assertTrue(evidence.take(proof))
        assertFalse(evidence.take(proof))
        assertNull(evidence.claim(url))
    }

    @Test fun missingExpectedOrObservedRequestCannotProveGet() {
        val observedOnly = DownloadMethodEvidence { 0L }
        observedOnly.observe(url, "GET")
        assertNull(observedOnly.claim(url))
        observedOnly.expect(url, "GET")
        observedOnly.observe(url, "GET")
        assertNull("Unknown older observation cannot be reused", observedOnly.claim(url))
        val expectedOnly = DownloadMethodEvidence { 0L }
        expectedOnly.expect(url, "GET")
        assertNull(expectedOnly.claim(url))
        val post = DownloadMethodEvidence { 0L }
        post.expect(url, "POST")
        post.observe(url, "POST")
        assertNull(post.claim(url))
    }

    @Test fun oldUnmatchedPostDisablesFreshGetEvenAfterExpiryAndDifferentUrl() {
        var now = 0L
        val evidence = DownloadMethodEvidence { now }
        evidence.observe(url, "POST") // Form POST need not call shouldOverrideUrlLoading.
        now = DownloadMethodEvidence.TTL_MS + 1
        evidence.invalidate()
        evidence.expire()
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        assertNull("Delayed old POST callback cannot borrow fresh GET", evidence.claim(url))
        evidence.expect(finalUrl, "GET")
        evidence.observe(finalUrl, "GET")
        assertNull("An unobserved POST redirect could target a different URL", evidence.claim(finalUrl))
    }

    @Test fun postSameAddressPoisonsPriorGetAndDuplicateIsAmbiguous() {
        val mixed = DownloadMethodEvidence { 0L }
        mixed.expect(url, "GET")
        mixed.observe(url, "GET")
        mixed.observe(url, "POST")
        mixed.observe(url, "GET")
        assertNull(mixed.claim(url))
        val duplicate = DownloadMethodEvidence { 0L }
        duplicate.expect(url, "GET")
        duplicate.observe(url, "GET")
        duplicate.observe(url, "GET")
        assertNull(duplicate.claim(url))
    }

    @Test fun redirectFinalUrlAndChangedDocumentCannotReuseObservation() {
        val redirect = DownloadMethodEvidence { 0L }
        redirect.expect(url, "GET")
        redirect.observe(url, "GET")
        redirect.reject(finalUrl, "GET")
        assertNull(redirect.claim(finalUrl))
        redirect.expect(finalUrl, "GET")
        redirect.observe(finalUrl, "GET")
        assertNull("Prior redirect target remains ambiguous", redirect.claim(finalUrl))
        val changed = DownloadMethodEvidence { 0L }
        changed.expect(url, "GET")
        changed.observe(url, "GET")
        changed.pageStarted(finalUrl)
        assertNull(changed.claim(url))
        val committed = DownloadMethodEvidence { 0L }
        committed.expect(url, "GET")
        committed.observe(url, "GET")
        committed.pageFinished(url)
        assertNull(committed.claim(url))
    }

    @Test fun repeatedSameUrlNeverRehabilitatesOldEvidence() {
        var now = 0L
        val first = DownloadMethodEvidence { now }
        first.expect(url, "GET")
        first.observe(url, "GET")
        val proof = requireNotNull(first.claim(url))
        assertTrue(first.take(proof))
        now = DownloadMethodEvidence.TTL_MS * 2
        first.expire()
        first.invalidate()
        first.expect(url, "GET")
        first.observe(url, "GET")
        assertNull(first.claim(url))
        val abandoned = DownloadMethodEvidence { now }
        abandoned.expect(url, "GET")
        abandoned.invalidate()
        abandoned.expect(url, "GET")
        abandoned.observe(url, "GET")
        assertNull("A superseded expectation may still have a delayed observation", abandoned.claim(url))
    }

    @Test fun oldProofCannotSurviveDifferentAttemptOrTimeout() {
        var now = 0L
        val evidence = DownloadMethodEvidence { now }
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        val first = requireNotNull(evidence.claim(url))
        evidence.expect(finalUrl, "GET")
        evidence.observe(finalUrl, "GET")
        val next = requireNotNull(evidence.claim(finalUrl))
        assertFalse(evidence.current(first))
        now = DownloadMethodEvidence.TTL_MS
        assertFalse(evidence.current(next))
        assertNull(evidence.claim(finalUrl))
    }

    @Test fun subframeOrResourceCanNeverProveMainFrameAndPoisonsSameUrl() {
        val before = DownloadMethodEvidence { 0L }
        before.observe(url, "GET", mainFrame = false)
        before.expect(url, "GET")
        before.observe(url, "GET")
        assertNull(before.claim(url))
        val during = DownloadMethodEvidence { 0L }
        during.expect(url, "GET")
        during.observe(url, "GET", mainFrame = false)
        during.observe(url, "GET")
        assertNull(during.claim(url))
        val after = DownloadMethodEvidence { 0L }
        after.expect(url, "GET")
        after.observe(url, "GET")
        val proof = requireNotNull(after.claim(url))
        after.observe(url, "GET", mainFrame = false)
        assertFalse(after.current(proof))
    }

    @Test fun unrelatedResourceIsRememberedAndNonGetAnywhereDisablesReplay() {
        val evidence = DownloadMethodEvidence { 0L }
        evidence.expect(url, "GET")
        evidence.observe(finalUrl, "GET", mainFrame = false)
        evidence.observe(url, "GET")
        assertTrue(evidence.take(requireNotNull(evidence.claim(url))))
        evidence.expect(finalUrl, "GET")
        evidence.observe(finalUrl, "GET")
        assertNull(evidence.claim(finalUrl))
        val posted = DownloadMethodEvidence { 0L }
        posted.observe(finalUrl, "POST", mainFrame = false)
        posted.expect(url, "GET")
        posted.observe(url, "GET")
        assertNull(posted.claim(url))
        val redirected = DownloadMethodEvidence { 0L }
        redirected.reject(url, "GET", mainFrame = false)
        redirected.expect(url, "GET")
        redirected.observe(url, "GET")
        assertNull(redirected.claim(url))
    }

    @Test fun boundedHistoryNeverEvictsAmbiguityToRegainPermission() {
        val evidence = DownloadMethodEvidence { 0L }
        repeat(DownloadMethodEvidence.MAX_HISTORY + 1) {
            evidence.observe("https://example.com/old/$it", "GET", mainFrame = false)
        }
        evidence.invalidate()
        evidence.expire()
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        assertNull(evidence.claim(url))
    }

    @Test fun noHostAliasFragmentOrCallbackNormalization() {
        val evidence = DownloadMethodEvidence { 0L }
        evidence.expect(url, "GET")
        evidence.observe("https://EXAMPLE.com/file?test=fixture", "GET")
        assertNull(evidence.claim(url))
        evidence.expect(url + "#saved", "GET")
        evidence.observe(url, "GET")
        assertNull(evidence.claim(url))
    }
}
