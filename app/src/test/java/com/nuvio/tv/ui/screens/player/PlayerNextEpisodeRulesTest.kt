package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.NextEpisodeThresholdMode
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNextEpisodeRulesTest {

    private fun neighborState(video: Video) = PlayerUiState(contentType = "series", currentVideoId = video.id,
        currentSeason = video.season, currentEpisode = video.episode)

    @Test fun dockArrowsCrossSeasonBoundariesInBothDirectionsAndStayWithinTheSeries() {
        val premiere = ep(1, 1)
        val finale = ep(1, 3)
        val nextSeason = ep(2, 1)
        val finalEpisode = ep(2, 2)
        val videos = listOf(nextSeason, ep(0, 2), finale, ep(0, 1), finalEpisode, premiere)
        assertEquals(EpisodeNeighbors(null, finale), neighborState(premiere).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(premiere, nextSeason), neighborState(finale).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(finale, finalEpisode), neighborState(nextSeason).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(nextSeason, null), neighborState(finalEpisode).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(ep(0, 1), null), neighborState(ep(0, 2)).resolveEpisodeNeighbors(videos))
    }

    @Test fun dockArrowsPreserveAbsoluteNumberingAndIgnoreDuplicateEpisodes() {
        val first = ep(null, 1)
        val middle = ep(null, 4)
        val duplicate = middle.copy(id = "a-second-cut")
        val last = ep(null, 7)
        val videos = listOf(ep(2, 1), last, duplicate, middle, ep(null, null), first)
        assertEquals(EpisodeNeighbors(first, last), neighborState(middle).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(null, duplicate), neighborState(first).resolveEpisodeNeighbors(videos))
        val alternateCuts = listOf(first.copy(id = ""), last.copy(available = false)) + videos
        assertEquals(EpisodeNeighbors(first, last), neighborState(middle).resolveEpisodeNeighbors(alternateCuts))
    }

    @Test fun unavailableNeighborDisablesOnlyItsOwnDirectionAndDoesNotSkipAhead() {
        val clock = Clock.fixed(Instant.parse("2025-04-03T12:00:00Z"), ZoneId.of("UTC"))
        val previous = ep(1, 1)
        val current = ep(1, 2)
        val next = ep(1, 3)
        val later = ep(1, 4)
        val state = neighborState(current)
        assertEquals(EpisodeNeighbors(previous, null),
            state.resolveEpisodeNeighbors(listOf(previous, current, next.copy(released = "2025-04-04"), later), clock))
        assertEquals(EpisodeNeighbors(null, next),
            state.resolveEpisodeNeighbors(listOf(previous.copy(available = false), current, next), clock))
    }

    @Test fun missingCurrentEpisodeMovieAndLivePlaybackHaveNoEpisodeDestinations() {
        val current = ep(1, 2)
        val videos = listOf(ep(1, 1), current, ep(1, 3))
        val state = neighborState(current)
        assertEquals(EpisodeNeighbors(ep(1, 1), ep(1, 3)),
            state.copy(currentSeason = null, currentVideoId = null).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(), state.copy(currentSeason = null, currentVideoId = null)
            .resolveEpisodeNeighbors(videos + ep(2, 2)))
        assertEquals(EpisodeNeighbors(), neighborState(ep(9, 8)).resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(), state.copy(contentType = "movie").resolveEpisodeNeighbors(videos))
        assertEquals(EpisodeNeighbors(), state.copy(isLive = true).resolveEpisodeNeighbors(videos))
    }

    @Test fun finishingTheOutgoingVideoWaitsForTheViewersEpisodeChoice() {
        val state = neighborState(ep(2, 1)).copy(
            playbackEnded = true, episodeStreamsVideo = ep(1, 3), showEpisodesPanel = true, showEpisodeStreams = true)
        assertFalse(shouldResetPostPlayStateAfterPlaybackEnded(state, hasInFlightNextEpisodeAutoPlay = false))
        assertFalse(shouldResetPostPlayStateAfterPlaybackEnded(state.copy(showEpisodeStreams = false),
            hasInFlightNextEpisodeAutoPlay = false))
        assertTrue(shouldResetPostPlayStateAfterPlaybackEnded(state.copy(showEpisodesPanel = false),
            hasInFlightNextEpisodeAutoPlay = false))
    }

    @Test fun absoluteNumberingResumesOnlyTheTargetEpisode() {
        val sample = WatchProgress(contentId = "series", contentType = "series", name = "Series", poster = null,
            backdrop = null, logo = null, videoId = "absolute-4", season = null, episode = 4,
            episodeTitle = null, position = 30_000, duration = 1_200_000, lastWatched = 10)
        assertTrue(sample.matchesAbsoluteEpisode("absolute-4", 4))
        assertFalse(sample.matchesAbsoluteEpisode("absolute-5", 5))
        assertTrue(sample.copy(episode = null).matchesAbsoluteEpisode("absolute-4", 4))
        assertFalse(sample.copy(videoId = "series", episode = null).matchesAbsoluteEpisode("series", 5))
        assertFalse(sample.copy(season = 2, videoId = "s2e4").matchesAbsoluteEpisode("absolute-4", 4))
    }

    private fun ep(season: Int?, episode: Int?, id: String = "s${season}e${episode}") =
        Video(
            id = id,
            title = id,
            released = null,
            thumbnail = null,
            season = season,
            episode = episode,
            overview = null
        )

    @Test
    fun `advances to next episode in same season`() {
        val videos = listOf(ep(1, 1), ep(1, 2), ep(1, 3))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 2)
        assertEquals("s1e3", next?.id)
    }

    @Test
    fun `crosses into next season after the season finale`() {
        val videos = listOf(ep(1, 1), ep(1, 2), ep(2, 1))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 2)
        assertEquals("s2e1", next?.id)
    }

    @Test
    fun `returns null after the very last episode`() {
        val videos = listOf(ep(1, 1), ep(1, 2))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 2)
        assertNull(next)
    }

    @Test
    fun `returns null when the current episode is not in the list`() {
        val videos = listOf(ep(1, 1), ep(1, 2))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 3, currentEpisode = 9)
        assertNull(next)
    }

    @Test
    fun `absolute numbering advances by episode when the caller has no season`() {
        // Season-less anime: the caller has no season but the meta videos still carry one.
        val videos = listOf(ep(1, 5), ep(1, 6), ep(1, 7))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = null, currentEpisode = 6)
        assertEquals("s1e7", next?.id)
    }

    @Test
    fun `absolute numbering advances when the meta videos also lack a season`() {
        val videos = listOf(ep(null, 5, "e5"), ep(null, 6, "e6"), ep(null, 7, "e7"))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = null, currentEpisode = 6)
        assertEquals("e7", next?.id)
    }

    @Test
    fun `absolute numbering returns null after the last episode`() {
        val videos = listOf(ep(null, 5, "e5"), ep(null, 6, "e6"))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = null, currentEpisode = 6)
        assertNull(next)
    }

    @Test
    fun `timestamped episode does not air early on its local release day`() {
        val eastern = ZoneId.of("America/Detroit")
        val before = Clock.fixed(Instant.parse("2026-07-15T14:59:59Z"), eastern)
        val exact = Clock.fixed(Instant.parse("2026-07-15T15:00:00Z"), eastern)

        assertFalse(PlayerNextEpisodeRules.hasEpisodeAired("2026-07-15T15:00:00Z", before))
        assertTrue(PlayerNextEpisodeRules.hasEpisodeAired("2026-07-15T15:00:00Z", exact))
    }

    private fun shouldShow(
        positionMs: Long,
        durationMs: Long,
        skipIntervals: List<SkipInterval> = emptyList(),
        mode: NextEpisodeThresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
        percent: Float = 97f,
        minutesBeforeEnd: Float = 2f
    ) = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
        positionMs = positionMs,
        durationMs = durationMs,
        skipIntervals = skipIntervals,
        thresholdMode = mode,
        thresholdPercent = percent,
        thresholdMinutesBeforeEnd = minutesBeforeEnd
    )

    private fun outro(startSec: Double, endSec: Double) =
        SkipInterval(startTime = startSec, endTime = endSec, type = "outro", provider = "introdb")

    @Test
    fun `percentage mode fires past the threshold`() {
        assertTrue(shouldShow(positionMs = 44 * 60_000L, durationMs = 45 * 60_000L))
    }

    @Test
    fun `a duration below the position does not fire in percentage mode`() {
        // 25 minutes into a 45 minute episode, player transiently reports 20 minutes.
        assertFalse(shouldShow(positionMs = 25 * 60_000L, durationMs = 20 * 60_000L))
    }

    @Test
    fun `a duration below the position does not fire in minutes mode`() {
        assertFalse(
            shouldShow(
                positionMs = 25 * 60_000L,
                durationMs = 20 * 60_000L,
                mode = NextEpisodeThresholdMode.MINUTES_BEFORE_END
            )
        )
    }

    @Test
    fun `a duration below the position does not fire with outro segments`() {
        assertFalse(
            shouldShow(
                positionMs = 25 * 60_000L,
                durationMs = 20 * 60_000L,
                skipIntervals = listOf(outro(startSec = 1_180.0, endSec = 1_200.0))
            )
        )
    }

    @Test
    fun `the end of the episode still fires within the epsilon`() {
        val durationMs = 45 * 60_000L
        assertTrue(shouldShow(positionMs = durationMs, durationMs = durationMs))
        assertTrue(shouldShow(positionMs = durationMs + 500L, durationMs = durationMs))
    }

    @Test
    fun `position beyond the epsilon does not fire`() {
        val durationMs = 45 * 60_000L
        assertFalse(shouldShow(positionMs = durationMs + 1_001L, durationMs = durationMs))
    }

    @Test
    fun `minutes mode fires inside the window`() {
        assertTrue(
            shouldShow(
                positionMs = 44 * 60_000L,
                durationMs = 45 * 60_000L,
                mode = NextEpisodeThresholdMode.MINUTES_BEFORE_END
            )
        )
    }

    @Test
    fun `an unknown duration never fires`() {
        assertFalse(shouldShow(positionMs = 25 * 60_000L, durationMs = 0L))
    }

    private fun awayFromEnd(positionMs: Long, durationMs: Long) =
        PlayerNextEpisodeRules.isAwayFromEnd(
            positionMs = positionMs,
            durationMs = durationMs,
            skipIntervals = emptyList(),
            thresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
            thresholdPercent = 97f,
            thresholdMinutesBeforeEnd = 2f
        )

    @Test
    fun `the start of a stream is away from the end`() {
        assertTrue(awayFromEnd(positionMs = 0L, durationMs = 22 * 60_000L))
    }

    @Test
    fun `mid-episode is away from the end`() {
        assertTrue(awayFromEnd(positionMs = 11 * 60_000L, durationMs = 22 * 60_000L))
    }

    @Test
    fun `the previous file's end position is not away from the end`() {
        // Stale reading after a switch: previous episode's end against a similar duration.
        assertFalse(awayFromEnd(positionMs = 22 * 60_000L, durationMs = 22 * 60_000L))
    }

    @Test
    fun `a stale position inside the card threshold is not away from the end`() {
        // Previous episode ended at 22:00; the new one reports 22:20. Before the file end, but
        // past 97%, so it must not arm.
        assertFalse(awayFromEnd(positionMs = 22 * 60_000L, durationMs = 22 * 60_000L + 20_000L))
    }

    @Test
    fun `a resume inside the card window but below completion is not away from the end`() {
        // 17:30 of a 20 minute episode is 87.5%, so it resumes, but it is inside a 3 minute window.
        assertFalse(
            PlayerNextEpisodeRules.isAwayFromEnd(
                positionMs = 17 * 60_000L + 30_000L,
                durationMs = 20 * 60_000L,
                skipIntervals = emptyList(),
                thresholdMode = NextEpisodeThresholdMode.MINUTES_BEFORE_END,
                thresholdPercent = 97f,
                thresholdMinutesBeforeEnd = 3f
            )
        )
    }

    @Test
    fun `an unknown duration is not away from the end`() {
        assertFalse(awayFromEnd(positionMs = 0L, durationMs = 0L))
    }
}
