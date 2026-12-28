package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class DownloadCancellationTest {
    @Test fun cancellationRefusesEveryLaterCheckpointAndPublication() {
        val gate = DownloadCancellation()
        gate.checkpoint() // first hop already in flight
        gate.cancel() // before response/authentication/redirect or output commit
        assertTrue(gate.cancelled)
        repeat(3) {
            try {
                gate.checkpoint()
                fail("Cancelled work reached a new hop")
            } catch (_: DownloadCancelled) { }
        }
        assertFalse(gate.promote { fail("Cancelled pending output was published") })
    }

    @Test fun cancellationReturnsWhileProviderPromotionIsStalled() {
        val gate = DownloadCancellation()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelReturned = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val promoted = AtomicBoolean(false)
        val worker = thread {
            promoted.set(gate.promote {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                published.set(true)
            })
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val cancel = thread {
            gate.cancel()
            cancelReturned.countDown()
        }
        try {
            assertTrue("Cancel waited on the provider", cancelReturned.await(2, TimeUnit.SECONDS))
            assertTrue(gate.cancelled)
            assertFalse("Provider is still stalled", published.get())
            try {
                gate.checkpoint()
                fail("Cancellation did not suppress sharing")
            } catch (_: DownloadCancelled) { }
        } finally {
            release.countDown()
            worker.join(5_000)
            cancel.join(5_000)
        }
        assertFalse(worker.isAlive)
        assertFalse(cancel.isAlive)
        assertTrue(published.get())
        assertTrue(promoted.get())
        assertTrue(gate.cancelled) // completed output is not share permission
        assertFalse(gate.promote { fail("Promotion is single use") })
        try {
            gate.checkpoint()
            fail("Late cancellation did not suppress sharing")
        } catch (_: DownloadCancelled) { }
    }
}
