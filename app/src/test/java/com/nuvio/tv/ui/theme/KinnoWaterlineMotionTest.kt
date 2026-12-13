package com.nuvio.tv.ui.theme

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KinnoWaterlineMotionTest {
    private val first = WaterlineBounds(6f, 6f, 92f, 36f)
    private val middle = WaterlineBounds(112f, 6f, 116f, 36f)
    private val last = WaterlineBounds(500f, 6f, 100f, 36f)

    @Test fun initialLayoutAndReducedMotionNeverRunAnIdleClock() {
        val motion = KinnoWaterlineMotion()
        assertFalse(motion.setTarget(first, 620f))
        assertFalse(motion.step(1f / 60f))
        assertTrue(motion.setTarget(last, 620f))
        repeat(7) { motion.step(1f / 60f) }
        assertFalse(motion.setTarget(middle, 620f, animate = false))
        val frame = motion.frame()
        assertEquals(middle, frame.targetBounds)
        assertTrue(frame.blobs.all { abs(it.centerX - middle.centerX) < 0.001f && it.scaleY == 1f })
        assertTrue(frame.ripples.isEmpty())
    }

    @Test fun AdjacentSelectionStretchesThenSettlesExactlyWithoutChangingTargetLayout() {
        val motion = KinnoWaterlineMotion()
        motion.setTarget(first, 620f)
        motion.setTarget(middle, 620f)
        repeat(4) { motion.step(1f / 60f) }
        val moving = motion.frame()
        assertEquals(middle, moving.targetBounds)
        assertTrue(abs(moving.blobs[0].centerX - moving.blobs[1].centerX) > 2f)
        assertTrue(moving.blobs[0].scaleY < 1f)
        settle(motion)
        assertTrue(motion.frame().blobs.all { abs(it.centerX - middle.centerX) < 0.001f })
        assertFalse(motion.step(1f))
    }

    @Test fun LongJumpCreatesBoundedDropsAndRippleThenReleasesAllTransientWork() {
        val motion = KinnoWaterlineMotion()
        motion.setTarget(first, 620f)
        motion.setTarget(last, 620f)
        var sawDrops = false
        var sawRipple = false
        repeat(600) {
            motion.step(1f / 60f)
            val frame = motion.frame()
            sawDrops = sawDrops || frame.blobs.size > 2
            sawRipple = sawRipple || frame.ripples.isNotEmpty()
            assertTrue(frame.blobs.size <= 6)
            assertTrue(frame.ripples.size <= 6)
            assertTrue(frame.blobs.all { it.centerX.isFinite() && it.centerY.isFinite() && it.radius > 0f })
        }
        assertTrue(sawDrops)
        assertTrue(sawRipple)
        assertFalse(motion.isRunning)
        assertEquals(2, motion.frame().blobs.size)
    }

    @Test fun RapidReversalKeepsPositionContinuousAndLastSelectionWins() {
        val motion = KinnoWaterlineMotion()
        motion.setTarget(first, 620f)
        motion.setTarget(last, 620f)
        repeat(6) { motion.step(1f / 60f) }
        val before = motion.frame().blobs.take(2).map { it.centerX }.sorted()
        motion.setTarget(first, 620f)
        val after = motion.frame().blobs.take(2).map { it.centerX }.sorted()
        assertEquals(before, after)
        repeat(4) { motion.step(1f / 60f) }
        motion.setTarget(middle, 620f)
        settle(motion)
        assertEquals(middle, motion.frame().targetBounds)
        assertTrue(motion.frame().blobs.all { abs(it.centerX - middle.centerX) < 0.001f })
    }

    @Test fun LandingWaveExpiresWithoutIdleFramesAndReducedMotionCancelsAnActiveWave() {
        val motion = KinnoWaterlineMotion()
        motion.setTarget(first, 620f)
        motion.setTarget(middle, 620f)
        var framesToLanding = 0
        while (motion.frame().ripples.isEmpty() && framesToLanding < 300) {
            motion.step(1f / 60f)
            framesToLanding++
        }
        assertTrue("Selection must produce a landing wave", motion.frame().ripples.isNotEmpty())
        var rippleFrames = 0
        while (motion.isRunning && rippleFrames < 150) {
            assertTrue(motion.frame().ripples.all { it.age < 2.4f })
            motion.step(1f / 60f)
            rippleFrames++
        }
        assertTrue("Landing work must finish within the existing 2.4-second lifetime", rippleFrames <= 144)
        assertFalse(motion.isRunning)
        val idle = motion.frame()
        repeat(180) { assertFalse(motion.step(1f / 60f)) }
        assertEquals("No time or geometry may change at idle", idle, motion.frame())

        motion.setTarget(first, 620f)
        framesToLanding = 0
        while (motion.frame().ripples.isEmpty() && framesToLanding < 300) {
            motion.step(1f / 60f)
            framesToLanding++
        }
        assertTrue(motion.frame().ripples.isNotEmpty())
        motion.setTarget(first, 620f, animate = false)
        assertFalse(motion.isRunning)
        assertTrue("Reduced motion must remove an in-flight landing wave", motion.frame().ripples.isEmpty())
    }

    @Test fun HiddenResumeAndInvalidMeasurementsCannotExplodeTheSpring() {
        val motion = KinnoWaterlineMotion()
        motion.setTarget(first, 620f)
        motion.setTarget(last, 620f)
        motion.step(120f)
        assertTrue(motion.frame().blobs.all { it.centerX in 0f..620f && it.scaleY in 0.55f..1.25f })
        val before = motion.frame()
        motion.setTarget(WaterlineBounds(Float.NaN, 0f, 0f, 0f), 0f)
        motion.step(Float.NaN)
        assertEquals(before, motion.frame())
        motion.snap()
        assertFalse(motion.isRunning)
        assertTrue(motion.frame().ripples.isEmpty())
    }

    @Test fun RepeatedMeasurementDoesNotRestartTailDelayOrPreventSettling() {
        val motion = KinnoWaterlineMotion()
        motion.setTarget(first, 620f)
        motion.setTarget(middle, 620f)
        repeat(600) {
            motion.setTarget(middle, 620f)
            motion.step(1f / 60f)
        }
        assertFalse(motion.isRunning)
        assertTrue(motion.frame().blobs.all { abs(it.centerX - middle.centerX) < 0.001f })
    }

    private fun settle(motion: KinnoWaterlineMotion) {
        repeat(600) { motion.step(1f / 60f) }
        assertFalse(motion.isRunning)
    }
}
