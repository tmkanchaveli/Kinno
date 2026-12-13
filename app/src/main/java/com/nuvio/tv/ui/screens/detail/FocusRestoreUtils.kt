package com.nuvio.tv.ui.screens.detail

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.withFrameNanos

internal fun FocusRequester.requestFocusIfAttached(): Boolean = try {
    requestFocus()
} catch (_: IllegalStateException) {
    false
}

suspend fun FocusRequester.requestFocusAfterFrames(frames: Int = 2): Boolean {
    repeat(frames.coerceAtLeast(0)) {
        withFrameNanos { }
    }
    repeat(4) { attempt ->
        if (requestFocusIfAttached()) return true
        if (attempt < 3) {
            withFrameNanos { }
        }
    }
    return false
}
