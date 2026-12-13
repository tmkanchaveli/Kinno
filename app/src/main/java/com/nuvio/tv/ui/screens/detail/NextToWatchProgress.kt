package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video

internal fun Meta.episodesForNextToWatch(): List<Video> {
    val episodes = videos.filter { it.season != null && it.episode != null && it.available != false }
        .sortedWith(compareBy(Video::season, Video::episode))
    return episodes.filter { (it.season ?: 0) > 0 }.ifEmpty { episodes }
}

internal fun List<Video>.nextUnwatchedAfter(
    index: Int,
    progress: Map<Pair<Int, Int>, WatchProgress>,
    watched: Set<Pair<Int, Int>>,
): Video? = subList(index + 1, size).firstOrNull { video ->
    val key = video.season!! to video.episode!!
    progress[key]?.isCompleted() != true && key !in watched
}

internal fun resolveNextToWatchLatestProgress(
    latestProgress: WatchProgress?,
    progressEntries: Collection<WatchProgress>,
    isResumable: (WatchProgress) -> Boolean
): WatchProgress? {
    val resumeOverride = progressEntries
        .filter(isResumable)
        .maxWithOrNull(
            compareBy<WatchProgress> { it.lastWatched }
                .thenBy { it.season ?: 0 }
                .thenBy { it.episode ?: 0 }
        )
    return when {
        resumeOverride != null && (
            latestProgress == null ||
                !isResumable(latestProgress) ||
                resumeOverride.lastWatched >= latestProgress.lastWatched
            ) -> resumeOverride
        else -> latestProgress
    }
}
