package com.nuvio.tv.ui.screens.stream

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics

/** The source list and its release sheet must share an input window for consecutive remote keys. */
internal class StreamReleaseHostState {
    var sheet by mutableStateOf<(@Composable () -> Unit)?>(null)
}

internal val LocalStreamReleaseHost = staticCompositionLocalOf<StreamReleaseHostState> {
    error("The source list requires a StreamReleaseHost")
}

@Composable
internal fun StreamReleaseHost(content: @Composable () -> Unit) {
    val host = remember { StreamReleaseHostState() }
    CompositionLocalProvider(LocalStreamReleaseHost provides host) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize()
                    .then(if (host.sheet == null) Modifier else Modifier.clearAndSetSemantics {})
                    .focusProperties { onEnter = { if (host.sheet != null) cancelFocusChange() } }
                    .focusGroup()
            ) { content() }
            host.sheet?.invoke()
        }
    }
}

@Composable
internal fun PresentStreamRelease(content: @Composable () -> Unit) {
    val host = LocalStreamReleaseHost.current
    val currentContent by rememberUpdatedState(content)
    DisposableEffect(host) {
        val sheet: @Composable () -> Unit = { currentContent() }
        host.sheet = sheet
        onDispose { if (host.sheet === sheet) host.sheet = null }
    }
}
