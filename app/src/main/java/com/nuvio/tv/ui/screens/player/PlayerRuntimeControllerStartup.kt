package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.R
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

internal fun PlayerRuntimeController.attachHostActivity(activity: Activity?) {
    hostActivityRef = activity?.let { WeakReference(it) }
}

internal fun PlayerRuntimeController.startInitialPlaybackIfNeeded() {
    if (initialPlaybackStarted) return

    initialPlaybackStarted = true

    if (!hasValidCloudPlaybackSession()) return
    val bg = navigationArgs.bingeGroup
    val cid = contentId
    if (cid != null && bg != null) {
        scope.launch(kotlinx.coroutines.NonCancellable) {
            val existingFilename = bingeGroupCacheDataStore.getFilename(cid)
            val existingInfoHash = bingeGroupCacheDataStore.getInfoHash(cid)
            bingeGroupCacheDataStore.replace(cid, bg, existingFilename, existingInfoHash)
        }
    }

    val infoHash = navigationArgs.infoHash
    val loadSavedProgress = !navigationArgs.startFromBeginning
    val clickElapsedMs = launchStartedAtElapsedMs
        ?.let { (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L) }
        ?: -1L
    queuePlaybackRawEventLine(
        "PLAYER_START_REQUEST: clickElapsedMs=$clickElapsedMs host=${initialStreamUrl.safeStartupHost()} " +
            "contentId=${contentId ?: "n/a"} videoId=${currentVideoId ?: "n/a"} " +
            "S${currentSeason ?: "-"}E${currentEpisode ?: "-"} infoHash=${infoHash != null} " +
            "startFromBeginning=${navigationArgs.startFromBeginning} streamName=${streamName ?: "n/a"}"
    )
    Log.d(
        "PlayerStartup",
        "startInitialPlayback: infoHash=$infoHash host=${currentStreamUrl.safeStartupHost()} " +
            "urlHash=${currentStreamUrl.hashCode().toUInt().toString(16)}"
    )
    val nativeHash = initialTorrentHash(infoHash, initialStreamUrl)
    if (nativeHash != null) {
        val request = TorrentPlaybackRequest(nativeHash, navigationArgs.fileIdx, navigationArgs.filename,
            navigationArgs.torrentTrackers.map { "tracker:$it" })
        launchTorrentSourceStream(request, loadSavedProgress)
        return
    }

    preparePlaybackBeforeStart(
        url = currentStreamUrl,
        headers = currentHeaders,
        loadSavedProgress = loadSavedProgress
    )
    recordDistinctPluginPlay(
        bingeGroup = navigationArgs.bingeGroup,
        playbackIdentity = navigationArgs.infoHash ?: initialStreamUrl
    )
}

internal fun PlayerRuntimeController.hasValidCloudPlaybackSession(): Boolean {
    if (!contentType.equals("cloud", ignoreCase = true)) return true
    if (cloudPlaybackSessionStore.load(cloudSessionToken, profileId) != null) return true
    _uiState.update { it.copy(error = context.getString(R.string.cloud_library_play_failed), showLoadingOverlay = false) }
    return false
}

internal fun PlayerRuntimeController.currentHostActivity(): Activity? {
    return hostActivityRef?.get()
}

private fun String.safeStartupHost(): String {
    return runCatching {
        android.net.Uri.parse(this).host ?: substringBefore("://").takeIf { it.isNotBlank() } ?: "unknown"
    }.getOrDefault("unknown")
}
