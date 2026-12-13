package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent

/** Place before the player focus target so the video can receive OK when the dock is hidden. */
@Composable
internal fun Modifier.vodCenterKey(
    playbackAvailable: Boolean,
    unobscuredVideo: Boolean,
    onPlayPause: () -> Unit,
): Modifier {
    var backgroundFocused by remember { mutableStateOf(false) }
    var heldDownTime by remember { mutableLongStateOf(-1L) }
    var heldCode by remember { mutableIntStateOf(KeyEvent.KEYCODE_UNKNOWN) }
    return onFocusChanged { backgroundFocused = it.isFocused }.onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && event.keyCode != KeyEvent.KEYCODE_ENTER &&
            event.keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER) return@onPreviewKeyEvent false

        // Pausing can reveal the dock and move focus before repeat or release arrives.
        if (event.downTime == heldDownTime && event.keyCode == heldCode) {
            if (event.action == KeyEvent.ACTION_UP) heldDownTime = -1L
            return@onPreviewKeyEvent true
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return@onPreviewKeyEvent false
        heldDownTime = -1L
        if (!playbackAvailable || (!unobscuredVideo && !backgroundFocused)) return@onPreviewKeyEvent false
        heldDownTime = event.downTime
        heldCode = event.keyCode
        onPlayPause()
        true
    }
}
