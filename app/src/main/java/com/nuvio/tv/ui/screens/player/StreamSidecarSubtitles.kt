package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle

/**
 * One-shot sidecar subtitles for the stream that is about to play.
 * Keyed by playback URL so a leftover list cannot attach to a different stream.
 */
internal object StreamSidecarSubtitles {
    private data class Entry(val url: String, val subtitles: List<Subtitle>)
    @Volatile private var entry: Entry? = null

    fun set(url: String?, subtitles: List<Subtitle>) {
        entry = url?.takeIf(String::isNotBlank)?.let { Entry(it, subtitles.toList()) }
    }

    fun forUrl(url: String): List<Subtitle> {
        return entry?.takeIf { it.url == url }?.subtitles.orEmpty()
    }
}
