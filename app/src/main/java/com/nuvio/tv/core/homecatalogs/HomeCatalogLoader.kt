package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.core.util.isUnreleased
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import java.time.Instant
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Public shelves are independent of personal trackers. Shared jobs never inherit a page waiter. */
@Singleton
class HomeCatalogLoader internal constructor(
    private val feed: HomeCatalogFeed,
    private val metadata: HomeCatalogMetadataSource,
    private val dispatcher: CoroutineDispatcher,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    sharedScope: CoroutineScope? = null,
) {
    @Inject constructor(api: TmdbApi, keys: TmdbApiKeyStore) :
        this(PublicHomeCatalogFeed(), TmdbHomeCatalogMetadata(api, keys), Dispatchers.IO)

    private data class Entry<T>(val value: T, val savedAt: Long) {
        fun fresh(now: Long, ttl: Long) = now >= savedAt && now - savedAt < ttl
    }
    private data class MetadataKey(val revision: Long, val language: String, val type: ContentType, val id: Int)
    private data class FeedResult(val entry: Entry<List<HomeCatalogReference>>, val cached: Boolean)
    private val scope = sharedScope ?: CoroutineScope(SupervisorJob() + dispatcher)
    private val lock = Any()
    private val metadataPermits = Semaphore(4)
    private val feedPermits = Semaphore(2)
    private val feeds = LinkedHashMap<String, Entry<List<HomeCatalogReference>>>(9, 0.75f, true)
    private val feedJobs = mutableMapOf<String, Deferred<Entry<List<HomeCatalogReference>>>>()
    private val details = LinkedHashMap<MetadataKey, Entry<HomeCatalogMetadata>>(256, 0.75f, true)
    private val detailJobs = mutableMapOf<MetadataKey, Deferred<HomeCatalogMetadata?>>()
    private var metadataGeneration = 0L

    init {
        metadata.onInvalidated {
            val obsolete = synchronized(lock) {
                metadataGeneration++
                details.clear()
                detailJobs.values.toList().also { detailJobs.clear() }
            }
            obsolete.forEach { it.cancel(CancellationException("TMDB configuration changed")) }
        }
    }

    suspend fun fetchShelf(
        catalogId: String,
        language: String,
        limit: Int = 20,
        hideUnreleased: Boolean = false,
        onProgress: (List<MetaPreview>) -> Unit = {},
    ): HomeCatalogShelfResult = withContext(dispatcher) {
        val definition = HOME_CATALOGS.firstOrNull { it.id == catalogId }
            ?: return@withContext HomeCatalogShelfResult(emptyList(), failed = true)
        val requested = limit.coerceIn(0, definition.maxItems)
        if (requested == 0) return@withContext HomeCatalogShelfResult(emptyList(), failed = false)
        val configuration = metadata.configuration()
        val normalizedLanguage = language.trim().takeIf { it.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})?")) } ?: "en-US"
        val loaded = try { feed(definition) } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext HomeCatalogShelfResult(emptyList(), failed = true)
        }
        checkConfiguration(configuration)
        if (definition.id == "coming_soon" || hideUnreleased) {
            return@withContext dateFilteredShelf(loaded, normalizedLanguage, configuration, requested,
                comingSoon = definition.id == "coming_soon", onProgress = onProgress)
        }
        val references = loaded.entry.value.take(requested)
        val cached = references.map { cachedDetails(it, normalizedLanguage, configuration.revision) }
        val items = references.mapIndexed { index, reference -> reference.preview(cached[index]) }.toMutableList()
        val complete = BooleanArray(items.size) { cached[it]?.poster != null }
        // Honest source titles/IDs appear before any metadata request can block first paint.
        if (items.isNotEmpty()) onProgress(items.take(6))
        val publication = Mutex()
        for (start in references.indices step 6) {
            val end = minOf(start + 6, references.size)
            if (start > 0) {
                checkConfiguration(configuration)
                onProgress(items.take(end))
            }
            if (!configuration.configured) continue
            coroutineScope {
                (start until end).map { index -> async {
                    val reference = references[index]
                    val value = details(reference, normalizedLanguage, configuration)
                    publication.withLock {
                        checkConfiguration(configuration)
                        items[index] = reference.preview(value)
                        complete[index] = value?.poster != null
                        onProgress(items.take(end))
                    }
                } }.awaitAll()
            }
        }
        checkConfiguration(configuration)
        HomeCatalogShelfResult(items.toList(), failed = false,
            metadataIncomplete = complete.any { !it }, fromCache = loaded.cached,
            savedAtMillis = loaded.entry.savedAt)
    }

    private suspend fun checkConfiguration(configuration: HomeCatalogConfiguration) {
        currentCoroutineContext().ensureActive()
        if (metadata.configuration() != configuration) throw CancellationException("TMDB configuration changed")
    }

    private suspend fun dateFilteredShelf(
        loaded: FeedResult, language: String, configuration: HomeCatalogConfiguration,
        limit: Int, comingSoon: Boolean, onProgress: (List<MetaPreview>) -> Unit,
    ): HomeCatalogShelfResult {
        val now = Instant.ofEpochMilli(nowMillis())
        val todayUtc = now.atZone(ZoneOffset.UTC).toLocalDate()
        val clock = Clock.fixed(now, ZoneId.systemDefault())
        val todayLocal = LocalDate.now(clock)
        val items = mutableListOf<MetaPreview>()
        var incomplete = false
        var cursor = 0
        val references = loaded.entry.value
        while (cursor < references.size && items.size < limit) {
            // Never hydrate more potentially valid items than the remaining requested slots.
            val end = minOf(cursor + minOf(6, limit - items.size), references.size)
            val batch = references.subList(cursor, end)
            val hydrated = if (configuration.configured) coroutineScope {
                batch.map { reference -> async { details(reference, language, configuration) } }.awaitAll()
            } else List(batch.size) { null }
            checkConfiguration(configuration)
            val previousSize = items.size
            batch.forEachIndexed { index, reference ->
                val value = hydrated[index]
                val date = value?.released?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val preview = reference.preview(if (date == null) value?.copy(released = null) else value)
                // Provider year alone is never converted to a date; unknown remains unknown.
                val accepted = if (comingSoon) date == null || date.isAfter(todayUtc)
                    else !preview.isUnreleased(todayLocal, clock)
                if (accepted) {
                    items += preview
                    incomplete = incomplete || value?.poster == null
                }
            }
            cursor = end
            // Filtered shelves wait for dates before publication so focused cards never vanish.
            if (items.size > previousSize) onProgress(items.toList())
        }
        checkConfiguration(configuration)
        return HomeCatalogShelfResult(items.toList(), failed = false, metadataIncomplete = incomplete,
            fromCache = loaded.cached, savedAtMillis = loaded.entry.savedAt)
    }

    private suspend fun feed(definition: HomeCatalogDefinition): FeedResult {
        val task = synchronized(lock) {
            feeds[definition.id]?.takeIf { it.fresh(nowMillis(), 60 * 60 * 1000L) }
                ?.let { return FeedResult(it, cached = true) }
            feedJobs[definition.id] ?: scope.async(start = CoroutineStart.LAZY) {
                val references = feedPermits.withPermit {
                    parseHomeCatalogFeed(feed.get(definition), definition, HOME_CATALOG_MAX_REFERENCES)
                }
                currentCoroutineContext().ensureActive()
                val entry = Entry(references, nowMillis())
                synchronized(lock) { feeds[definition.id] = entry }
                entry
            }.also { created ->
                feedJobs[definition.id] = created
                created.invokeOnCompletion {
                    synchronized(lock) { if (feedJobs[definition.id] === created) feedJobs.remove(definition.id) }
                }
            }
        }
        return FeedResult(task.await(), cached = false)
    }

    private suspend fun details(reference: HomeCatalogReference, language: String, configuration: HomeCatalogConfiguration): HomeCatalogMetadata? {
        val key = MetadataKey(configuration.revision, language, reference.type, reference.tmdbId)
        val task = synchronized(lock) {
            details[key]?.takeIf { it.fresh(nowMillis(), 24 * 60 * 60 * 1000L) }?.let { return it.value }
            val generation = metadataGeneration
            detailJobs[key] ?: scope.async(start = CoroutineStart.LAZY) {
                try {
                    val value = metadataPermits.withPermit {
                        checkConfiguration(configuration)
                        metadata.get(reference, language, configuration.revision)
                    }
                    checkConfiguration(configuration)
                    if (value != null) synchronized(lock) {
                        // Invalidation and publication share the same lock; obsolete data cannot return.
                        if (metadataGeneration == generation) {
                            details[key] = Entry(value, nowMillis())
                            while (details.size > 256) details.remove(details.keys.first())
                        }
                    }
                    value
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null } // Do not cache or log failures; retry can hydrate later.
            }.also { created ->
                detailJobs[key] = created
                created.invokeOnCompletion {
                    synchronized(lock) { if (detailJobs[key] === created) detailJobs.remove(key) }
                }
            }
        }
        return task.await()
    }

    private fun cachedDetails(reference: HomeCatalogReference, language: String, revision: Long): HomeCatalogMetadata? =
        synchronized(lock) {
            details[MetadataKey(revision, language, reference.type, reference.tmdbId)]
                ?.takeIf { it.fresh(nowMillis(), 24 * 60 * 60 * 1000L) }?.value
        }
}
