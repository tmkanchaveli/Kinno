package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** Observe the actual production remember block and real rail; no HTTP, profiles or playback. */
@RunWith(AndroidJUnit4::class)
class HomeAddedRowsObservationTest {
    @get:Rule val compose = createComposeRule()
    private fun meta(id: String, type: ContentType = ContentType.MOVIE) = MetaPreview(
        id, type, name = id, poster = null, posterShape = PosterShape.POSTER, background = null,
        logo = null, description = null, releaseInfo = null, imdbRating = 7.8f, genres = emptyList())
    private val ordinary = HeroCarouselRow("addon", "Addon", 0, StableList())
    private fun cw(episode: Int): HeroCarouselRow {
        val item = ContinueWatchingItem.NextUp(NextUpInfo("cw", "series", "CW", null, null, null,
            "cw:1:$episode", 1, episode, "Episode $episode", thumbnail = null, lastWatched = 0, sortTimestamp = 0))
        val card = buildCatalogItem(meta("cw", ContentType.SERIES),
            CatalogRow("fixture", "Fixture", "", "cw", "CW", ContentType.SERIES, items = emptyList()), false, 0)
            .copy(key = "cw-fixture", payload = ModernPayload.ContinueWatching(item))
        return HeroCarouselRow(MODERN_CONTINUE_WATCHING_ROW_KEY, "CW", -1, listOf(card).asStable())
    }
    private fun makeBase(episode: Int): ModernHomePresentationState {
        val rows = listOf(cw(episode), ordinary)
        return ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
    }
    private var base by mutableStateOf(makeBase(1))
    private var network by mutableStateOf(HomeNetworkRailState(phase = HomeNetworkPhase.READY,
        items = listOf(meta("network-a", ContentType.SERIES))))
    private var genre by mutableStateOf(HomeGenreRailState(phase = HomeGenrePhase.READY, items = listOf(meta("genre-a"))))
    private var customization by mutableStateOf(HomeCustomizationPreferences())
    private var networkTitle by mutableStateOf("Network")
    private var genreTitle by mutableStateOf("Genre")
    private var landscape by mutableStateOf(false)
    private var showRatings by mutableStateOf(true)
    private var posterPattern by mutableStateOf("")
    private var latest: ModernHomePresentationState? = null
    private val consumed = mutableListOf<Long>()
    private fun nRow() = latest!!.lookups.rowByKey.map.getValue(HOME_NETWORK_ROW_KEY)
    private fun gRow() = latest!!.lookups.rowByKey.map.getValue(HOME_GENRE_ROW_KEY)

    private fun show(showGenre: Boolean = false, renderRail: Boolean = true) {
        compose.setContent {
            NuvioTheme {
                val presentation = rememberAddedHomePresentation(base, network, genre, customization,
                    networkTitle, genreTitle, landscape, showRatings, posterPattern)
                // Observe the actual returned reference. Strong skipping otherwise
                // memoizes this callback by structural model equality and retains
                // the previous, equal profile's presentation inside the test.
                val observation = arrayOf(presentation)
                SideEffect { latest = observation[0] }
                val binding = if (showGenre) {
                    HomeGenreRailBinding(genre, {}, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {},
                        onReturnFocusConsumed = { nonce -> consumed += nonce; genre = genre.copy(returnFocusRequest = 0) }).asTabRailBinding()
                } else HomeNetworkRailBinding(network, {}, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {})
                val key = if (showGenre) HOME_GENRE_ROW_KEY else HOME_NETWORK_ROW_KEY
                Column(Modifier.width(640.dp)) {
                    if (!renderRail) BasicText("Observe production model")
                    else HomeNetworkRail(binding, presentation.lookups.rowByKey.map.getValue(key), remember { FocusRequester() },
                        { true }, { false }, {}, {}, { _, _ -> }, { _, _, _ -> }, 110.dp, 165.dp, 12.dp, false, true, false,
                        tabs = if (showGenre) HOME_GENRE_TABS else HOME_NETWORKS,
                        tagPrefix = if (showGenre) "genre" else "network", activateOnComposition = false,
                        loadingMessage = if (showGenre) "Actual genre loading" else "Actual network loading")
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun unrelatedPublicationAndStatusChangesRetainRowsWhileRealStatusStaysLive() {
        show()
        val initialNetwork = nRow(); val initialGenre = gRow()
        compose.runOnIdle {
            network = network.copy(phase = HomeNetworkPhase.LOADING)
            genre = genre.copy(items = listOf(meta("genre-b")))
        }
        compose.onNodeWithText("Actual network loading").assertIsDisplayed()
        compose.runOnIdle {
            assertSame(initialNetwork, nRow()); assertNotSame(initialGenre, gRow())
        }
        val currentGenre = gRow()
        compose.runOnIdle {
            network = network.copy(phase = HomeNetworkPhase.READY, items = listOf(meta("network-b", ContentType.SERIES)))
            genre = genre.copy(hasMore = true, returnFocusRequest = 17)
        }
        compose.onNodeWithText("Actual network loading").assertDoesNotExist()
        compose.runOnIdle { assertSame(currentGenre, gRow()); assertNotSame(initialNetwork, nRow()) }
    }

    @Test fun genrePhaseAndReturnNonceRemainLiveWithoutRemappingGenre() {
        show(showGenre = true)
        val initialGenre = gRow()
        compose.runOnIdle {
            genre = genre.copy(phase = HomeGenrePhase.LOADING, hasMore = true, returnFocusRequest = 23)
            network = network.copy(items = listOf(meta("network-b", ContentType.SERIES)))
        }
        compose.onNodeWithText("Actual genre loading").assertIsDisplayed()
        compose.runOnIdle {
            assertSame(initialGenre, gRow())
            assertEquals(listOf(23L), consumed)
            assertEquals(0L, genre.returnFocusRequest)
        }
    }

    @Test fun equalPublicMetadataStillGetsNewProfileOwnedInstancesAndUnrelatedPreferencesDoNot() {
        show()
        val firstNetwork = nRow(); val firstGenre = gRow()
        compose.runOnIdle { network = network.copy(profileId = 2); genre = genre.copy(profileId = 2) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertNotSame(firstNetwork, nRow()); assertNotSame(firstGenre, gRow())
            assertEquals(firstNetwork, nRow()); assertEquals(firstGenre, gRow())
            assertSame(ordinary, latest!!.lookups.rowByKey.map.getValue("addon"))
        }
        val presentation = latest
        compose.runOnIdle { customization = customization.copy(hiddenNetworks = setOf(13), networkOrder = HOME_NETWORKS.map { it.id }.reversed()) }
        compose.waitForIdle()
        compose.runOnIdle { assertSame(presentation, latest) }
    }

    @Test fun updatedContinueWatchingIdentityRebuildsLookupsButKeepsMappedEntityRows() {
        show()
        val n = nRow(); val g = gRow()
        val oldIdentity = latest!!.lookups.itemIdentitiesByRow.map.getValue(MODERN_CONTINUE_WATCHING_ROW_KEY).list.single()
        compose.runOnIdle { base = makeBase(2) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertSame(n, nRow()); assertSame(g, gRow())
            val identity = latest!!.lookups.itemIdentitiesByRow.map.getValue(MODERN_CONTINUE_WATCHING_ROW_KEY).list.single()
            assertNotEquals(oldIdentity, identity)
            assertSame(base.rows.list.first(), latest!!.lookups.rowByKey.map.getValue(MODERN_CONTINUE_WATCHING_ROW_KEY))
        }
    }
    @Test fun consumedInputsRefreshCatalogIdentityTitlesArtworkAndActualFormatterLocale() {
        // Observe the real production helper without mounting AsyncImage: synthetic
        // artwork URLs must never become network requests in this model test.
        val originalLocale = Locale.getDefault()
        try {
            show(renderRail = false)
            compose.runOnIdle {
                network = network.copy(network = HOME_NETWORKS[1])
                genre = genre.copy(genre = HOME_GENRES[1])
            }
            compose.waitForIdle()
            compose.runOnIdle {
                assertTrue((nRow().items.list.single().payload as ModernPayload.Catalog).focusKey.contains("network_2739::"))
                assertTrue((gRow().items.list.single().payload as ModernPayload.Catalog).focusKey.contains("genre_12::"))
                networkTitle = "Networks revised"; genreTitle = "Genres revised"
                landscape = true; showRatings = false
                posterPattern = "https://art.invalid/{type}/{id}/{shape}.webp"
            }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals("Networks revised", nRow().title); assertEquals("Genres revised", gRow().title)
                assertEquals("https://art.invalid/series/network-a/landscape.webp", nRow().items.list.single().imageUrl)
                assertEquals("https://art.invalid/movie/genre-a/landscape.webp", gRow().items.list.single().imageUrl)
                Locale.setDefault(Locale.GERMANY)
                // A nonconsumed status change schedules observation; the actual
                // changed formatter locale must independently invalidate mapping.
                network = network.copy(phase = HomeNetworkPhase.ERROR)
            }
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals("7,8", nRow().items.list.single().heroPreview.imdbText)
                assertEquals("7,8", gRow().items.list.single().heroPreview.imdbText)
            }
        } finally { Locale.setDefault(originalLocale) }
    }

}
