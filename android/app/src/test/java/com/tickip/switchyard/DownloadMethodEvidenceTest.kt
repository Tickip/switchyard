package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class DownloadMethodEvidenceTest {
    private val url = "https://example.com/file?test=fixture"
    private val finalUrl = "https://example.com/final"

    @Test fun exactObservedGetOnlyAndOneUse() {
        var now = 100L
        val evidence = DownloadMethodEvidence { now }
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
        val evidence = DownloadMethodEvidence { 0L }
        evidence.observe(url, "GET")
        assertNull(evidence.claim(url))
        evidence.expect(url, "GET")
        assertNull(evidence.claim(url))
        evidence.expect(url, "POST")
        evidence.observe(url, "POST")
        assertNull(evidence.claim(url))
    }

    @Test fun postSameAddressPoisonsPriorGetAndDuplicateIsAmbiguous() {
        val evidence = DownloadMethodEvidence { 0L }
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        evidence.observe(url, "POST")
        evidence.observe(url, "GET")
        assertNull(evidence.claim(url))
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        evidence.observe(url, "GET")
        assertNull(evidence.claim(url))
    }

    @Test fun redirectFinalUrlAndChangedDocumentCannotReuseObservation() {
        val evidence = DownloadMethodEvidence { 0L }
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        assertNull(evidence.claim(finalUrl))
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        evidence.pageStarted(finalUrl)
        assertNull(evidence.claim(url))
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        evidence.pageFinished(url)
        assertNull(evidence.claim(url))
    }

    @Test fun oldProofCannotSurviveNewAttemptOrTimeout() {
        var now = 0L
        val evidence = DownloadMethodEvidence { now }
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        val first = requireNotNull(evidence.claim(url))
        evidence.expect(url, "GET")
        evidence.observe(url, "GET")
        val next = requireNotNull(evidence.claim(url))
        assertFalse(evidence.current(first))
        now = DownloadMethodEvidence.TTL_MS
        assertFalse(evidence.current(next))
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
