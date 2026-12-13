package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.components.continueWatchingArtworkWidth
import com.nuvio.tv.ui.components.continueWatchingImageCacheKey
import com.nuvio.tv.ui.components.continueWatchingImageModel
import com.nuvio.tv.ui.components.continueWatchingShouldBlur
import com.nuvio.tv.ui.components.continueWatchingUsesEpisodeThumbnails
import com.nuvio.tv.ui.util.StableList
import org.junit.Assert.*
import org.junit.Test

class ModernHomePrefetchTest {
    private val density = Density(2f)
    private fun item() = ModernCarouselItem("id", "Title", null, "poster",
        HeroPreview("Title", null, null, "Movie", yearText = null, imdbText = null,
            genres = StableList(), poster = "poster", backdrop = "backdrop", imageUrl = "poster", frozenBackdropUrl = "frozen"),
        ModernPayload.Catalog("id", "id", "movie", "", "Title", null, "movie"),
        MetaPreview(id = "id", type = ContentType.MOVIE, name = "Title", poster = "poster", posterShape = PosterShape.POSTER,
            background = "backdrop", logo = null, description = null, releaseInfo = null,
            imdbRating = null, genres = emptyList(), rawPosterUrl = "original"))

    private fun spec(item: ModernCarouselItem = item(), landscape: Boolean = false, clearlogo: Boolean = false,
        expand: Boolean = false, style: ContinueWatchingCardStyle = ContinueWatchingCardStyle.CARD,
        thumbnails: Boolean = true, blur: Boolean = false) = modernHomePrefetchImage(item, density,
        landscape, clearlogo, expand, 120.dp, 180.dp, 240.dp, 135.dp,
        200.dp, 112.dp, style, thumbnails, blur)!!

    @Test fun verticalAndHorizontalCataloguePrefetchUseTheDisplayIdentity() {
        for (landscape in listOf(false, true)) for (expand in listOf(false, true)) {
            val item = item()
            val metrics = item.catalogCardMetrics(landscape, 120.dp, 180.dp, 240.dp, 135.dp)
            val display = modernHomeCardImage(modernHomeCardArtwork(item, landscape, false, expand, false),
                metrics.width, metrics.height, landscape, expand, density)
            val prefetch = spec(item, landscape = landscape, expand = expand)
            assertEquals(display, prefetch.image)
            assertEquals(display.memoryCacheKey, prefetch.memoryCacheKey)
            assertTrue(prefetch.memoryCacheKey.endsWith("_v0"))
        }
    }

    @Test fun landscapeAndClearlogoResolveRealArtworkAndFallback() {
        val custom = item().let { it.copy(metaPreview = it.metaPreview!!.copy(landscapePoster = "generated")) }
        assertEquals("generated", spec(custom, landscape = true).image.url)
        assertEquals("backdrop", spec(custom, landscape = true).image.fallbackUrl)
        assertEquals("frozen", spec(custom, landscape = true, clearlogo = true).image.url)
        assertEquals(listOf("original", "backdrop"), spec(custom, landscape = true, clearlogo = true).image.cacheKeyExtras.values.toList())
    }

    @Test fun authoredSquareShapeUsesTheDisplayedDecodeSize() {
        val square = item().let { it.copy(metaPreview = it.metaPreview!!.copy(posterShape = PosterShape.SQUARE)) }
        assertEquals(360, spec(square).image.widthPx)
        assertEquals(360, spec(square).image.heightPx)
        assertEquals(640, spec(square, expand = true).image.widthPx)
    }

    @Test fun collectionFolderKeepsItsAuthoredShapeUnderLandscapePreference() {
        val folder = item().copy(payload = ModernPayload.CollectionFolder("folder", "collection", "Collection", "folder",
            PosterShape.SQUARE, false, false, null, null, null, null, coverEmoji = "K"))
        val prefetch = spec(folder, landscape = true)
        assertEquals("poster", prefetch.image.url)
        assertEquals(360, prefetch.image.widthPx)
        assertEquals(360, prefetch.image.heightPx)
    }

    @Test fun continueWatchingStylesMatchDisplayModelDimensionsBlurAndFallbackExtras() {
        val progress = WatchProgress("series", "series", "Title", "poster", "backdrop", null, "series:1:2",
            1, 2, "Episode", 100, 1000, 0)
        val entry = ContinueWatchingItem.InProgress(progress, episodeThumbnail = "episode", originalPoster = "original")
        val item = item().copy(payload = ModernPayload.ContinueWatching(entry))
        for (style in ContinueWatchingCardStyle.entries) for (blur in listOf(false, true)) {
            val prefetch = spec(item, style = style, blur = blur)
            val thumbnails = continueWatchingUsesEpisodeThumbnails(style, true)
            val poster = style != ContinueWatchingCardStyle.CARD
            val model = continueWatchingImageModel(entry, thumbnails, poster)
            val width = with(density) { continueWatchingArtworkWidth(style, 200.dp, 112.dp).roundToPx() }
            val shouldBlur = continueWatchingShouldBlur(entry, blur, thumbnails, poster)
            assertEquals(model, prefetch.image.url)
            assertEquals(width, prefetch.image.widthPx)
            assertEquals(224, prefetch.image.heightPx)
            assertEquals(continueWatchingImageCacheKey(model, width, 224, shouldBlur), prefetch.memoryCacheKey)
            assertEquals(shouldBlur, prefetch.continueWatchingBlur)
            assertEquals(listOf("original"), prefetch.image.cacheKeyExtras.values.toList())
        }
    }

    @Test fun missingContinueWatchingArtDoesNotCreateARequest() {
        val entry = ContinueWatchingItem.InProgress(WatchProgress("id", "movie", "Title", null, null, null,
            "id", null, null, null, 10, 100, 0))
        assertNull(modernHomePrefetchImage(item().copy(payload = ModernPayload.ContinueWatching(entry)), density,
            false, false, false, 120.dp, 180.dp, 240.dp, 135.dp,
            200.dp, 112.dp, ContinueWatchingCardStyle.CARD, true, false))
    }
}
