package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.poster.patternForScreen
import com.nuvio.tv.core.poster.withCustomPosterUrl
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.*
import org.junit.Test

class HomeEnhancedArtworkTest {
    private val pattern = "https://art.invalid/{type}/{id}/{shape}.webp"
    private fun preview(type: ContentType = ContentType.MOVIE, id: String = "tmdb:603") =
        MetaPreview(id, type, name = "Source title", poster = "https://original.invalid/poster.jpg",
            posterShape = PosterShape.POSTER, background = "https://original.invalid/backdrop.jpg",
            logo = null, description = null, releaseInfo = null, imdbRating = null, genres = listOf("Drama"))
    private fun state(item: MetaPreview) = HomeCuratedRowsState(shelves = mapOf(
        "trending_movies" to HomeCuratedShelfState(HomeCuratedPhase.READY, listOf(item))))
    private fun curated(item: MetaPreview, pattern: String, cache: HomeCuratedPresentationCache = HomeCuratedPresentationCache()) =
        addHomeCuratedRows(ModernHomePresentationState(), state(item), emptyList(), true, true, cache,
            enabledIds = setOf("trending_movies"), posterPattern = pattern).rows.list.single()
    private fun image(item: ModernCarouselItem) = modernHomeCardImage(
        modernHomeCardArtwork(item, true, false, false, false), 240.dp, 135.dp, true, false, Density(2f))

    @Test fun allAddedShelvesUseTheSameTypedShapeProviderAndKeepOriginalMetadata() {
        val movie = preview()
        val series = preview(ContentType.SERIES, "tmdb:1396")
        val curated = curated(movie, pattern).items.list.single()
        val network = addHomeNetworkRow(ModernHomePresentationState(),
            HomeNetworkRailState(phase = HomeNetworkPhase.READY, items = listOf(series)), "Network", true, true, pattern)
            .rows.list.single().items.list.single()
        val genres = addHomeGenreRow(ModernHomePresentationState(),
            HomeGenreRailState(phase = HomeGenrePhase.READY, items = listOf(movie, series)), "Genre", true, true, pattern)
            .rows.list.single().items.list
        listOf(curated, network, *genres.toTypedArray()).forEach { mapped ->
            val raw = if (mapped.metaPreview!!.type == ContentType.MOVIE) movie else series
            assertEquals("https://art.invalid/${raw.apiType}/${raw.id}/landscape.webp", image(mapped).url)
            assertEquals(raw.background, image(mapped).fallbackUrl)
            assertEquals(raw.poster, mapped.metaPreview!!.rawPosterUrl)
            assertEquals(raw.genres, mapped.metaPreview!!.genres)
            assertNull("No synthetic IMDb rating is added", mapped.metaPreview!!.imdbRating)
            assertEquals(raw.id, (mapped.payload as ModernPayload.Catalog).itemId)
            assertEquals(raw.apiType, (mapped.payload as ModernPayload.Catalog).itemType)
        }
    }

    @Test fun homeScreenOptOutLeavesSourceArtAndOtherScreenPermissionIntact() {
        val gated = patternForScreen(pattern, CustomPosterScreen.HOME, setOf(CustomPosterScreen.SEARCH))
        assertEquals("", gated)
        assertEquals(pattern, patternForScreen(pattern, CustomPosterScreen.SEARCH, setOf(CustomPosterScreen.SEARCH)))
        val raw = preview()
        val result = curated(raw, gated).items.list.single()
        assertSame(raw, result.metaPreview)
        assertEquals(raw.background, image(result).url)
        assertNull(result.metaPreview!!.rawPosterUrl)
    }

    @Test fun unchangedPatternReusesRowAndCacheIdentityWhileChangesAndOptOutKeepFocusIdentity() {
        val cache = HomeCuratedPresentationCache()
        val raw = preview()
        val first = curated(raw, pattern, cache)
        val same = curated(raw, pattern, cache)
        assertSame(first, same)
        assertEquals(image(first.items.list.single()), image(same.items.list.single()))
        val changed = curated(raw, pattern.replace("art.invalid", "other.invalid"), cache)
        val off = curated(raw, "", cache)
        assertNotSame(first, changed)
        assertEquals(first.items.list.single().key, changed.items.list.single().key)
        assertEquals(first.items.list.single().payload, off.items.list.single().payload)
        assertTrue(image(changed.items.list.single()).url!!.startsWith("https://other.invalid/"))
        assertEquals(raw.background, image(off.items.list.single()).url)
        assertEquals(raw.background, image(changed.items.list.single()).fallbackUrl)
    }

    @Test fun exactProviderSourceKeepsItsOrderAndOriginalFallbackWhenAppliedAgain() {
        val raw = preview().copy(id = "tt0133093")
        val enhanced = raw.withCustomPosterUrl(pattern)
        val provider = CatalogRow("provider", "Provider", "https://provider.invalid", HOME_CATALOGS.first().url,
            "Provider row", ContentType.MOVIE, items = listOf(enhanced))
        val result = addHomeCuratedRows(ModernHomePresentationState(), HomeCuratedRowsState(), listOf(provider),
            true, true, HomeCuratedPresentationCache(), enabledIds = setOf("trending_movies"), posterPattern = pattern)
            .rows.list.single().items.list.single()
        assertEquals(enhanced, result.metaPreview)
        assertEquals(raw.poster, result.metaPreview!!.rawPosterUrl)
        assertEquals(raw.background, image(result).fallbackUrl)
    }

    @Test fun unsupportedRequiredIdKeepsRealArtWithoutManufacturingAnIdOrRating() {
        val raw = preview()
        val result = curated(raw, "https://art.invalid/{imdb_id}/{shape}.webp").items.list.single()
        assertSame(raw, result.metaPreview)
        assertEquals(raw.background, image(result).url)
        assertNull(result.metaPreview!!.imdbId)
    }

    @Test fun missingBackdropRetainsPortraitFallbackAndClearlogoNeverReusesGeneratedArt() {
        val raw = preview().copy(background = null)
        val cache = HomeCuratedPresentationCache()
        val first = curated(raw, pattern, cache).items.list.single()
        val next = curated(raw, pattern.replace("art.invalid", "other.invalid"), cache).items.list.single()
        assertEquals(raw.poster, image(first).fallbackUrl)
        assertEquals(raw.poster, image(next).fallbackUrl)
        assertEquals(listOf(raw.poster, next.metaPreview!!.poster), image(next).cacheKeyExtras.values.toList())
        val clearlogo = modernHomeCardArtwork(next, true, true, false, false,
            backdropUrl = first.heroPreview.frozenBackdropUrl)
        assertEquals("Without a true backdrop, use the preserved original portrait", raw.poster, clearlogo.url)
        assertFalse(clearlogo.url!!.contains("art.invalid"))
    }
}
