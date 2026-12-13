package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.logging.redactDiagnosticText
import com.nuvio.tv.data.repository.PlaybackIssueLoadingEventInput

/** A report copies the phase, timing and bounded event buffers from one point in playback. */
internal class PlayerLoadingHistory {
    data class Snapshot(
        val phase: String,
        val message: String?,
        val progress: Float?,
        val elapsedMs: Long,
        val phaseElapsedMs: Long,
        val events: List<PlaybackIssueLoadingEventInput>,
        val rawLines: List<String>
    )

    private val events = ArrayDeque<PlaybackIssueLoadingEventInput>()
    private val rawLines = ArrayDeque<String>()
    private var startedAt: Long? = null
    private var phaseStartedAt: Long? = null
    private var currentPhase = "idle"
    private var currentMessage: String? = null
    private var currentProgress: Float? = null
    private var lastSignature = ""
    private var sequence = 0

    @Synchronized fun record(
        phase: String, message: String?, progress: Float?, detail: String?,
        elapsedNow: Long, wallTime: Long, clickedAt: Long?, engine: String, host: String,
        restart: Boolean = false
    ) {
        if (restart) {
            events.clear()
            rawLines.clear()
            sequence = 0
            lastSignature = ""
        }
        if (restart || startedAt == null) {
            startedAt = elapsedNow
            phaseStartedAt = elapsedNow
        }
        if (phase != currentPhase) {
            phaseStartedAt = elapsedNow
            currentPhase = phase
        }
        currentMessage = message?.let(::redactDiagnosticText)
        currentProgress = progress
        val normalizedProgress = progress?.let { "%.3f".format(it.coerceIn(0f, 1f)) }.orEmpty()
        val signature = redactDiagnosticText("$phase|${message.orEmpty()}|$normalizedProgress|${detail.orEmpty()}")
        if (signature == lastSignature) return
        lastSignature = signature
        sequence++
        val elapsedMs = elapsedMs(elapsedNow)
        val phaseElapsed = since(phaseStartedAt, elapsedNow)
        val clickElapsed = clickedAt?.let { since(it, elapsedNow) } ?: -1L
        val trace = "STARTUP_STAGE: seq=$sequence phase=$phase elapsedMs=$elapsedMs " +
            "phaseElapsedMs=$phaseElapsed clickElapsedMs=$clickElapsed engine=$engine host=$host " +
            "message=${message?.traceValue(160) ?: "n/a"} progress=${progress ?: -1f} " +
            "detail=${detail?.traceValue(160) ?: "n/a"}"
        rawLines.addLast(trace.traceValue(2000))
        if (rawLines.size > 120) rawLines.removeFirst()
        events.addLast(PlaybackIssueLoadingEventInput(wallTime, elapsedMs, phase, currentMessage, progress,
            detail?.let(::redactDiagnosticText)))
        if (events.size > 80) events.removeFirst()
    }

    @Synchronized fun elapsedMs(now: Long): Long = since(startedAt, now)

    @Synchronized fun snapshot(now: Long) = Snapshot(currentPhase, currentMessage, currentProgress,
        elapsedMs(now), since(phaseStartedAt, now), events.toList(), rawLines.toList())

    private fun since(start: Long?, now: Long) = start?.let { (now - it).coerceAtLeast(0L) } ?: 0L

    private fun String.traceValue(limit: Int) = redactDiagnosticText(this).replace('\n', ' ').replace('\r', ' ').take(limit)
}
