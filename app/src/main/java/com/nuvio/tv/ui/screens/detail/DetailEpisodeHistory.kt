package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.CancellationException

/** Normalize the provider response before enrichment, playback selection or any UI consumes it. */
internal fun Meta.withDetailEpisodeNumbers(): Meta {
    if (videos.none { it.season == null }) return this
    val numbered = when (apiType.lowercase()) {
        "tv" -> videos.map { video ->
            if (video.season == null && video.episode != null) video.copy(season = 0) else video
        }
        "series" -> {
            // Preserve every explicit number, including ones later in the response. A missing
            // number can keep its former position only if no real episode owns that key.
            val allSeasonless = videos.all { it.season == null }
            val reserved = videos.filter { it.season == null || it.season == 1 }.mapNotNullTo(hashSetOf(), Video::episode)
            var nextFree = 1
            videos.mapIndexed { index, video ->
                if (video.season != null || (!allSeasonless && video.episode == null)) video else {
                    val episode = video.episode ?: run {
                        val position = index + 1
                        val available = if (position !in reserved) position else {
                            while (nextFree in reserved) nextFree++
                            nextFree
                        }
                        reserved.add(available)
                        available
                    }
                    video.copy(season = 1, episode = episode)
                }
            }
        }
        else -> return this
    }
    return if (numbered == videos) this else copy(videos = numbered)
}

/** Earlier builds numbered completely seasonless series by row position, even for named episodes. */
internal data class FormerEpisodeNumber(val position: Int, val episode: Int)

internal fun Meta.formerDetailEpisodeNumbers(numbered: Meta): Map<String, FormerEpisodeNumber> {
    if (numbered === this || apiType != "series" || videos.any { it.season != null }) return emptyMap()
    val aliases = mutableMapOf<String, FormerEpisodeNumber>()
    val seen = mutableSetOf<String>()
    numbered.videos.forEachIndexed { index, video ->
        val position = index + 1
        val episode = video.episode
        if (!seen.add(video.id)) aliases.remove(video.id)
        else if (video.id.isNotBlank() && episode != null && episode != position) {
            aliases[video.id] = FormerEpisodeNumber(position, episode)
        }
    }
    return aliases
}

internal fun WatchProgress.withDetailEpisodeNumber(former: Map<String, FormerEpisodeNumber>): WatchProgress {
    val alias = former[videoId] ?: return this
    return if (season == 1 && episode == alias.position) copy(episode = alias.episode) else this
}

internal fun Map<Pair<Int, Int>, WatchProgress>.withDetailEpisodeNumbers(
    former: Map<String, FormerEpisodeNumber>,
): Map<Pair<Int, Int>, WatchProgress> {
    if (former.isEmpty() || isEmpty()) return this
    val result = mutableMapOf<Pair<Int, Int>, WatchProgress>()
    for ((storedKey, saved) in this) {
        val progress = saved.withDetailEpisodeNumber(former)
        val key = if (progress === saved) storedKey else 1 to progress.episode!!
        val previous = result[key]
        if (previous == null || progress.lastWatched > previous.lastWatched ||
            (progress.lastWatched == previous.lastWatched && key == storedKey)) result[key] = progress
    }
    return result
}

internal fun Set<Pair<Int, Int>>.withDetailWatchedNumbers(
    storedProgress: Map<Pair<Int, Int>, WatchProgress>,
    former: Map<String, FormerEpisodeNumber>,
): Set<Pair<Int, Int>> {
    if (former.isEmpty()) return this
    return mapTo(mutableSetOf()) { key ->
        val saved = storedProgress[key]
        val adjusted = saved?.withDetailEpisodeNumber(former)
        if (adjusted != null && adjusted !== saved) 1 to adjusted.episode!! else key
    }
}

internal fun formerStoredEpisodeKeys(
    videos: Collection<Video>,
    stored: Map<Pair<Int, Int>, WatchProgress>,
    former: Map<String, FormerEpisodeNumber>,
): List<Triple<Int, Int, String>> = videos.mapNotNull { video ->
    val alias = former[video.id] ?: return@mapNotNull null
    val saved = stored[1 to alias.position] ?: return@mapNotNull null
    if (saved.videoId == video.id && saved.withDetailEpisodeNumber(former) !== saved) {
        Triple(1, alias.position, video.id)
    } else null
}

/** The original provider can include unnumbered live streams, which remain available via defaultVideoId. */
internal fun Meta.detailEpisodes(): List<Video> = when {
    apiType.equals("tv", ignoreCase = true) -> videos.filter { it.season != null }
    videos.all { it.season == null } -> videos.mapIndexed { index, video ->
        video.copy(season = 1, episode = index + 1)
    }
    else -> videos
}

internal data class EpisodeBatchResult(val complete: Boolean, val confirmed: Set<Pair<Int, Int>>?)

/** A batch can fail after one local store committed. Only confirm states that survived the write. */
internal suspend fun persistEpisodeBatch(
    targets: Set<Pair<Int, Int>>,
    watched: Boolean,
    write: suspend () -> Unit,
    readWatched: suspend () -> Set<Pair<Int, Int>>,
): EpisodeBatchResult {
    try {
        write()
        return EpisodeBatchResult(true, targets)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        val confirmed = try {
            val stored = readWatched()
            targets.filterTo(mutableSetOf()) { (it in stored) == watched }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return EpisodeBatchResult(false, confirmed)
    }
}
