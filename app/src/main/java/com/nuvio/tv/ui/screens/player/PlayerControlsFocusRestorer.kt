package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import com.nuvio.tv.ui.screens.detail.requestFocusIfAttached

internal class PlayerPanelOpeners {
    val sources = FocusRequester()
    val tracks = FocusRequester()
    var opener: FocusRequester? = null

    fun returnToDock(play: FocusRequester): Boolean =
        opener?.requestFocusIfAttached() == true || play.requestFocusIfAttached()
}

/** One attachment-bound request per visible-controls entry or explicit return intent. */
internal class PlayerControlsFocusRestorer {
    private var generation = 0L
    private var pending = true

    /** A real child focus claim always takes priority over a pending default/return request. */
    fun onControlFocused() {
        generation++
        pending = false
    }

    /** Call at the explicit action, before a suspended effect can race a new user selection. */
    fun arm() {
        generation++
        pending = true
    }

    suspend fun restoreWhenAttached(maxFrames: Int = 4, requestFocus: () -> Boolean): Boolean {
        val requestGeneration = generation
        repeat(maxFrames) {
            if (!pending || generation != requestGeneration) return false
            withFrameNanos { }
            if (!pending || generation != requestGeneration) return false
            if (runCatching(requestFocus).getOrDefault(false)) {
                // requestFocus may synchronously dispatch the child-focus callback.
                if (generation == requestGeneration) pending = false
                return true
            }
        }
        if (generation == requestGeneration) pending = false
        return false
    }
}
