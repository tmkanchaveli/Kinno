package com.nuvio.tv.ui.util

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/** Adds touch and mouse activation to TV Material controls without adding another key handler. */
@Composable
fun Modifier.tvPointerActivation(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val latestClick = rememberUpdatedState(onClick)
    val latestLongClick = rememberUpdatedState(onLongClick)
    if (!enabled) return this
    val handlesLongClick = onLongClick != null
    return pointerInput(enabled, handlesLongClick) {
        detectTapGestures(
            onTap = { latestClick.value() },
            onLongPress = if (handlesLongClick) ({ latestLongClick.value?.invoke() }) else null,
        )
    }
}
