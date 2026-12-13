package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.collectLatest

/** Retain the index, including a confirmed absence, only for the current player's source. */
@Composable
internal fun rememberPlayerSeekArtwork(viewModel: PlayerViewModel, streamUrl: String?): PlayerSeekArtworkSession? {
    val server = viewModel.getServerSeekArtwork()
    val headers = server?.headers ?: viewModel.getCurrentHeaders()
    val playlist = server?.playlistUrl
    val isHls = viewModel.isCurrentStreamHls()
    return remember(viewModel, streamUrl, headers, playlist, isHls) {
        PlayerSeekArtworkSession.forStream(streamUrl, headers, isHls, playlist)
    }
}

/** Network and bitmap work starts only while browsing. */
@Composable
internal fun rememberPlayerSeekThumbnail(session: PlayerSeekArtworkSession?, positionMs: Long): ImageBitmap? {
    if (session == null) return null
    DisposableEffect(session) { onDispose { session.releaseSheet() } }
    val latestPosition by rememberUpdatedState(positionMs)
    var index by remember(session) { mutableStateOf<HlsSeekImageIndex?>(null) }
    var frame by remember(session) { mutableStateOf<Pair<SeekImageTile, ImageBitmap>?>(null) }

    LaunchedEffect(session) {
        val available = session.loadIndex() ?: return@LaunchedEffect
        index = available
        snapshotFlow { available.tileAt(latestPosition)?.url }.collectLatest sheet@{ url ->
            if (url == null) return@sheet
            val bytes = session.loadSheet(url) ?: return@sheet
            snapshotFlow { available.tileAt(latestPosition) }.collectLatest tile@{ target ->
                if (target == null || target.url != url) return@tile
                val bitmap = PlayerSeekArtworkSession.decodeTile(bytes, target) ?: return@tile
                frame = target to bitmap.asImageBitmap()
            }
        }
    }
    return frame?.takeIf { it.first == index?.tileAt(positionMs) }?.second
}
