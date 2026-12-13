package com.nuvio.tv.core.image

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkRefreshQueueTest {
    @Test
    fun `blocked refreshes cap active and pending work and overflow can retry`() {
        val queue = ArtworkRefreshQueue()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val firstEight = CountDownLatch(8)
        val ninth = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(64)
        val refresh = {
            val count = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, count) }
            firstEight.countDown()
            if (count > 8) ninth.countDown()
            try {
                release.await()
            } finally {
                active.decrementAndGet()
                finished.countDown()
            }
        }

        try {
            repeat(8) { assertTrue(queue.schedule("poster-$it", refresh)) }
            assertTrue(firstEight.await(5, TimeUnit.SECONDS))
            assertFalse("In-flight duplicate", queue.schedule("poster-0", refresh))
            assertTrue(queue.schedule("poster-8", refresh))
            assertFalse("Queued duplicate", queue.schedule("poster-8", refresh))
            for (i in 9 until 64) assertTrue(queue.schedule("poster-$i", refresh))
            assertFalse("Overflow should defer until another read", queue.schedule("overflow", refresh))
            assertFalse("More than eight refreshes ran at once", ninth.await(200, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
        }
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertEquals(8, peak.get())
        val retried = CountDownLatch(1)
        assertTrue(queue.schedule("overflow", retried::countDown))
        assertTrue(retried.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `same poster becomes eligible at ten minutes`() {
        val clock = CompletionClock()
        val queue = ArtworkRefreshQueue(clock::now)
        assertTrue(queue.schedule("poster") {})
        clock.awaitCompletion()
        clock.time.set(599_999)
        assertFalse(queue.schedule("poster") {})
        clock.time.set(600_000)
        assertTrue(queue.schedule("poster") {})
        clock.awaitCompletion()
    }

    @Test
    fun `completed history evicts oldest beyond 1024 even within the cooldown`() {
        val clock = CompletionClock()
        val queue = ArtworkRefreshQueue(clock::now)
        repeat(1024) {
            assertTrue(queue.schedule("poster-$it") {})
            clock.awaitCompletion()
        }
        assertFalse(queue.schedule("poster-0") {})
        assertTrue(queue.schedule("poster-1024") {})
        clock.awaitCompletion()
        assertFalse(queue.schedule("poster-1") {})
        assertFalse(queue.schedule("poster-1024") {})
        assertTrue(queue.schedule("poster-0") {})
        clock.awaitCompletion()
    }

    // Completion reads the clock under the queue lock. Await it before changing test time.
    private class CompletionClock {
        val time = AtomicLong()
        private val schedulingThread = Thread.currentThread()
        private val completions = Semaphore(0)

        fun now(): Long = time.get().also {
            if (Thread.currentThread() !== schedulingThread) completions.release()
        }

        fun awaitCompletion() {
            assertTrue(completions.tryAcquire(5, TimeUnit.SECONDS))
        }
    }
}
