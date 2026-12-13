package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.nuvio.tv.domain.model.Stream
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job

internal enum class VodStage {
    SELECTED, KEY_DOWN, RESOLVED, HANDOFF, INITIALIZING, AUTO_RETRY, PREPARE, FIRST_TRANSFER_BYTES,
    DECODER_INITIALIZED, FIRST_RENDERED, TUNNELED_READY, MPV_READY, PLAYING, FAILED,
    CANCELED, REPLACED, EXTERNAL, EXPLICIT_RETRY, ENDED_AFTER_PROXY, ALTERNATE_SOURCE
}

internal enum class VodEngine { PICKER, INTERNAL, MEDIA3, MPV }

/** Source names, addresses and account data cannot enter this diagnostic. */
internal data class VodTimingEvent(val id: Long, val run: Int, val stage: VodStage, val elapsedMs: Long, val engine: VodEngine) {
    fun line() = "id=$id run=$run stage=${stage.name.lowercase()} elapsedMs=$elapsedMs engine=${engine.name.lowercase()}"
}

internal class VodStartupAttempt(
    val id: Long,
    private val now: () -> Long,
    private val emit: (VodTimingEvent) -> Unit,
    initialStage: VodStage = VodStage.SELECTED,
    keyDownMs: Long? = null
) {
    private val start = keyDownMs ?: now()
    private var ordinal = 0
    private var engine = VodEngine.PICKER
    private var listener: Run? = null
    private var preparedAt = start
    private var closed = false
    private var rendered = false
    private var alternateSelected = false
    private var backupStarting = false
    private var groupedSource: Stream? = null
    private var startupHistory: ((Stream, Boolean) -> Unit)? = null
    private val seen = mutableSetOf<VodStage>()
    private val backups = ArrayDeque<Stream>()

    init {
        record(initialStage, start)
        if (keyDownMs != null) record(VodStage.KEY_DOWN, start)
    }

    private fun record(stage: VodStage, at: Long = now()) {
        if (seen.add(stage)) emit(VodTimingEvent(id, ordinal, stage, (at - start).coerceAtLeast(0), engine))
    }

    @Synchronized fun picker(stage: VodStage) {
        if (!closed && ordinal == 0) record(stage)
    }

    @Synchronized fun addPickerBackups(streams: List<Stream>) {
        if (!closed && ordinal == 0) backups.addAll(streams)
    }

    @Synchronized fun trackGroupedSource(stream: Stream, history: (Stream, Boolean) -> Unit) {
        if (closed || ordinal != 0) return
        groupedSource = stream
        startupHistory = history
    }

    @Synchronized fun takeStartupBackup(): Stream? {
        val next = backups.removeFirstOrNull() ?: return null
        recordGroupedOutcome(false)
        groupedSource = next
        backupStarting = true
        return next
    }

    @Synchronized fun isStartingBackup(): Boolean = backupStarting

    @Synchronized fun hasStartupBackup(): Boolean = backups.isNotEmpty()

    @Synchronized fun clearStartupBackups() {
        backups.clear()
        groupedSource = null
        startupHistory = null
        backupStarting = false
    }

    private fun recordGroupedOutcome(succeeded: Boolean) {
        groupedSource?.let { startupHistory?.invoke(it, succeeded) }
        groupedSource = null
    }

    @Synchronized fun beginRun(): Run? {
        if (closed || rendered) return null
        listener?.generation = 0
        ordinal++
        preparedAt = now()
        engine = VodEngine.INTERNAL
        seen.clear()
        if (alternateSelected) record(VodStage.ALTERNATE_SOURCE)
        else if (ordinal > 1) record(VodStage.AUTO_RETRY)
        alternateSelected = false
        record(VodStage.INITIALIZING)
        return Run(this, ordinal).also { listener = it }
    }

    /** Keep the original selection clock across a viewer's switch to another source for the same video. */
    @Synchronized fun replaceUnstartedSource() {
        if (closed || rendered) return
        listener?.generation = 0
        listener = null
        alternateSelected = true
    }

    /** Media3 keeps its listeners on a lightweight retry. Start a fresh generation on the same handle. */
    @Synchronized fun samePlayerPrepare() {
        val owner = listener ?: return
        if (closed || rendered) return
        ordinal++
        owner.generation = ordinal
        preparedAt = now()
        engine = VodEngine.MEDIA3
        seen.clear()
        record(VodStage.AUTO_RETRY)
        record(VodStage.PREPARE)
    }

    @Synchronized fun finish(outcome: VodStage) {
        if (closed) return
        if (!rendered) {
            val playedFromProxy = VodStage.PLAYING in seen &&
                (VodStage.TUNNELED_READY in seen || VodStage.MPV_READY in seen)
            record(if (outcome == VodStage.CANCELED && playedFromProxy) VodStage.ENDED_AFTER_PROXY else outcome)
        }
        if (outcome == VodStage.FAILED) recordGroupedOutcome(false)
        closed = true
        clearStartupBackups()
        listener?.generation = 0
    }

    @Synchronized private fun mark(owner: Run, stage: VodStage, source: VodEngine, at: Long?, generation: Int) {
        if (closed || owner !== listener || generation != ordinal) return
        val observedAt = at ?: now()
        if (observedAt < preparedAt) return
        engine = source
        record(stage, observedAt)
        if (stage == VodStage.FIRST_RENDERED) rendered = true
        if (stage == VodStage.FIRST_RENDERED || stage == VodStage.TUNNELED_READY || stage == VodStage.MPV_READY) {
            recordGroupedOutcome(true)
            clearStartupBackups()
        }
    }

    @Synchronized private fun fail(owner: Run) {
        if (owner === listener) finish(VodStage.FAILED)
    }

    class Run internal constructor(private val attempt: VodStartupAttempt, ordinal: Int) {
        @Volatile var generation = ordinal
            internal set

        fun fail() = attempt.fail(this)

        fun mark(stage: VodStage, engine: VodEngine = VodEngine.MEDIA3, at: Long? = null, fromGeneration: Int = generation) =
            attempt.mark(this, stage, engine, at, fromGeneration)
    }
}

/** Preserve Media3's bandwidth listener and attribute a transfer to the prepare that opened it. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class VodStartupTransferListener(
    private val delegate: TransferListener,
    private val run: VodStartupAttempt.Run?,
    sourceWait: VodSourceWait.Attempt? = null
) : TransferListener by delegate {
    @Volatile private var awaitingData = sourceWait
    private val sources = IdentityHashMap<DataSource, Int>()
    @Volatile private var waiting = false
    @Volatile private var reported = 0

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        val generation = run?.generation ?: 0
        if (isNetwork && generation > 0 && generation != reported) synchronized(sources) {
            sources[source] = generation
            waiting = true
        }
        delegate.onTransferStart(source, dataSpec, isNetwork)
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork && bytesTransferred > 0) awaitingData?.let {
            it.finish()
            awaitingData = null
        }
        if (waiting && isNetwork && bytesTransferred > 0) synchronized(sources) {
            val generation = sources.remove(source)
            if (generation != null && run != null && generation == run.generation && generation != reported) {
                run.mark(VodStage.FIRST_TRANSFER_BYTES, fromGeneration = generation)
                reported = generation
                sources.clear()
            }
            waiting = sources.isNotEmpty()
        }
        delegate.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (waiting && isNetwork) synchronized(sources) {
            sources.remove(source)
            waiting = sources.isNotEmpty()
        }
        delegate.onTransferEnd(source, dataSpec, isNetwork)
    }
}

/** Only the next submitted navigation owns the pending attempt. Restoring an old route cannot replay it. */
internal object VodStartupTiming {
    private val ids = AtomicLong(System.nanoTime().ushr(1))
    private var pending: VodStartupAttempt? = null

    fun newAttempt(retry: Boolean = false, keyDownMs: Long? = null) = VodStartupAttempt(
        ids.incrementAndGet(), SystemClock::elapsedRealtime, { Log.i("KinnoVodTiming", it.line()) },
        if (retry) VodStage.EXPLICIT_RETRY else VodStage.SELECTED, keyDownMs
    )

    @Synchronized fun handoff(attempt: VodStartupAttempt) {
        pending?.finish(VodStage.REPLACED)
        attempt.picker(VodStage.HANDOFF)
        pending = attempt
    }

    @Synchronized fun take(id: Long?): VodStartupAttempt? =
        pending?.takeIf { it.id == id }?.also { pending = null }
}

/** Owned by one Sources screen, including player-choice and torrent-consent dialogs. */
internal class VodPickerSelection(private val create: (Long?) -> VodStartupAttempt = { VodStartupTiming.newAttempt(keyDownMs = it) }) {
    private var current: VodStartupAttempt? = null
    var resolution: Job? = null

    fun select(keyDownMs: Long? = null): VodStartupAttempt {
        finish(VodStage.REPLACED)
        return create(keyDownMs).also { current = it }
    }

    fun owns(attempt: VodStartupAttempt) = current === attempt

    fun handoff(id: Long?) {
        val attempt = current?.takeIf { it.id == id } ?: return
        current = null
        resolution = null
        VodStartupTiming.handoff(attempt)
    }

    fun finish(stage: VodStage) {
        current?.finish(stage)
        current = null
        resolution?.cancel()
        resolution = null
    }
}
