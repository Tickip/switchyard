package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class AddressReviewGuardTest {
    private val oldOrigin = "http://[0:0:0:0:0:0:0:1]:80"
    private val newOrigin = "http://[::1]:80"
    private val id = "old"

    @Test fun uncertainCommitAndRollbackBlocksBothSnapshotsForProcessLifetime() {
        val guard = AddressReviewGuard()
        assertTrue(guard.begin(id, setOf(oldOrigin, newOrigin)))
        // Even the in-progress memory write cannot expose an active candidate.
        assertTrue(guard.blocks(id))
        assertTrue(guard.blocksOrigin(oldOrigin))
        assertTrue(guard.blocksOrigin(newOrigin))
        val result = ResetWrite.persist(
            protect = { true },
            rotate = { false }, // e.g. commit failed after in-process memory changed
            rollback = { false },
            unprotect = { error("must not release original storage after uncertain rollback") },
        )
        assertEquals(ResetWrite.Result.UNCERTAIN, result)
        guard.finish(id, result)
        assertTrue(guard.uncertain)
        assertTrue(guard.blocks(id))
        assertTrue(guard.blocksOrigin(oldOrigin))
        assertTrue(guard.blocksOrigin(newOrigin))
        assertFalse(guard.blocks("other"))
        assertFalse(guard.begin(id, setOf(newOrigin)))
        assertFalse(guard.begin("other", setOf(newOrigin)))
        guard.finish(id, ResetWrite.Result.ROTATED) // stale completion cannot lift uncertainty
        assertTrue(guard.blocks(id))
        assertFalse(AddressReviewGuard().blocks(id)) // restart has fresh process state
    }

    @Test fun confirmedSuccessOrConfirmedRollbackReleasesPendingHold() {
        for (result in listOf(ResetWrite.Result.FAILED, ResetWrite.Result.ROTATED, ResetWrite.Result.ROTATED_PROTECTED)) {
            val guard = AddressReviewGuard()
            assertTrue(guard.begin(id, setOf(oldOrigin, newOrigin)))
            guard.finish(id, result)
            assertFalse(guard.uncertain)
            assertFalse(guard.blocks(id))
            assertFalse(guard.blocksOrigin(oldOrigin))
            assertFalse(guard.blocksOrigin(newOrigin))
        }
    }
}
