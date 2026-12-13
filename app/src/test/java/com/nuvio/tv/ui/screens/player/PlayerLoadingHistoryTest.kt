package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class PlayerLoadingHistoryTest {
    private val history = PlayerLoadingHistory()

    private fun stage(phase: String, at: Long, message: String? = null, restart: Boolean = false) {
        history.record(phase, message, .5f, null, at, 1_000L + at, 3L, "Media3", "example.invalid", restart)
    }

    @Test fun oneSnapshotKeepsElapsedTimeAndPhaseHistoryTogetherAcrossRestarts() {
        stage("open", 0, restart = true)
        stage("open", 10)
        stage("decode", 20, "working")
        val previous = history.snapshot(25)
        assertEquals(listOf("open", "decode"), previous.events.map { it.phase })
        assertEquals(25L, previous.elapsedMs)
        assertEquals(5L, previous.phaseElapsedMs)
        assertEquals("working", previous.message)
        assertTrue(previous.rawLines.last().contains("seq=2"))
        stage("open", 30, restart = true)
        val next = history.snapshot(35)
        assertEquals(5L, next.elapsedMs)
        assertEquals(1, next.events.size)
        assertTrue(next.rawLines.single().contains("seq=1"))
        assertEquals(2, previous.events.size)
    }

    @Test fun bothHistoryBuffersAreBoundedAndRedactSourceLocations() {
        repeat(125) { index -> stage("load", index.toLong(), "attempt $index https://example.invalid/private/location") }
        val report = history.snapshot(130)
        assertEquals(80, report.events.size)
        assertEquals(120, report.rawLines.size)
        assertTrue(report.rawLines.none { "/private/location" in it })
        assertTrue(report.events.none { "/private/location" in it.message.orEmpty() })
    }
}
