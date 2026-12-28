package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class CorrectionCredentialsTest {
    private val destination = requireNotNull(Address.parse("https://[::1]:80/"))
    private val oldId = "entry-a"

    @Test fun staleDestinationKeysAreMatchedWithoutTouchingAnotherEntryOrPort() {
        val feedKeys = listOf("alerts|entry-a|http://[0:0:0:0:0:0:0:1]:80",
            "alerts|entry-a|https://[::1]:80", // orphan from a previous identity
            "alerts|entry-b|https://[::1]:80", "alerts|entry-aa|https://[::1]:80")
        assertEquals(feedKeys.take(2), feedKeys.filter { CorrectionCredentials.feedMatches(it, oldId) })
        assertFalse(CorrectionCredentials.feedMatches(feedKeys[0], "entry-a|ambiguous"))
        val logins = listOf(LoginScope("[::1]", 80, "old realm"), LoginScope("[::1]", 80, "other realm"),
            LoginScope("[::1]", 81, "other port"), LoginScope("[::2]", 80, "other host"))
        assertEquals(logins.take(2), logins.filter { CorrectionCredentials.loginMatches(it.encode(), destination) })
    }

    @Test fun reviewedCorrectionDoesNotSelectGlobalOrUnrelatedCleanup() {
        val old = Site(oldId, "Alias", "http://[0:0:0:0:0:0:0:1]/", storage = "old-profile")
        val corrected = old.copy(url = "http://[::1]/", storage = "fresh-profile")
        val unrelated = Site("other", "Other", "https://example.invalid/", storage = "other-profile")
        val plan = PostCorrectionCleanup.plan(old, listOf(corrected, unrelated))
        assertFalse("Must not select generic LoginStore.forget, profile sweep or FeedKeys.keepOnly", plan.normalMaintenance)
        assertEquals("old-profile", plan.retireProfile)
        val stillShared = old.copy(id = "legacy-shared")
        val shared = PostCorrectionCleanup.plan(old, listOf(corrected, stillShared, unrelated))
        assertFalse(shared.normalMaintenance)
        assertNull("Never retire another entry's profile", shared.retireProfile)
        // Normal edits/deletes/imports retain their existing generic maintenance.
        assertEquals(PostCorrectionCleanup(true, null), PostCorrectionCleanup.plan(null, listOf(unrelated)))
    }

    private class FakeErase(val clearOkay: Boolean = true, val restoreOkay: Boolean = true) : CorrectionErase {
        var cleared = false
        var memoryCleared = false
        var restored = false
        override fun clear(): Boolean { cleared = true; return clearOkay }
        override fun restore(): Boolean { restored = true; if (restoreOkay) cleared = false; return restoreOkay }
        override fun clearMemory() { memoryCleared = true }
    }

    @Test fun bothScopedErasuresMustSucceedBeforeMemoryOrIdentityCanBePublished() {
        val feed = FakeErase()
        val login = FakeErase()
        val erases = CorrectionErases(listOf(feed, login))
        assertEquals(CorrectionErases.Result.CLEARED, erases.clear())
        assertTrue(feed.cleared && login.cleared)
        assertTrue(feed.memoryCleared && login.memoryCleared)
        // Confirmed list rollback restores encrypted values at their original keys.
        assertTrue(erases.restore())
        assertFalse(feed.cleared || login.cleared)
    }

    @Test fun failedSecondClearRollsBackFirstAndNeverClearsMemory() {
        val feed = FakeErase()
        val login = FakeErase(clearOkay = false)
        assertEquals(CorrectionErases.Result.FAILED, CorrectionErases(listOf(feed, login)).clear())
        assertTrue(feed.restored && login.restored)
        assertFalse(feed.cleared || login.cleared)
        assertFalse(feed.memoryCleared || login.memoryCleared)
    }

    @Test fun failedRollbackRemainsUncertainAndCannotPublishNewIdentity() {
        val feed = FakeErase(restoreOkay = false)
        val login = FakeErase(clearOkay = false)
        assertEquals(CorrectionErases.Result.UNCERTAIN, CorrectionErases(listOf(feed, login)).clear())
        assertTrue(feed.restored && login.restored)
        assertTrue(feed.cleared)
        assertFalse(feed.memoryCleared || login.memoryCleared)
    }
}
