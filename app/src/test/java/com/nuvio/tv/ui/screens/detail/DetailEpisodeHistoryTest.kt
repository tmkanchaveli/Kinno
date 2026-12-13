package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.RandomEpisodePicker
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class DetailEpisodeHistoryTest {
    private val first = 0 to 1
    private val second = 0 to 2
    private val targets = setOf(first, second)

    @Test fun specialsWithAnOmittedSeasonUseTheSameHistoryKeysAsExplicitSeasonZero() {
        val meta = meta(ContentType.TV,
            video("omitted", null, 1), video("explicit", 0, 2), video("epg", null, null)
        ).withDetailEpisodeNumbers()
        val specials = meta.detailEpisodes().filter { it.season == 0 }
        assertEquals(listOf("omitted", "explicit"), specials.map(Video::id))
        assertEquals(targets, specials.map { it.season!! to it.episode!! }.toSet())
        assertEquals(specials, meta.episodesForNextToWatch())
        assertEquals("epg", meta.videos.last().id)
    }

    @Test fun seasonlessRowsKeepTheirProviderNumberAcrossResumeNextShuffleAndHistory() {
        val provider = meta(ContentType.SERIES, video("a", null, 13), video("b", null, 14))
        val detail = provider.withDetailEpisodeNumbers()
        assertSame(detail, detail.withDetailEpisodeNumbers())
        val rows = detail.detailEpisodes()
        assertEquals(listOf(1 to 13, 1 to 14), rows.map { it.season to it.episode })
        val former = provider.formerDetailEpisodeNumbers(detail)
        val saved = progress("a", 1)
        val stored = mapOf((1 to 1) to saved)
        val adjusted = stored.withDetailEpisodeNumbers(former)
        val watched = setOf(1 to 1).withDetailWatchedNumbers(stored, former)
        assertEquals(setOf(1 to 13), watched)
        assertEquals(rows[1], detail.episodesForNextToWatch().nextUnwatchedAfter(0, adjusted, watched))
        assertEquals(rows[1], RandomEpisodePicker(detail, watched, adjusted).pick(false))
        val resumed = saved.withDetailEpisodeNumber(former)
        val resume = NextToWatch(resumed, true, resumed.videoId, resumed.season, resumed.episode, "Resume")
        assertEquals(rows[0], resolveHeroPlaybackVideo(detail, resume, rows))
        assertEquals(13, resumed.episode)
        assertEquals(listOf(Triple(1, 1, "a")), formerStoredEpisodeKeys(rows, stored, former))
        // A different provider's video at that ordinal is not evidence for a removal.
        assertTrue(formerStoredEpisodeKeys(rows, mapOf((1 to 1) to progress("different", 1)), former).isEmpty())
        assertEquals(setOf(1 to 1), setOf(1 to 1).withDetailWatchedNumbers(emptyMap(), former))
        val current = progress("a", 13).copy(lastWatched = 99)
        assertEquals(mapOf((1 to 13) to current), (stored + ((1 to 13) to current)).withDetailEpisodeNumbers(former))
    }

    @Test fun unnumberedRowsNeverClaimANumberThatTheProviderUsesLater() {
        val provider = meta(ContentType.SERIES, video("missing", null, null), video("one", null, 1), video("two", null, 2))
        assertEquals(listOf(3, 1, 2), provider.withDetailEpisodeNumbers().videos.map(Video::episode))
        val plain = meta(ContentType.SERIES, video("a", null, null), video("b", null, null))
        assertEquals(listOf(1, 2), plain.withDetailEpisodeNumbers().videos.map(Video::episode))
        val mixed = meta(ContentType.SERIES, video("special", 0, 1), video("regular", null, 13), video("extra", null, null))
        assertEquals(listOf(0 to 1, 1 to 13, null to null), mixed.withDetailEpisodeNumbers().videos.map { it.season to it.episode })
        val ordinary = meta(ContentType.SERIES, video("one", 1, 1), video("two", 2, 1))
        assertSame(ordinary, ordinary.withDetailEpisodeNumbers())
    }

    @Test fun bulkFailureBeforeWritingDoesNotReportThatAllEpisodesWereSaved() = runTest {
        val result = persistEpisodeBatch(targets, true, { throw IOException() }, { emptySet() })
        assertFalse(result.complete)
        assertEquals(emptySet<Pair<Int, Int>>(), result.confirmed)
    }

    @Test fun partialUnmarkKeepsOnlyTheConfirmedRemoval() = runTest {
        val stored = targets.toMutableSet()
        val result = persistEpisodeBatch(targets, false, {
            stored.remove(first)
            throw IOException()
        }, { stored })
        assertFalse(result.complete)
        assertEquals(setOf(first), result.confirmed)
    }

    @Test fun unreadableStorageCantConfirmAPartialWriteAndCancellationPropagates() = runTest {
        val result = persistEpisodeBatch(targets, true, { throw IOException() }, { throw IOException() })
        assertFalse(result.complete)
        assertNull(result.confirmed)
        try {
            persistEpisodeBatch(targets, true, { throw CancellationException() }, { error("should not read") })
            fail("cancelled writes must propagate")
        } catch (_: CancellationException) {}
    }

    private fun video(id: String, season: Int?, episode: Int?) =
        Video(id, id, null, null, season = season, episode = episode, overview = null)

    private fun progress(id: String, episode: Int) = WatchProgress(
        "show", "series", "Show", null, null, null, id, 1, episode,
        null, 10, 100, 1, progressPercent = 10f,
    )

    private fun meta(type: ContentType, vararg videos: Video) = Meta(
        id = "show", type = type, name = "Show", poster = null, posterShape = PosterShape.POSTER,
        background = null, logo = null, description = null, releaseInfo = null, imdbRating = null,
        genres = emptyList(), runtime = null, director = emptyList(), cast = emptyList(),
        videos = videos.toList(), country = null, awards = null, language = null, links = emptyList(),
    )
}
