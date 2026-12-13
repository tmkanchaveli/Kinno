package com.nuvio.tv.ui.screens.player

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPlaybackTimelineTest {
    @Test
    fun durationAndPositionCallbacksPreserveEachOtherAndTheNativeLiveWindow() {
        val timeline = PlayerPlaybackTimeline("movie", { 0L }) {}
        timeline.publish(100, 1_000, 700, playerReportsLive = true, isPlaying = false, seekableLiveEdgeMs = 950)
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(100) { index ->
                val target = 101L + index
                val duration = 1_001L + index
                val seek = executor.submit {
                    barrier.await(5, TimeUnit.SECONDS)
                    timeline.setPosition(target)
                }
                val callback = executor.submit {
                    barrier.await(5, TimeUnit.SECONDS)
                    timeline.setDuration(duration)
                }
                seek.get(5, TimeUnit.SECONDS)
                callback.get(5, TimeUnit.SECONDS)
                assertEquals(PlaybackTimelineState(target, duration, 700, true, 0, 950), timeline.state.value)
            }
        } finally {
            executor.shutdownNow()
        }
        timeline.setPosition(-10)
        timeline.setDuration(-20)
        assertEquals(PlaybackTimelineState(0, 0, 700, true, 0, 950), timeline.state.value)
    }

    @Test
    fun liveWatchTimeCountsPlaybackAcrossTransientReportsAndDropsTheWindowOnReset() {
        var now = 100L
        val transitions = mutableListOf<Boolean>()
        val timeline = PlayerPlaybackTimeline("movie", { now }) { transitions.add(it) }
        timeline.publish(20, 100, 80, true, true, 90)
        now = 600
        timeline.publish(30, 110, 90, false, false)
        assertEquals(500L, timeline.state.value.watchedDurationMs)
        assertTrue(timeline.state.value.isLive)
        assertFalse(timeline.state.value.canSeek)
        now = 1_500
        timeline.publish(30, 110, 90, false, true)
        now = 1_800
        timeline.publish(40, 120, 110, false, true, 105)
        assertEquals(800L, timeline.state.value.watchedDurationMs)
        timeline.reset()
        assertEquals(PlaybackTimelineState(), timeline.state.value)
        assertEquals(listOf(true, false), transitions)
    }

    @Test
    fun channelIdentitySurvivesResetWithoutAccumulatingWatchTimeFromThePreviousStream() {
        var now = 0L
        val timeline = PlayerPlaybackTimeline("channel", { now }) {}
        timeline.publish(0, 0, 0, false, true)
        now = 8_000
        timeline.publish(10, 10, 10, false, true)
        assertEquals(8_000L, timeline.state.value.watchedDurationMs)
        timeline.reset()
        assertEquals(PlaybackTimelineState(isLive = true), timeline.state.value)
        now = 10_000
        timeline.publish(0, 0, 0, false, true)
        assertEquals(0L, timeline.state.value.watchedDurationMs)
    }

    @Test
    fun mpvDurationGrowthRequiresConfirmedSamplesFromTheSameSource() {
        val timeline = PlayerPlaybackTimeline("movie", { 0L }) {}
        fun sample(key: String, duration: Long, confirmed: Boolean = true) {
            timeline.publishMpv(key, confirmed, 0, duration, 0, playerReportsLive = false, isPlaying = true)
        }
        sample("previous", 1_000)
        sample("next", 100_000, confirmed = false)
        sample("next", 80_000)
        assertFalse(timeline.state.value.isLive)
        sample("next", 95_000)
        assertTrue(timeline.state.value.isLive)
        timeline.reset()
        sample("next", 130_000)
        assertFalse(timeline.state.value.isLive)
    }
}
