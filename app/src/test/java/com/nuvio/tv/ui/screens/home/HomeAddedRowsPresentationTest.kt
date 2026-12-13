package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class HomeAddedRowsPresentationTest {
    private fun meta(id: String = "tmdb:7", type: ContentType = ContentType.MOVIE) = MetaPreview(
        id, type, name = "Source", poster = "https://source.invalid/poster.jpg", posterShape = PosterShape.POSTER,
        background = "https://source.invalid/backdrop.jpg", logo = null, description = "Original",
        releaseInfo = "2024", imdbRating = 7.8f, genres = listOf("Drama"))
    private fun row(key: String) = HeroCarouselRow(key, key, 0, StableList())
    private fun base(vararg rows: HeroCarouselRow) = ModernHomePresentationState(rows.toList().asStable(), buildCarouselRowLookups(rows.toList()))
    private fun network() = buildHomeNetworkRow(HomeNetworkRailState(items = listOf(meta("tmdb:8", ContentType.SERIES))), "Network", false, true)
    private fun genre() = buildHomeGenreRow(HomeGenreRailState(items = listOf(meta())), "Genre", false, true)

    @Test fun exactInsertionKeepsOriginalObjectsAndFinalIndices() {
        val a = row("addon-a"); val cw = row(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val anime = row(HOME_CURATED_PREFIX + "trending_anime"); val b = row("addon-b")
        val n = network(); val g = genre()
        val result = assembleAddedHomePresentation(base(a, cw, anime, b), n, g, null)
        val expected = listOf(a, cw, n, g, anime, b)
        assertEquals(expected, result.rows.list)
        expected.forEachIndexed { i, r ->
            assertSame(r, result.rows.list[i]); assertSame(r, result.lookups.rowByKey.map[r.key])
            assertEquals(i, result.lookups.rowIndexByKey.map[r.key])
        }
    }

    @Test fun absentRowsAndNoContinueWatchingUseOriginalFallbackPositions() {
        val a = row("addon"); val b = base(a); val n = network(); val g = genre()
        assertEquals(listOf(n, g, a), assembleAddedHomePresentation(b, n, g, null).rows.list)
        assertEquals(listOf(g, a), assembleAddedHomePresentation(b, null, g, null).rows.list)
        val cw = row(MODERN_CONTINUE_WATCHING_ROW_KEY)
        assertEquals(listOf(cw, g, a), assembleAddedHomePresentation(base(cw, a), null, g, null).rows.list)
        assertEquals(listOf(n, a), assembleAddedHomePresentation(b, n, null, null).rows.list)
        assertSame(b, assembleAddedHomePresentation(b, null, null, null))
    }

    @Test fun defaultMissingKeyPrioritizesDiscoveryAndRetainsSetupAndCustomOrder() {
        val catalog = row(HOME_CURATED_PREFIX + "trending_anime")
        val addon = row("installed-addon")
        val cw = row(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val network = network()
        val genre = genre()
        val base = base(cw, catalog, addon)
        val guest = assembleAddedHomePresentation(base, network, genre, HomeCustomizationPreferences(), needsDiscoverySetup = true)
        assertEquals(listOf(cw, catalog, addon, network, genre), guest.rows.list)
        assertEquals(1, guest.lookups.rowIndexByKey.map[catalog.key])
        val custom = HomeCustomizationPreferences(sectionOrder = listOf(genre.key, network.key, catalog.key))
        assertEquals(listOf(cw, genre, network, catalog, addon),
            assembleAddedHomePresentation(base, network, genre, custom, needsDiscoverySetup = true).rows.list)
    }

    @Test fun explicitEmptyCustomizationStillDiffersFromNoCustomization() {
        val a = row("addon"); val cw = row(MODERN_CONTINUE_WATCHING_ROW_KEY); val n = network(); val g = genre()
        val b = base(a, cw)
        assertEquals(listOf(a, cw, n, g), assembleAddedHomePresentation(b, n, g, null).rows.list)
        assertEquals(listOf(cw, n, g, a), assembleAddedHomePresentation(b, n, g, HomeCustomizationPreferences()).rows.list)
    }

    @Test fun orderAndAllHiddenRemoveLookupResidueWithoutCopyingBaseRows() {
        val cw = row(MODERN_CONTINUE_WATCHING_ROW_KEY); val addon = row("addon")
        val b = base(addon, cw); val n = network(); val g = genre()
        val reordered = assembleAddedHomePresentation(b, n, g,
            HomeCustomizationPreferences(sectionOrder = listOf(HOME_GENRE_ROW_KEY, HOME_NETWORK_ROW_KEY)))
        assertEquals(listOf(cw, g, n, addon), reordered.rows.list)
        val hidden = assembleAddedHomePresentation(b, n, g,
            HomeCustomizationPreferences(hiddenSections = HOME_ADDED_SECTION_KEYS.toSet()))
        assertEquals(listOf(cw, addon), hidden.rows.list)
        assertSame(cw, hidden.rows.list[0]); assertSame(addon, hidden.rows.list[1])
        assertEquals(setOf(cw.key, addon.key), hidden.lookups.activeRowKeys.set)
        assertTrue(hidden.lookups.activeCatalogItemIds.set.isEmpty())
        assertFalse(hidden.lookups.rowByKey.map.containsKey(n.key)); assertFalse(hidden.lookups.rowByKey.map.containsKey(g.key))
    }

    @Test fun mixedNumericNamespacesKeepLiteralCatalogAndDetailIdentities() {
        val result = buildHomeGenreRow(HomeGenreRailState(items = listOf(meta(), meta(type = ContentType.SERIES))), "Genre", false, true)
        assertEquals(-3, result.globalRowIndex); assertNull(result.apiType)
        assertEquals(listOf("catalog_kinno_genres_0_0_movie_genre_28_tmdb:7_0",
            "catalog_kinno_genres_0_0_series_genre_28_tmdb:7_0"), result.items.list.map { it.key })
        val payloads = result.items.list.map { it.payload as ModernPayload.Catalog }
        assertEquals(listOf("movie", "series"), payloads.map { it.itemType })
        assertEquals(listOf("kinno_genres_0_0_movie_genre_28::tmdb:7", "kinno_genres_0_0_series_genre_28::tmdb:7"), payloads.map { it.focusKey })
        assertEquals(listOf("movie", "series"), payloads.map { it.trailerApiType })
        assertEquals(listOf("movie:tmdb:7", "series:tmdb:7"),
            assembleAddedHomePresentation(base(), null, result, null).lookups.itemIdentitiesByRow.map[result.key]!!.list)
    }

    @Test fun networkContractKeepsOriginalNegativeIndexAndSeriesCatalog() {
        val n = network()
        assertEquals(-2, n.globalRowIndex); assertEquals("series", n.apiType)
        assertEquals("catalog_nuviofork_tmdb_0_0_series_network_213_tmdb:8_0", n.items.list.single().key)
        assertEquals("nuviofork_tmdb_0_0_series_network_213::tmdb:8", (n.items.list.single().payload as ModernPayload.Catalog).focusKey)
    }

    @Test fun customArtworkRetainsSourceMetadataFallbackAndPayload() {
        val raw = meta(); val state = HomeGenreRailState(items = listOf(raw))
        val enhanced = buildHomeGenreRow(state, "Genre", true, true, "https://art.invalid/{type}/{id}/{shape}.webp").items.list.single()
        val plain = buildHomeGenreRow(state, "Genre", true, true).items.list.single()
        assertEquals("https://art.invalid/movie/tmdb:7/landscape.webp", enhanced.imageUrl)
        assertEquals(raw.poster, enhanced.metaPreview!!.rawPosterUrl)
        assertEquals(raw.background, enhanced.heroPreview.frozenBackdropUrl)
        assertEquals(raw.description, enhanced.heroPreview.description); assertEquals(raw.genres, enhanced.heroPreview.genres.list)
        assertEquals(plain.key, enhanced.key); assertEquals(plain.payload, enhanced.payload)
    }

    @Test fun builderKeepsExistingDefaultLocaleRatingFormatting() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("7,8", genre().items.list.single().heroPreview.imdbText)
        } finally { Locale.setDefault(old) }
    }
}
