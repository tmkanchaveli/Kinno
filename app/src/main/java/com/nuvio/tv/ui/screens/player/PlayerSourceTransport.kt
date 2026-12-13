package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.ProviderStatusVideo
import com.nuvio.tv.domain.model.Stream

internal fun initialTorrentHash(infoHash: String?, url: String): String? = infoHash?.takeIf {
    it.isNotBlank() && !url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)
}

/** All hints used to open one media delivery. Request credentials stay with the URL that owns them. */
internal data class PlayerSourceTransport(
    val url: String,
    val requestHeaders: Map<String, String>,
    val responseHeaders: Map<String, String>,
    val filename: String?,
    val cacheKey: String?,
    val mimeType: String?
) {
    override fun toString(): String = "PlayerSourceTransport(mimeType=$mimeType)"

    fun withProbedMime(mime: String?): PlayerSourceTransport = copy(mimeType = mime, responseHeaders = emptyMap())

    companion object {
        fun initial(args: PlayerNavigationArgs): PlayerSourceTransport {
            initialTorrentHash(args.infoHash, args.streamUrl)?.let { hash ->
                return torrent(TorrentPlaybackRequest(hash, args.fileIdx, args.filename, null), args.streamUrl)
            }
            val headers = PlayerMediaSourceFactory.parseHeaders(args.headersJson)
            val request = PlayerMediaSourceFactory.normalizePlaybackRequest(args.streamUrl, headers)
            return create(
                request.url, request.headers,
                filename = args.filename ?: streamFilenameFromUrl(request.url),
                cacheKey = torrentFileCacheKey(args.infoHash, args.fileIdx)
            )
        }

        fun selected(stream: Stream, url: String): PlayerSourceTransport {
            val hints = stream.behaviorHints
            val request = PlayerMediaSourceFactory.normalizePlaybackRequest(url, hints?.proxyHeaders?.request)
            return create(
                request.url, request.headers,
                responseHeaders = hints?.proxyHeaders?.response.orEmpty(),
                filename = hints?.filename ?: streamFilenameFromUrl(request.url),
                cacheKey = torrentFileCacheKey(stream.getEffectiveInfoHash(), stream.getEffectiveFileIdx())
            )
        }

        fun torrent(request: TorrentPlaybackRequest, localUrl: String = ""): PlayerSourceTransport =
            create(localUrl, filename = request.filename, cacheKey = torrentFileCacheKey(request.infoHash, request.fileIndex))

        fun server(url: String, headers: Map<String, String>): PlayerSourceTransport {
            val request = PlayerMediaSourceFactory.normalizePlaybackRequest(url, headers)
            return create(request.url, request.headers)
        }

        private fun create(
            url: String,
            headers: Map<String, String> = emptyMap(),
            responseHeaders: Map<String, String> = emptyMap(),
            filename: String? = null,
            cacheKey: String? = null
        ) = PlayerSourceTransport(
            url, headers.toMap(), responseHeaders.toMap(), filename, cacheKey,
            PlayerMediaSourceFactory.inferMimeType(url, filename, responseHeaders)
        )
    }
}

/** A new selection can use the exact same URL and credentials. Old asynchronous probes still lose ownership. */
internal class PlayerTransportState(initial: PlayerSourceTransport) {
    @Volatile var current = initial
        private set
    @Volatile var owner: Any = Any()
        private set
    var providerStatusVideo = ProviderStatusVideo.matchesUrl(initial.url)
        private set

    @Synchronized fun replace(next: PlayerSourceTransport) {
        current = next
        owner = Any()
        providerStatusVideo = ProviderStatusVideo.matchesUrl(next.url)
    }

    @Synchronized fun amend(expectedOwner: Any, update: (PlayerSourceTransport) -> PlayerSourceTransport): Boolean {
        if (owner !== expectedOwner) return false
        val previous = current
        val next = update(previous)
        current = next
        if (next.url != previous.url) providerStatusVideo = ProviderStatusVideo.matchesUrl(next.url)
        return true
    }

    @Synchronized fun observeRedirect(expectedOwner: Any, url: String) {
        if (owner === expectedOwner && ProviderStatusVideo.matchesUrl(url)) providerStatusVideo = true
    }
}

internal fun PlayerRuntimeController.selectSourceTransport(next: PlayerSourceTransport) {
    discardSeekBrowse()
    transport.replace(next)
    hasRetriedCurrentStreamAfter416 = false
    hasRetriedCurrentStreamAfterUnexpectedNpe = false
    hasRetriedCurrentStreamAfterMediaPeriodHolderCrash = false
    resetErrorRetryState()
}
