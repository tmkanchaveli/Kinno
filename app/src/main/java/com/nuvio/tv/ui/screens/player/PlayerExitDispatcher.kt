package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Remote input, playback completion and dialog actions converge on the main thread. */
internal class PlayerExitDispatcher(private val releasePlayback: () -> Unit) {
    var dispatched by mutableStateOf(false)
        private set

    fun afterExternalLaunch(launched: Boolean, navigate: () -> Unit) {
        if (launched) finish(navigate)
    }

    fun finish(navigate: () -> Unit) {
        if (dispatched) return
        dispatched = true
        releasePlayback()
        navigate()
    }
}
