package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.core.image.orderedArtworkUrls
import com.nuvio.tv.core.tmdb.TmdbImages
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isPlaceholder
import coil3.BitmapImage
import coil3.request.SuccessResult
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class CatalogArtworkRecovery @Inject constructor(
    private val settings: TmdbSettingsDataStore,
    private val tmdb: TmdbService,
) {
    private val requests = Semaphore(2)
    private data class CachedArtwork(val art: TmdbImages?, val expiresAt: Long)
    private val cache = LruCache<String, CachedArtwork>(96)

    suspend fun find(item: MetaPreview, landscape: Boolean): List<String> = requests.withPermit {
        val preferred = settings.settings.first()
        if (!preferred.enabled || !preferred.useArtwork) return emptyList()
        val key = "${item.apiType}:${item.id}:${preferred.language}"
        val cached = cache[key]
        val art = if (cached != null && cached.expiresAt > SystemClock.elapsedRealtime()) {
            cached.art
        } else {
            val tmdbId = tmdb.ensureTmdbId(item.id, item.apiType, fallbackImdbId = item.imdbId)?.toIntOrNull()
            val result = tmdbId?.let { tmdb.fetchCardImages(it, item.apiType, preferred.language) }
            val ttl = if (result?.posterUrl == null && result?.backdropUrl == null) 5 * 60_000L else 60 * 60_000L
            cache.put(key, CachedArtwork(result, SystemClock.elapsedRealtime() + ttl))
            result
        }
        if (landscape) orderedArtworkUrls(art?.backdropUrl, art?.posterUrl)
        else orderedArtworkUrls(art?.posterUrl, art?.backdropUrl)
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CatalogArtworkRecoveryEntryPoint {
    fun catalogArtworkRecovery(): CatalogArtworkRecovery
}

@Composable
private fun rememberRecoveredCatalogArtwork(
    item: MetaPreview?,
    enabled: Boolean,
    landscape: Boolean,
    attemptedUrls: List<String>,
): List<String> {
    val context = LocalContext.current.applicationContext
    val needsRecovery = enabled && item != null
    val service = remember(context, needsRecovery) {
        if (!needsRecovery) null else runCatching {
            EntryPointAccessors.fromApplication(context, CatalogArtworkRecoveryEntryPoint::class.java)
                .catalogArtworkRecovery()
        }.getOrNull()
    }
    return produceState(emptyList(), service, item?.id, item?.apiType, landscape, attemptedUrls) {
        value = emptyList()
        if (item == null || service == null) return@produceState
        // Skip cards that leave composition during a rapid browse.
        delay(180)
        value = try {
            service.find(item, landscape).filterNot(attemptedUrls::contains)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }.value
}

internal data class CatalogArtworkLoad(
    val urls: List<String>,
    val isRecovered: Boolean,
    val onError: () -> Unit,
    val onSuccess: (SuccessResult) -> Unit,
)

@Composable
internal fun rememberCatalogArtworkLoad(
    item: MetaPreview?,
    provided: List<String>,
    landscape: Boolean,
    active: Boolean = true,
): CatalogArtworkLoad {
    var failed by remember(item?.id, provided) { mutableStateOf(false) }
    var unillustrated by remember(item?.id, provided) { mutableStateOf(false) }
    val eligible = item?.takeIf { active && !it.poster.isPlaceholder() }
    val alternate = if (unillustrated) provided.drop(1) else emptyList()
    val recovered = rememberRecoveredCatalogArtwork(
        eligible,
        provided.isEmpty() || failed || (unillustrated && alternate.isEmpty()),
        landscape,
        if (unillustrated) provided.take(1) else provided,
    )
    val urls = recovered.ifEmpty { alternate.ifEmpty { provided } }
    return CatalogArtworkLoad(
        urls = urls,
        isRecovered = urls != provided,
        onError = { if (recovered.isEmpty()) failed = true },
        onSuccess = { result ->
            if (eligible != null && recovered.isEmpty() && result.matchesCatalogPlaceholder()) {
                if (unillustrated) failed = true else unillustrated = true
            }
        },
    )
}

private fun SuccessResult.matchesCatalogPlaceholder(): Boolean {
    val bitmap = (image as? BitmapImage)?.bitmap ?: return false
    if (bitmap.isRecycled || bitmap.width < 80 || bitmap.height < 60) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) return false
    return isUnillustratedCatalogArtwork(bitmap.width, bitmap.height, bitmap::getPixel)
}

// Some providers return a valid image containing only their title overlay and
// a flat background. Read the interior above the title where artwork should be.
internal fun isUnillustratedCatalogArtwork(width: Int, height: Int, pixel: (Int, Int) -> Int): Boolean =
    (2..6).all { row ->
        val y = height * row / 10
        val middle = pixel(width / 2, y)
        (2..8).all { column ->
            val sample = pixel(width * column / 10, y)
            channelsWithinTen(sample, middle, 16) &&
                channelsWithinTen(sample, middle, 8) &&
                channelsWithinTen(sample, middle, 0)
        }
    }

private fun channelsWithinTen(first: Int, second: Int, shift: Int): Boolean =
    kotlin.math.abs((first ushr shift and 255) - (second ushr shift and 255)) <= 10
