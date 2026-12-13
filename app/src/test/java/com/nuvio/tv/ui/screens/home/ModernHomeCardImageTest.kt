package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.tv.core.image.catalogCardArtwork
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.util.StableList
import org.junit.Assert.*
import org.junit.Test

class ModernHomeCardImageTest {
    private val density = Density(2f)
    private fun item() = ModernCarouselItem("id", "Title", null, "poster",
        HeroPreview("Title", null, null, "Movie", yearText = null, imdbText = null,
            genres = StableList(), poster = "poster", backdrop = "backdrop", imageUrl = "poster",
            frozenBackdropUrl = "frozen-backdrop"),
        ModernPayload.Catalog("id", "id", "movie", "", "Title", null, "movie"),
        MetaPreview("id", ContentType.MOVIE, name = "Title", poster = "poster", posterShape = PosterShape.POSTER,
            background = "original-backdrop", logo = null, description = null, releaseInfo = null,
            imdbRating = null, genres = emptyList(), rawPosterUrl = "original-poster"))

    private fun image(item: ModernCarouselItem, landscape: Boolean = false, expand: Boolean = false,
        expanded: Boolean = false, revision: Int = 0) = modernHomeCardImage(
        modernHomeCardArtwork(item, landscape, false, expand, expanded),
        120.dp, 180.dp, landscape, expand, density, revision)

    @Test fun portraitPrefetchAndDisplayShareVersionZeroIdentityAndFallbackExtras() {
        val prefetch = image(item())
        val display = image(item(), revision = 0)
        assertEquals("poster_240x360_v0", prefetch.memoryCacheKey)
        assertEquals(prefetch, display)
        assertEquals(listOf("original-poster", "original-backdrop", "backdrop"), prefetch.cacheKeyExtras.values.toList())
    }

    @Test fun landscapePrefetchUsesTheSameFrozenBackdropAsTheDisplayedCard() {
        val model = image(item(), landscape = true)
        assertEquals("frozen-backdrop", model.url)
        assertEquals("frozen-backdrop_240x360_v0", model.memoryCacheKey)
    }

    @Test fun customLandscapeArtworkRetainsItsOriginalBackdropFallback() {
        val item = item().let { it.copy(metaPreview = it.metaPreview!!.copy(landscapePoster = "custom-landscape")) }
        val model = image(item, landscape = true)
        assertEquals("custom-landscape", model.url)
        assertEquals("original-backdrop", model.fallbackUrl)
        assertEquals(listOf("original-backdrop", "original-poster", "poster", "backdrop"), model.cacheKeyExtras.values.toList())
    }

    @Test fun expansionKeepsMaximumDecodeSizeBeforeAndAfterFocusWithoutChangingArtworkPriority() {
        val collapsed = image(item(), expand = true)
        val expanded = image(item(), expand = true, expanded = true)
        assertEquals(640, collapsed.widthPx)
        assertEquals(collapsed.widthPx, expanded.widthPx)
        assertEquals(collapsed.heightPx, expanded.heightPx)
        assertEquals("poster", collapsed.url)
        assertEquals("backdrop", expanded.url)
    }

    @Test fun revalidationChangesOnlyVersionWhileKeepingDecodeAndFallbackSemantics() {
        val before = image(item())
        val after = image(item(), revision = 2)
        assertEquals(before.copy(revision = 2), after)
        assertEquals("poster_240x360_v2", after.memoryCacheKey)
        assertEquals(before.cacheKeyExtras, after.cacheKeyExtras)
    }

    @Test fun clearlogoModeIgnoresCustomLandscapeButKeepsRealBackdrop() {
        val item = item().let { it.copy(metaPreview = it.metaPreview!!.copy(landscapePoster = "custom-landscape")) }
        val artwork = modernHomeCardArtwork(item, true, true, false, false)
        assertEquals("frozen-backdrop", artwork.url)
        assertEquals("original-poster", artwork.fallbackUrl)
    }

    @Test fun wideLandscapeCardsRequestOnlyTheTmdbPixelsTheyCanDisplay() {
        val prefix = "https://image.tmdb.org/t/p/"
        fun card(width: Int, url: String) = modernHomeCardImage(ModernHomeCardArtwork(listOf(url)),
            width.dp, 95.dp, useLandscapeOverlayTreatment = true, expandEnabled = false, density = Density(4f))
        val small = prefix + "w300/scene.jpg"
        assertEquals(small, card(120, small).url)
        val native = card(172, small)
        assertEquals(prefix + "w780/scene.jpg", native.url)
        assertEquals(listOf(small), native.fallbackUrls)
        assertEquals(688, native.widthPx)
        assertEquals(380, native.heightPx)
        assertEquals(prefix + "w780/scene.jpg_688x380_v0", native.memoryCacheKey)
        assertEquals(prefix + "w1280/scene.jpg", card(220, prefix + "original/scene.jpg").url)
        val signed = small + "?token=fixture"
        assertEquals(signed, card(172, signed).url)
        val custom = "https://cdn.example/landscape/series.jpg"
        assertEquals(custom, card(172, custom).url)
    }

    @Test fun blankOrPlaceholderPosterFallsThroughToArtworkForThatSameTitle() {
        val base = item()
        val sparse = base.copy(imageUrl = " ", heroPreview = base.heroPreview.copy(poster = "", backdrop = null),
            metaPreview = base.metaPreview!!.copy(poster = "placeholder://empty", rawPosterUrl = null,
                background = "  own-backdrop  "))
        assertEquals(listOf("own-backdrop"), modernHomeCardArtwork(sparse, false, false, false, false).urls)
        assertEquals(listOf("own-backdrop"), sparse.metaPreview!!.catalogCardArtwork(false, true))
    }
}
