package com.nuvio.tv.ui.screens.player.autosync

import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoSyncSpeechAlignmentTest {
    @Test
    fun alignsLateAndEarlyCaptionsInSeparateAudioWindows() {
        val starts = listOf(0L, 400_000L)
        val reference = starts.flatMap(::dialogue)
        val windows = starts.map { window(it, reference) }
        for (error in listOf(3_500L, -2_400L)) {
            val captions = reference.map { it.copy(startTimeMs = it.startTimeMs + error, endTimeMs = it.endTimeMs + error) }
            val alignment = checkNotNull(AutoSyncSpeechAlignment.findOffset(windows, captions, requiredWindows = 2))
            assertEquals(-error.toDouble(), alignment.offsetMs, SPEECH_FRAME_MS.toDouble())
        }
    }

    @Test
    fun keepsOriginalTimingWhenSectionsDisagree() {
        val first = dialogue(0)
        val later = dialogue(400_000L)
        val captions = first.map { it.copy(startTimeMs = it.startTimeMs + 2_000, endTimeMs = it.endTimeMs + 2_000) } +
            later.map { it.copy(startTimeMs = it.startTimeMs + 5_000, endTimeMs = it.endTimeMs + 5_000) }
        val windows = listOf(window(0L, first), window(400_000L, later))
        assertNull(AutoSyncSpeechAlignment.findOffset(windows, captions, requiredWindows = 2))
    }

    @Test
    fun rejectsSilentAndAmbiguousAudio() {
        val captions = (0 until 25).map { index ->
            val start = index * 2_000L
            SubtitleSyncCue(start, start + 800L, "Repeated")
        }
        assertNull(AutoSyncSpeechAlignment.findOffset(listOf(AutoSyncSpeechWindow(0L, BooleanArray(1_700))), captions, 1))
        assertNull(AutoSyncSpeechAlignment.findOffset(listOf(window(0L, captions)), captions, 1))
    }

    private fun dialogue(offset: Long): List<SubtitleSyncCue> =
        listOf(3_200L to 4_240L, 7_640L to 10_060L, 10_580L to 11_420L, 15_400L to 16_080L,
            17_580L to 19_580L, 23_260L to 25_020L, 25_860L to 26_460L, 30_900L to 33_100L)
            .map { (start, end) -> SubtitleSyncCue(offset + start, offset + end, "Dialogue") }

    private fun window(start: Long, cues: List<SubtitleSyncCue>): AutoSyncSpeechWindow =
        AutoSyncSpeechWindow(start, BooleanArray(1_700) { frame ->
            val time = start + frame * SPEECH_FRAME_MS
            cues.any { time in it.startTimeMs until it.endTimeMs }
        })
}
