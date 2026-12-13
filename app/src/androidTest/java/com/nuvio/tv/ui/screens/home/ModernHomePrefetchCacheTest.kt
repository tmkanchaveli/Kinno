package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.imageLoader
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.nuvio.tv.core.image.CustomPosterFallbackInterceptor
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.util.StableList
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The production lookahead helper warms a real Coil decode, then display must hit memory. */
@RunWith(AndroidJUnit4::class)
class ModernHomePrefetchCacheTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun item(url: String) = ModernCarouselItem("fixture", "Fixture", null, url,
        HeroPreview("Fixture", null, null, "Movie", yearText = null, imdbText = null,
            genres = StableList(), poster = url, backdrop = url, imageUrl = url, frozenBackdropUrl = url),
        ModernPayload.Catalog("fixture", "fixture", "movie", "", "Fixture", null, "movie"),
        MetaPreview(id = "fixture", type = ContentType.MOVIE, name = "Fixture", poster = url,
            posterShape = PosterShape.POSTER, background = url, logo = null, description = null,
            releaseInfo = null, imdbRating = null, genres = emptyList(), rawPosterUrl = url))

    private fun prefetch(item: ModernCarouselItem, landscape: Boolean = false) = modernHomePrefetchImage(item,
        Density(1f), landscape, false, false, 48.dp, 72.dp, 96.dp, 54.dp,
        96.dp, 54.dp, ContinueWatchingCardStyle.CARD, true, false)!!

    private fun fixture(): String {
        val file = File(context.cacheDir, "prefetch-${System.nanoTime()}.png")
        val bitmap = Bitmap.createBitmap(96, 144, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(30, 70, 100))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file.toURI().toString()
    }

    @Test fun portraitAndLandscapeLookaheadAreActualMemoryHitsOnDisplay() = runBlocking {
        val loader = ImageLoader.Builder(context).build()
        try {
            for (landscape in listOf(false, true)) {
                val item = item(fixture())
                val spec = prefetch(item, landscape)
                prefetchModernHomeImage(loader, context, spec)
                val display = modernHomeCardImage(modernHomeCardArtwork(item, landscape, false, false, false),
                    if (landscape) 96.dp else 48.dp, if (landscape) 54.dp else 72.dp,
                    landscape, false, Density(1f))
                val result = loader.execute(display.request(context)!!)
                assertTrue(result.toString(), result is SuccessResult)
                assertEquals(DataSource.MEMORY_CACHE, (result as SuccessResult).dataSource)
            }
        } finally { loader.shutdown() }
    }

    @Test fun customFallbackRequestUsesTheSameMemoryIdentityWhenShown() = runBlocking {
        val original = fixture()
        val missing = File(context.cacheDir, "missing-prefetch-${System.nanoTime()}.png").toURI().toString()
        val item = item(original).let { it.copy(metaPreview = it.metaPreview!!.copy(landscapePoster = missing)) }
        val loader = ImageLoader.Builder(context).components { add(CustomPosterFallbackInterceptor()) }.build()
        try {
            val spec = prefetch(item, landscape = true)
            prefetchModernHomeImage(loader, context, spec)
            val display = modernHomeCardImage(modernHomeCardArtwork(item, true, false, false, false),
                96.dp, 54.dp, true, false, Density(1f))
            val result = loader.execute(display.request(context)!!)
            assertTrue(result.toString(), result is SuccessResult)
            assertEquals(DataSource.MEMORY_CACHE, (result as SuccessResult).dataSource)
        } finally { loader.shutdown() }
    }

    @Test fun startupRailWarmsTwoDisplayRequestsBeforeItBecomesVisible() {
        val loader = context.imageLoader
        val images = List(4) { prefetch(item(fixture())) }
        val keys = images.map { MemoryCache.Key(it.memoryCacheKey, it.image.cacheKeyExtras) }
        compose.setContent {
            CompositionLocalProvider(LocalPrimaryPageActive provides true) {
                val row = rememberLazyListState()
                HomeCarouselRail(row, 0.dp, images.size, imageAt = images::get,
                    rowVisible = { false }, warmLeadingCards = true) { modifier ->
                    LazyRow(state = row, modifier = modifier) {
                        items(images.size) { Spacer(Modifier.size(48.dp, 72.dp)) }
                    }
                }
            }
        }
        compose.waitUntil(5_000) { keys.take(2).all { loader.memoryCache?.get(it) != null } }
        assertTrue(keys.drop(2).none { loader.memoryCache?.get(it) != null })
        val display = runBlocking { loader.execute(images.first().request(context)!!) }
        assertEquals(DataSource.MEMORY_CACHE, (display as SuccessResult).dataSource)
    }

    @Test fun hidingRetainedHomeCancelsItsInFlightPrefetch() {
        val started = AtomicBoolean()
        val cancelled = AtomicBoolean()
        val active = mutableStateOf(true)
        val loader = ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    started.set(true)
                    try { awaitCancellation() } finally { cancelled.set(true) }
                }
            })
        }.build()
        val spec = prefetch(item("https://example.invalid/never-requested.png"))
        try {
            compose.setContent {
                CompositionLocalProvider(LocalPrimaryPageActive provides active.value) {
                    HomePageLaunchedEffect(loader) { prefetchModernHomeImage(loader, context, spec) }
                }
            }
            compose.waitUntil(5_000) { started.get() }
            compose.runOnIdle { active.value = false }
            compose.waitUntil(5_000) { cancelled.get() }
        } finally { loader.shutdown() }
    }
}
