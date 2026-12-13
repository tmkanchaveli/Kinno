package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Video
import java.time.Clock

data class EpisodeNeighbors(val previous: Video? = null, val next: Video? = null)

internal val PlayerUiState.hasEpisodeTransport: Boolean
    get() = !isLive && (contentType.equals("series", true) || contentType.equals("tv", true))

internal val PlayerUiState.isChoosingAnotherEpisode: Boolean
    get() = showEpisodesPanel && episodeStreamsVideo?.let { it.id != currentVideoId } == true

/** The dock walks the catalog in episode order, independently of shuffled post-play suggestions. */
internal fun PlayerUiState.resolveEpisodeNeighbors(
    videos: List<Video>,
    clock: Clock = Clock.systemDefaultZone(),
): EpisodeNeighbors {
    if (!hasEpisodeTransport) return EpisodeNeighbors()
    val current = videos.firstOrNull { it.id.isNotBlank() && it.id == currentVideoId } ?: videos.firstOrNull {
        currentEpisode != null && it.season == currentSeason && it.episode == currentEpisode
    } ?: videos.singleOrNull { currentSeason == null && currentEpisode != null && it.episode == currentEpisode }
      ?: return EpisodeNeighbors()
    if (current.episode == null) return EpisodeNeighbors()
    // Specials and absolute-numbered catalogs have their own sequence. The first
    // regular episode should never go back to an unrelated bonus feature.
    fun inSequence(video: Video) = when (current.season) {
        null -> video.season == null
        0 -> video.season == 0
        else -> (video.season ?: 0) > 0
    }
    var previous: Video? = null
    var next: Video? = null
    val order = compareBy<Video> { it.season }.thenBy { it.episode }
    fun isPlayable(video: Video) = video.id.isNotBlank() && video.available != false &&
        PlayerNextEpisodeRules.hasEpisodeAired(video.released, clock)
    fun closer(candidate: Video, selected: Video?, forward: Boolean): Boolean {
        if (selected == null) return true
        val comparison = order.compare(candidate, selected)
        if (comparison == 0) return !isPlayable(selected) && isPlayable(candidate)
        return if (forward) comparison < 0 else comparison > 0
    }
    for (video in videos) {
        if (video.episode == null || !inSequence(video)) continue
        val direction = order.compare(video, current)
        if (direction < 0 && closer(video, previous, forward = false)) previous = video
        if (direction > 0 && closer(video, next, forward = true)) next = video
    }
    return EpisodeNeighbors(previous = previous?.takeIf(::isPlayable), next = next?.takeIf(::isPlayable))
}
