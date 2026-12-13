package com.nuvio.tv.ui.screens.player

/** Track selection owns the format. A later renderer callback may refine its dimensions. */
internal class SelectedVideoFormat {
    data class Snapshot(val codec: String? = null, val width: Int? = null, val height: Int? = null,
        val bitrate: Int? = null)

    @Volatile var current = Snapshot()
        private set

    @Synchronized fun select(codec: String?, width: Int, height: Int, bitrate: Int) {
        current = Snapshot(codec, width.takeIf { it > 0 }, height.takeIf { it > 0 }, bitrate.takeIf { it > 0 })
    }

    @Synchronized fun renderedSize(width: Int, height: Int) {
        if (width > 0 && height > 0) current = current.copy(width = width, height = height)
    }

    @Synchronized fun clear() { current = Snapshot() }
}
