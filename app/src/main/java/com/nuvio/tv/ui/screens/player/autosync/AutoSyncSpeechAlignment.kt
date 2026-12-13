package com.nuvio.tv.ui.screens.player.autosync

import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import kotlin.math.abs
import kotlin.math.sqrt

internal const val SPEECH_FRAME_MS = 20L

internal data class AutoSyncSpeechWindow(val startMs: Long, val frames: BooleanArray)

/**
 * FFsubsync-style activity alignment: compare where a subtitle is shown with where the decoded
 * audio contains speech. Use a normalized correlation so long captions and silence cannot win
 * merely by covering most of the window.
 */
internal object AutoSyncSpeechAlignment {
    private const val MAX_OFFSET_MS = 12_000L
    private const val DISTINCT_PEAK_MS = 640L
    private const val MIN_CORRELATION = 0.45
    private const val MIN_PEAK_MARGIN = 0.07
    private const val MAX_WINDOW_DISAGREEMENT_MS = 300.0
    private const val ONSET_TOLERANCE_FRAMES = 18
    private const val MAX_SPEECH_GAP_FRAMES = 15
    private const val MIN_SPEECH_RUN_FRAMES = 8
    private const val WINDOW_EDGE_FRAMES = 10

    fun findOffset(
        windows: List<AutoSyncSpeechWindow>,
        target: List<SubtitleSyncCue>,
        requiredWindows: Int,
        checkActive: () -> Unit = {},
    ): AutoSyncDelayOnlyAlignment? {
        if (requiredWindows <= 0 || windows.size < requiredWindows) return null
        val matches = windows.mapNotNull { match(it, target, checkActive) }
        if (matches.size < requiredWindows) return null
        val first = matches.minOf { it.offsetMs }
        val last = matches.maxOf { it.offsetMs }
        if (last - first > MAX_WINDOW_DISAGREEMENT_MS) return null
        return AutoSyncDelayOnlyAlignment(
            offsetMs = matches.map { it.offsetMs }.average(),
            score = matches.minOf { it.score },
            margin = matches.minOf { it.margin },
            segmentsPassed = matches.size,
        )
    }

    private fun match(
        window: AutoSyncSpeechWindow,
        target: List<SubtitleSyncCue>,
        checkActive: () -> Unit,
    ): AutoSyncDelayOnlyAlignment? {
        val speech = window.frames
        val speechCount = speech.count { it }
        if (speechCount < speech.size / 10 || speechCount > speech.size * 9 / 10) return null
        val speechStarts = speechOnsets(speech)
        if (speechStarts.size < 4) return null

        val radius = (MAX_OFFSET_MS / SPEECH_FRAME_MS).toInt()
        val captions = BooleanArray(speech.size + 2 * radius)
        val origin = window.startMs - MAX_OFFSET_MS
        val end = origin + captions.size * SPEECH_FRAME_MS
        val nearby = target.filter { it.endTimeMs > origin && it.startTimeMs < end }
        if (nearby.size < 5) return null
        val captionStarts = nearby.map {
            Math.floorDiv(it.startTimeMs - window.startMs, SPEECH_FRAME_MS).toInt()
        }
        nearby.forEach { cue ->
            val first = ((cue.startTimeMs.coerceAtLeast(origin) - origin) / SPEECH_FRAME_MS).toInt()
            val last = ((cue.endTimeMs.coerceAtMost(end) - origin + SPEECH_FRAME_MS - 1) / SPEECH_FRAME_MS).toInt()
            captions.fill(true, first, last.coerceAtLeast(first))
        }

        val scores = DoubleArray(2 * radius + 1) { shiftIndex ->
            if (shiftIndex % 64 == 0) checkActive()
            val start = 2 * radius - shiftIndex
            var active = 0
            var overlap = 0
            speech.forEachIndexed { index, voiced ->
                if (captions[start + index]) {
                    active++
                    if (voiced) overlap++
                }
            }
            if (active < speech.size / 10 || active > speech.size * 9 / 10) {
                -1.0
            } else {
                val covariance = overlap.toDouble() * speech.size - speechCount.toDouble() * active
                val variance = speechCount.toDouble() * (speech.size - speechCount) *
                    active * (speech.size - active)
                val activity = covariance / sqrt(variance)
                if (activity < 0.25) {
                    -1.0
                } else {
                    val onset = scoreOnsets(captionStarts, shiftIndex - radius, speechStarts, speech.size)
                    // Subtitle lines can stay visible after speech ends. Prefer a peak that
                    // agrees at line starts as well as across the whole activity pattern.
                    0.35 * activity + 0.65 * onset
                }
            }
        }
        val peak = scores.indices.maxByOrNull { scores[it] } ?: return null
        if (peak == 0 || peak == scores.lastIndex) return null
        val separation = (DISTINCT_PEAK_MS / SPEECH_FRAME_MS).toInt()
        val runnerUp = scores.indices.filter { abs(it - peak) >= separation }.maxOf { scores[it] }
        val margin = scores[peak] - runnerUp
        if (scores[peak] < MIN_CORRELATION || margin < MIN_PEAK_MARGIN) return null

        return AutoSyncDelayOnlyAlignment(
            offsetMs = ((peak - radius) * SPEECH_FRAME_MS).toDouble(),
            score = scores[peak],
            margin = margin,
            segmentsPassed = 1,
        )
    }

    private fun speechOnsets(frames: BooleanArray): IntArray {
        val starts = mutableListOf<Int>()
        var start = 0
        var last = -MAX_SPEECH_GAP_FRAMES - 1
        var count = 0
        frames.forEachIndexed { index, voiced ->
            if (voiced) {
                if (index - last > MAX_SPEECH_GAP_FRAMES) {
                    if (count >= MIN_SPEECH_RUN_FRAMES) starts += start
                    start = index
                    count = 0
                }
                count++
                last = index
            }
        }
        if (count >= MIN_SPEECH_RUN_FRAMES) starts += start
        return starts.toIntArray()
    }

    private fun scoreOnsets(
        captions: List<Int>,
        offset: Int,
        speech: IntArray,
        frames: Int,
    ): Double {
        var score = 0.0
        var count = 0
        for (caption in captions) {
            val frame = caption + offset
            if (frame < WINDOW_EDGE_FRAMES || frame >= frames - WINDOW_EDGE_FRAMES) continue
            val position = speech.binarySearch(frame)
            val distance = if (position >= 0) 0 else {
                val insertion = -position - 1
                val before = speech.getOrNull(insertion - 1)?.let { frame - it } ?: Int.MAX_VALUE
                val after = speech.getOrNull(insertion)?.let { it - frame } ?: Int.MAX_VALUE
                minOf(before, after)
            }
            score += (1.0 - distance.toDouble() / ONSET_TOLERANCE_FRAMES).coerceAtLeast(0.0)
            count++
        }
        return if (count >= 4) score / count else 0.0
    }
}
