package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.streams.PlaybackAvailability
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailPlaybackActionTest {
    private val episode = Video("tt123:1:2", "Second", "2020-01-02", null, season = 1, episode = 2, overview = null)
    private val series = Meta(
        id = "tt123", type = ContentType.SERIES, name = "Series", poster = null, posterShape = PosterShape.POSTER,
        background = null, logo = null, description = null, releaseInfo = "2020", imdbRating = null,
        genres = emptyList(), runtime = null, director = emptyList(), cast = emptyList(), videos = listOf(episode),
        country = null, awards = null, language = null, links = emptyList()
    )
    private val source = Addon(
        id = "test", name = "Test", version = "1", description = null, logo = null, baseUrl = "https://example.com",
        catalogs = emptyList(), types = emptyList(), resources = listOf(AddonResource("stream", listOf("series"), listOf("tt")))
    )
    private val browsing = PlaybackAvailability(
        isLoaded = true,
        addons = listOf(source.copy(resources = listOf(AddonResource("catalog", listOf("series"), null))))
    )

    @Test fun setupOnlyAppearsAfterLoadingAndClearsWhenACompatibleSourceIsAdded() {
        assertEquals(DetailPlaybackAction.LOADING, PlaybackAvailability().detailPlaybackAction(series, episode))
        assertEquals(DetailPlaybackAction.SETUP, browsing.detailPlaybackAction(series, episode))
        val withSource = browsing.copy(addons = browsing.addons + source)
        assertEquals(DetailPlaybackAction.PLAY, withSource.detailPlaybackAction(series, episode))
        assertEquals(DetailPlaybackAction.SETUP,
            browsing.copy(addons = listOf(source.copy(enabled = false))).detailPlaybackAction(series, episode))
    }

    @Test fun configuredSourcesWithoutAMatchDoNotSendTheViewerToSetup() {
        val movieOnly = source.copy(resources = listOf(AddonResource("stream", listOf("movie"), null)))
        assertEquals(DetailPlaybackAction.NO_MATCH,
            browsing.copy(addons = listOf(movieOnly)).detailPlaybackAction(series, episode))
        assertEquals(DetailPlaybackAction.NO_MATCH,
            browsing.copy(hasEnabledServer = true).detailPlaybackAction(series, episode))
    }

    @Test fun unavailableAndUpcomingEpisodesNeverPromiseSetupOrPlayback() {
        for (availability in listOf(browsing, browsing.copy(addons = listOf(source)))) {
            assertEquals(DetailPlaybackAction.UNAVAILABLE,
                availability.detailPlaybackAction(series, episode.copy(available = false)))
            assertEquals(DetailPlaybackAction.UPCOMING,
                availability.detailPlaybackAction(series, episode.copy(released = "2099-01-01")))
        }
    }
}
