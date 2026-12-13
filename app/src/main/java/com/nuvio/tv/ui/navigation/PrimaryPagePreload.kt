package com.nuvio.tv.ui.navigation

import android.os.SystemClock
import android.os.Trace
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeoutOrNull

/** Observes input without consuming it. Only the first event changes startup focus ownership. */
internal class PrimaryPreloadInput(private val clock: () -> Long = SystemClock::uptimeMillis) {
    private var lastInput = clock()
    var hasReceivedInput by mutableStateOf(false)
        private set
    fun record() {
        lastInput = clock()
        if (!hasReceivedInput) hasReceivedInput = true
    }
    fun isQuiet(): Boolean = clock() - lastInput >= PRIMARY_PRELOAD_QUIET_MILLIS
}

internal const val PRIMARY_PRELOAD_QUIET_MILLIS = 400L
private const val PRELOAD_SLICE_NANOS = 2_000_000L
private const val PRELOAD_FRAME_WINDOW_NANOS = 12_000_000L
private const val MAX_PRELOAD_SLICES = 120
internal const val PRIMARY_PRELOAD_EXPIRY_MILLIS = 8_000L

internal val LocalPrimaryPreloadInput = staticCompositionLocalOf<PrimaryPreloadInput?> { null }

internal fun Modifier.observePrimaryPreloadInput(input: PrimaryPreloadInput): Modifier =
    onPreviewKeyEvent { input.record(); false }.pointerInput(input) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                input.record()
            }
        }
    }

/** No credentials or media objects are retained in the public preparation identity. */
internal data class PrimaryPagePreloadRequest(
    val route: String,
    val key: Any,
    val isCurrent: () -> Boolean,
)

/**
 * Wait for a post-frame opportunity. Pausing is cooperative, not a hard real-time guarantee:
 * an individual remember calculation or apply phase cannot be interrupted by Compose.
 */
internal suspend fun awaitPrimaryPreloadSlice(
    input: PrimaryPreloadInput,
    eligible: () -> Boolean,
): Long? {
    while (eligible()) {
        currentCoroutineContext().ensureActive()
        if (!input.isQuiet()) { delay(32); continue }
        // Use one monotonic clock for both timestamps (test frame clocks may have another origin).
        val frame = withFrameNanos { System.nanoTime() }
        // Continue after the current frame callback/queued input, never inside measure or draw.
        yield()
        delay(1)
        if (!eligible()) return null
        if (!input.isQuiet()) continue
        val now = System.nanoTime()
        val deadline = minOf(now + PRELOAD_SLICE_NANOS, frame + PRELOAD_FRAME_WINDOW_NANOS)
        if (deadline > now) return deadline
    }
    return null
}

/**
 * Precompose the real page in idle slices. First navigation adopts that slot and measures
 * it in the viewport. Snapshot changes before navigation invalidate the preparation.
 */
@Composable
internal fun PreparedPrimaryContent(
    active: Boolean,
    prepare: Boolean,
    request: PrimaryPagePreloadRequest?,
    input: PrimaryPreloadInput,
    preparationAllowed: () -> Boolean = { true },
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val subcomposeState = remember { SubcomposeLayoutState() }
    val latestContent = rememberUpdatedState(content)
    val slotContent: @Composable () -> Unit = remember { { latestContent.value() } }
    val currentActive by rememberUpdatedState(active)
    val currentPrepare by rememberUpdatedState(prepare)
    val currentRequest by rememberUpdatedState(request)
    val currentAllowed by rememberUpdatedState(preparationAllowed)
    val slot = remember { PrimaryPreloadSlot() }

    LaunchedEffect(prepare, request?.key) {
        val target = request ?: return@LaunchedEffect
        if (!prepare || slot.adopted) return@LaunchedEffect
        if (slot.preparedKey == target.key) return@LaunchedEffect
        withTimeoutOrNull(PRIMARY_PRELOAD_EXPIRY_MILLIS) {
            fun eligible() = !currentActive && currentPrepare && !slot.adopted &&
                currentAllowed() && currentRequest?.key == target.key && target.isCurrent()
            var paused: SubcomposeLayoutState.PausedPrecomposition? = null
            var applied = false
            try {
                // Never enter composition before Home has drawn and input has settled.
                var deadline = awaitPrimaryPreloadSlice(input, ::eligible) ?: return@withTimeoutOrNull
                paused = subcomposeState.createPausedPrecomposition(target.key, slotContent)
                slot.pending = paused
                slot.pendingKey = target.key
                repeat(MAX_PRELOAD_SLICES) {
                    if (!eligible()) return@withTimeoutOrNull
                    Trace.beginSection("KinnoLivePreload:compose")
                    val complete = try {
                        paused!!.isComplete || paused!!.resume {
                            System.nanoTime() >= deadline || !input.isQuiet() || !eligible()
                        }
                    } finally { Trace.endSection() }
                    if (complete) {
                        if (!eligible() || !input.isQuiet()) return@withTimeoutOrNull
                        // apply must immediately follow completion; it cannot be split safely.
                        Trace.beginSection("KinnoLivePreload:apply")
                        try { slot.handle = paused!!.apply() } finally { Trace.endSection() }
                        slot.preparedKey = target.key
                        slot.pending = null
                        applied = true
                        Trace.beginSection("KinnoLivePreload:prepared")
                        Trace.endSection()
                        return@withTimeoutOrNull
                    }
                    deadline = awaitPrimaryPreloadSlice(input, ::eligible) ?: return@withTimeoutOrNull
                }
            } finally {
                // Visible subcompose can finish and adopt the same paused slot. Cancelling before
                // that measure would throw away useful work just as the user requests the page.
                val beingAdopted = currentActive && currentRequest?.key == target.key && target.isCurrent()
                if (!applied && !beingAdopted) {
                    paused?.cancel()
                    if (slot.pending === paused) slot.pending = null
                }
            }
        }
    }
    DisposableEffect(subcomposeState) {
        onDispose { slot.pending?.cancel(); slot.handle?.dispose() }
    }
    // Changes of profile/storage before first use must not keep a completed stale slot.
    LaunchedEffect(request?.key) {
        slot.discardStale(request?.key)
    }
    SubcomposeLayout(subcomposeState, modifier.fillMaxSize()) { constraints ->
        // A visited page stays composed when parked offscreen. Dropping its slot during
        // a hidden measure would lose its remembered state on the next visit.
        val children = if (active || slot.adopted) {
            // A profile/storage change and activation can arrive in the same frame, before
            // the cleanup coroutine. Reject that old slot synchronously before adoption.
            slot.discardStale(currentRequest?.takeIf { it.isCurrent() }?.key)
            val identity = if (slot.adopted) slot.adoptedKey else
                currentRequest?.takeIf { it.isCurrent() }?.key ?: slot.unpreparedKey
            subcompose(identity, slotContent).also {
                slot.adopted = true
                slot.adoptedKey = identity
                slot.pending = null
            }.map { it.measure(constraints) }
        } else emptyList()
        layout(constraints.maxWidth, constraints.maxHeight) {
            children.forEach { it.placeRelative(0, 0) }
        }
    }
}

private class PrimaryPreloadSlot {
    var pending: SubcomposeLayoutState.PausedPrecomposition? = null
    var pendingKey: Any? = null
    var handle: SubcomposeLayoutState.PrecomposedSlotHandle? = null
    var preparedKey: Any? = null
    var adopted = false
    var adoptedKey: Any? = null
    val unpreparedKey = Any()

    fun discardStale(currentKey: Any?) {
        if (!adopted && (preparedKey != null || pendingKey != null) &&
            (preparedKey ?: pendingKey) != currentKey) {
            pending?.cancel()
            handle?.dispose()
            pending = null
            pendingKey = null
            handle = null
            preparedKey = null
        }
    }
}
