package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.tmdb.TmdbCollectionSourceResolver
import com.nuvio.tv.core.trakt.TraktPublicListSourceResolver
import com.nuvio.tv.core.util.hasNoReleaseInfo
import com.nuvio.tv.core.util.isUnreleased
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.CatalogRepository
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

internal const val HOME_FEATURED_PREVIEW_LIMIT = 20
data class HomeFeaturedEntry(val preview: MetaPreview, val catalog: CatalogRow)
internal data class HomeFeaturedLoadResult(val entries: List<HomeFeaturedEntry>, val failed: Boolean = false)

/** Original source order, round-robin first pages and exact media namespaces. */
internal fun mergeFeaturedSources(sources: List<List<HomeFeaturedEntry>>, limit: Int = HOME_FEATURED_PREVIEW_LIMIT): List<HomeFeaturedEntry> {
    val result = ArrayList<HomeFeaturedEntry>(limit.coerceAtLeast(0))
    val seen = HashSet<Pair<String, String>>()
    val size = sources.maxOfOrNull { it.size } ?: 0
    for (index in 0 until size) {
        for (source in sources) {
            val entry = source.getOrNull(index) ?: continue
            if (result.size >= limit) return result
            if (seen.add(entry.preview.apiType to entry.preview.id)) result += entry
        }
    }
    return result
}

/** Read-only first-page preview using the same existing collection source resolvers. */
internal class HomeFeaturedSourceLoader(
    private val catalogs: CatalogRepository,
    private val tmdb: TmdbCollectionSourceResolver,
    private val trakt: TraktPublicListSourceResolver,
    private val dispatcher: CoroutineDispatcher,
    private val timeoutMillis: Long = 20_000L,
) {
    @Inject constructor(catalogs: CatalogRepository, tmdb: TmdbCollectionSourceResolver,
        trakt: TraktPublicListSourceResolver) : this(catalogs, tmdb, trakt, Dispatchers.IO)
    private data class SourceResult(val entries: List<HomeFeaturedEntry>, val failed: Boolean)

    suspend fun fetch(request: HomeFeaturedRequest): HomeFeaturedLoadResult = withContext(dispatcher) {
        val sources = request.folder.sources
        if (sources.isEmpty()) return@withContext HomeFeaturedLoadResult(emptyList())
        val results = arrayOfNulls<SourceResult>(sources.size)
        val permits = Semaphore(3)
        val finished = withTimeoutOrNull(timeoutMillis) {
            coroutineScope {
                sources.mapIndexed { index, source -> async {
                    permits.withPermit { results[index] = loadSource(request, source) }
                } }.awaitAll()
            }
            true
        } == true
        coroutineContext.ensureActive()
        HomeFeaturedLoadResult(mergeFeaturedSources(results.map { it?.entries.orEmpty() }),
            failed = !finished || results.any { it == null || it.failed })
    }

    private suspend fun loadSource(request: HomeFeaturedRequest, source: CollectionSource): SourceResult {
        return try {
            val flow = when (source) {
                is AddonCatalogCollectionSource -> addonFlow(request.context.addons, source)
                    ?: return SourceResult(emptyList(), true)
                is TmdbCollectionSource -> tmdb.resolveForLanguage(source, 1, request.context.language)
                is TraktCollectionSource -> trakt.resolve(source, 1)
            }
            var row: CatalogRow? = null
            var failed = false
            flow.collect { result -> when (result) {
                is NetworkResult.Success -> row = result.data
                is NetworkResult.Error -> failed = true
                NetworkResult.Loading -> Unit
            } }
            coroutineContext.ensureActive()
            val loaded = row ?: return SourceResult(emptyList(), true)
            // Keep only source routing/identity metadata in cached entries, not an entire page.
            val metadata = loaded.copy(items = emptyList())
            val entries = loaded.items.asSequence().filterNot { item ->
                request.context.hideUnreleased && (item.isUnreleased(request.today) ||
                    (source is TmdbCollectionSource && item.hasNoReleaseInfo()))
            }.take(HOME_FEATURED_PREVIEW_LIMIT).map { HomeFeaturedEntry(it, metadata) }.toList()
            SourceResult(entries, failed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SourceResult(emptyList(), true)
        }
    }

    private fun addonFlow(addons: List<Addon>, source: AddonCatalogCollectionSource): Flow<NetworkResult<CatalogRow>>? {
        val available = addons.enabledAddons()
        val declared = available.firstOrNull { it.id == source.addonId } ?: return null
        var effective = declared
        var descriptor = declared.catalogs.findCollectionCatalog(source.type, source.catalogId)
            ?: declared.catalogs.findCollectionCatalog(source.type, source.catalogId.substringBefore(','))
        if (descriptor == null) {
            for (addon in available) {
                val found = addon.catalogs.findCollectionCatalog(source.type, source.catalogId) ?: continue
                descriptor = found; effective = addon; break
            }
        }
        val genre = source.genre?.takeIf { it.isNotBlank() && !it.equals("None", true) }
        return catalogs.getCatalog(
            addonBaseUrl = effective.baseUrl, addonId = effective.id, addonName = effective.displayName,
            catalogId = source.catalogId, catalogName = descriptor?.name ?: source.catalogId,
            type = descriptor?.apiType ?: source.type, skip = 0, skipStep = descriptor?.skipStep() ?: 100,
            extraArgs = genre?.let { mapOf("genre" to it) }.orEmpty(),
            supportsSkip = descriptor?.supportsExtra("skip") ?: false, posterScreen = CustomPosterScreen.HOME)
    }
}
