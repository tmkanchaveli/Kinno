package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeContentModeTest {
    private fun mode(state: HomeUiState, curated: Boolean) = homeContentMode(state, curated, "No addons", "No catalogs")

    @Test fun publicShelvesRemainReachableWithoutAddonsAndWhenAddonDiscoveryFails() {
        val ready = HomeUiState(layoutPreferencesReady = true, isLoading = false, installedAddonsCount = 0)
        listOf(null, "No addons", "No catalogs", "Network error").forEach { error ->
            assertEquals(HomeContentMode.CONTENT, mode(ready.copy(error = error), true))
        }
        assertEquals(HomeContentMode.CONTENT, mode(ready.copy(isLoading = true), true))
    }

    @Test fun existingLayoutsKeepTheirAddonFailureAndEmptyStates() {
        val ready = HomeUiState(layoutPreferencesReady = true, isLoading = false)
        assertEquals(HomeContentMode.NO_ADDONS, mode(ready.copy(error = "No addons"), false))
        assertEquals(HomeContentMode.NO_CATALOGS, mode(ready.copy(error = "No catalogs"), false))
        assertEquals(HomeContentMode.ERROR, mode(ready.copy(error = "Network error"), false))
        assertEquals(HomeContentMode.EMPTY, mode(ready, false))
        assertEquals(HomeContentMode.WAITING, mode(ready.copy(isLoading = true), false))
    }

    @Test fun profileLayoutPreferencesStillResolveBeforeAnyShelfAppears() {
        assertEquals(HomeContentMode.WAITING, mode(HomeUiState(layoutPreferencesReady = false), true))
    }

    @Test fun resolvedCatalogSetupDoesNotWaitForAnInstalledAddonOrAFullShelf() {
        for (layout in listOf(HomeLayout.CLASSIC, HomeLayout.GRID)) {
            val ready = HomeUiState(homeLayout = layout, layoutPreferencesReady = true, isLoading = false)
            val noSources = ready.copy(error = "No addons")
            assertTrue(homeCatalogStartupReady(noSources, initialCwResolved = true))
            assertTrue(homeCatalogStartupReady(ready.copy(error = "No catalogs", installedAddonsCount = 1), true))
            assertTrue(homeCatalogStartupReady(noSources.copy(continueWatchingEnabled = false), false))
            assertFalse(homeCatalogStartupReady(noSources, initialCwResolved = false))
            assertFalse(homeCatalogStartupReady(noSources.copy(isLoading = true), true))
            assertFalse(homeCatalogStartupReady(noSources.copy(layoutPreferencesReady = false), true))
            assertFalse(homeCatalogStartupReady(ready, initialCwResolved = true))
            assertFalse(homeCatalogStartupReady(noSources.copy(homeLayout = HomeLayout.MODERN), true))
        }
    }

    @Test fun historyAndCollectionsRemainAccessibleWithoutCatalogs() {
        val item = ContinueWatchingItem.InProgress(
            WatchProgress(
                contentId = "film", contentType = "movie", name = "Film", videoId = "film",
                poster = null, backdrop = null, logo = null, season = null, episode = null,
                episodeTitle = null, position = 500, duration = 1000, lastWatched = 1
            )
        )
        val ready = HomeUiState(homeLayout = HomeLayout.GRID, layoutPreferencesReady = true, isLoading = false)
        val watching = ready.copy(continueWatchingItems = listOf(item))
        val upcoming = ready.copy(upcomingItems = listOf(item))
        val collection = ready.copy(homeRows = listOf(HomeRow.CollectionRow(Collection("collection", "Collection"))))
        for (state in listOf(watching, upcoming, collection)) {
            assertTrue(homeCatalogStartupReady(state, initialCwResolved = true))
            for (error in listOf(null, "No addons", "No catalogs", "Network error")) {
                assertEquals(HomeContentMode.CONTENT, mode(state.copy(error = error), false))
            }
        }
        assertEquals(HomeContentMode.NO_ADDONS, mode(watching.copy(continueWatchingEnabled = false, error = "No addons"), false))
        assertEquals(HomeContentMode.EMPTY, mode(upcoming.copy(continueWatchingEnabled = false), false))
    }

    @Test fun onlyVisibleHeroContentCanReplaceSetup() {
        val preview = MetaPreview(
            id = "film", type = ContentType.MOVIE, name = "Film", poster = null, posterShape = PosterShape.POSTER,
            background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList()
        )
        val state = HomeUiState(homeLayout = HomeLayout.CLASSIC, layoutPreferencesReady = true,
            isLoading = false, heroItems = listOf(preview), error = "No catalogs")
        assertEquals(HomeContentMode.CONTENT, mode(state, false))
        assertEquals(HomeContentMode.NO_CATALOGS, mode(state.copy(heroSectionEnabled = false), false))
    }
}
