package com.nuvio.tv.ui.screens.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/**
 * Wraps a [Player] so that [getBufferedPercentage] never throws when
 * Media3 [MediaSession] internals call [androidx.media3.common.util.Util.percentInt].
 */
internal class SafeMediaSessionPlayer(
    player: Player,
    private val onStop: (Player) -> Unit,
) : ForwardingPlayer(player) {

    // The app snapshots the live engine position before stopping and releasing it.
    override fun stop() = onStop(this)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun getBufferedPercentage(): Int {
        return try {
            super.getBufferedPercentage().coerceIn(0, 100)
        } catch (_: IllegalArgumentException) {
            // Util.percentInt overflow — live stream with huge bufferedPosition
            100
        }
    }
}
