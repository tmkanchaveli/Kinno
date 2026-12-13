package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The video and its focused seek bar share one physical press, even when the dock changes focus. */
internal class VodSeekDirections(
    private val scope: CoroutineScope,
    private val holdMillis: Long,
    private val browsing: () -> Boolean,
    private val available: () -> Boolean,
    private val send: (PlayerEvent) -> Unit,
) {
    private var direction = KeyEvent.KEYCODE_UNKNOWN
    private var downTime = -1L
    private var lastBrowseRepeat = -1
    private var holdTimer: Job? = null
    private var finishCode = KeyEvent.KEYCODE_UNKNOWN
    private var finishDownTime = -1L

    val hasDirection get() = direction != KeyEvent.KEYCODE_UNKNOWN

    fun reset() {
        clearDirection()
        finishCode = KeyEvent.KEYCODE_UNKNOWN
    }

    private fun clearDirection() {
        holdTimer?.cancel()
        holdTimer = null
        direction = KeyEvent.KEYCODE_UNKNOWN
        lastBrowseRepeat = -1
    }

    fun handle(event: KeyEvent): Boolean = directionKey(
        event.action, event.keyCode, event.repeatCount, event.downTime, event.eventTime, event.isCanceled
    )

    internal fun directionKey(action: Int, code: Int, repeat: Int, down: Long, time: Long, canceled: Boolean): Boolean {
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false
        val matches = code == direction && down == downTime
        if (!available()) {
            clearDirection()
            return matches
        }
        if (action == KeyEvent.ACTION_DOWN && repeat == 0 && !matches) {
            clearDirection()
            direction = code
            downTime = down
            if (browsing()) {
                browseStep(0)
            } else {
                // Some remotes only send down/up. The first repeat can win the race with this timer.
                holdTimer = scope.launch {
                    delay((holdMillis - (time - down)).coerceAtLeast(0L))
                    if (available()) browseStep(1)
                }
            }
            return true
        }
        if (!matches) return false
        if (action == KeyEvent.ACTION_DOWN && repeat > lastBrowseRepeat && repeat > 0) {
            holdTimer?.cancel()
            browseStep(repeat)
        } else if (action == KeyEvent.ACTION_UP) {
            val shortPress = lastBrowseRepeat < 0
            clearDirection()
            if (!canceled && shortPress) {
                val delta = PlayerScrubRates.deltaMsForKeyRepeat(0, code == KeyEvent.KEYCODE_DPAD_RIGHT)
                send(if (time - down >= holdMillis) PlayerEvent.OnBrowseSeekBy(delta) else PlayerEvent.OnSeekBy(delta))
            }
        }
        return true
    }

    private fun browseStep(repeat: Int) {
        lastBrowseRepeat = repeat
        send(PlayerEvent.OnBrowseSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(repeat, direction == KeyEvent.KEYCODE_DPAD_RIGHT)))
    }

    fun rootKey(event: KeyEvent, backgroundOwnsDirections: Boolean): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (finishCode != KeyEvent.KEYCODE_UNKNOWN) return true
            return (backgroundOwnsDirections || hasDirection || browsing()) && handle(event)
        }
        return modalKey(event.action, code, event.repeatCount, event.downTime, event.isCanceled)
    }

    internal fun modalKey(action: Int, code: Int, repeat: Int, down: Long, canceled: Boolean): Boolean {
        val isBack = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
        val isConfirm = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        // A focus move, selection or transport action ends a short press that hasn't entered browse yet.
        if (hasDirection && !browsing() && !isBack && action == KeyEvent.ACTION_DOWN) clearDirection()
        if (isBack || isConfirm) {
            if (action == KeyEvent.ACTION_DOWN && repeat == 0 && (browsing() || isBack && hasDirection)) {
                clearDirection()
                finishCode = code
                finishDownTime = down
            }
            if (finishCode == code && finishDownTime == down) {
                if (action == KeyEvent.ACTION_UP) {
                    finishCode = KeyEvent.KEYCODE_UNKNOWN
                    if (!canceled && browsing()) send(if (isBack) PlayerEvent.OnCancelPreviewSeek else PlayerEvent.OnCommitPreviewSeek)
                }
                return true
            }
            return browsing()
        }
        if (!browsing()) return false
        return when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_INFO -> true
            else -> false
        }
    }
}

@Composable
internal fun rememberVodSeekDirections(
    browsing: () -> Boolean,
    onEvent: (PlayerEvent) -> Unit,
    available: () -> Boolean = { true },
): VodSeekDirections {
    val scope = rememberCoroutineScope()
    val holdMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val latestBrowse = rememberUpdatedState(browsing)
    val latestAvailable = rememberUpdatedState(available)
    val latestEvent = rememberUpdatedState(onEvent)
    val keys = remember(scope, holdMs) {
        VodSeekDirections(scope, holdMs, { latestBrowse.value() }, { latestAvailable.value() }, { latestEvent.value(it) })
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(keys, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) keys.reset() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); keys.reset() }
    }
    return keys
}
