package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.MetaPreview
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val WEEKLY_TRENDING_POOL_TTL_MS = 60 * 60 * 1000L
private const val NETWORK_MEMBERSHIP_TTL_MS = 24 * 60 * 60 * 1000L
private const val WEEKLY_TRENDING_PAGES = 5
private const val WEEKLY_TRENDING_LIMIT = 100

/**
 * One weekly ranked sample shared by every network tab. The feed supplies rank; TV details supply
 * authoritative network membership. Popularity is never used as either a ranking or a fallback.
 *
 * A cancelled tab waiter does not restart the shared cold load. Changing credentials or language
 * does cancel obsolete work. All requests, mapping and cache access run on the service dispatcher.
 */
internal class TmdbWeeklyNetworkTrending(
    private val api: TmdbApi,
    private val dispatcher: CoroutineDispatcher,
    private val keys: TmdbApiKeyStore?,
    private val mapPreview: (TmdbDiscoverResult, String) -> MetaPreview?,
    private val now: () -> Long = System::currentTimeMillis,
    membershipCacheFile: File? = null,
    private val today: () -> String = { LocalDate.now().toString() },
) {
    private data class Entry<T>(val value: T, val storedAt: Long) {
        fun fresh(time: Long, ttl: Long) = time >= storedAt && time - storedAt < ttl
    }
    private data class RankedShow(val preview: MetaPreview, val networks: Set<Int>)
    private data class Snapshot(val items: List<RankedShow>, val failed: Boolean = false)
    private data class SharedLoad(
        val result: Deferred<Snapshot>,
        val progress: MutableStateFlow<List<RankedShow>>,
    )
    private data class MembershipKey(val context: String, val id: Int)

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val permits = Semaphore(4)
    private val pools = LinkedHashMap<String, Entry<List<RankedShow>>>(4, 0.75f, true)
    private val feeds = LinkedHashMap<String, Entry<List<TmdbDiscoverResult>>>(4, 0.75f, true)
    private val memberships = LinkedHashMap<MembershipKey, Entry<Set<Int>>>(128, 0.75f, true)
    private val persisted = LinkedHashMap<Int, Entry<Set<Int>>>(128, 0.75f, true)
    private val disk = membershipCacheFile?.let(::TmdbNetworkMembershipDiskCache)
    private var diskLoaded = false
    private var cacheGeneration = 0L
    private val inFlight = mutableMapOf<String, SharedLoad>()

    init {
        keys?.addInvalidationListener(::invalidate)
    }

    suspend fun fetch(
        networkId: Int,
        language: String,
        onProgress: (List<MetaPreview>) -> Unit = {},
    ): TmdbEntityRailPageResult =
        withTmdbConfiguration(keys, dispatcher) {
            if (networkId <= 0) return@withTmdbConfiguration TmdbEntityRailPageResult(emptyList(), false)
            val context = keys.tmdbCacheKey("weekly-tv:$language")
            try {
                val snapshot = snapshot(context, language) { ranked ->
                    onProgress(ranked.filter { networkId in it.networks && isReleasedNetworkDate(it.preview.released, today()) }.map { it.preview })
                }
                currentCoroutineContext().ensureActive()
                TmdbEntityRailPageResult(
                    items = snapshot.items.filter { networkId in it.networks && isReleasedNetworkDate(it.preview.released, today()) }.map { it.preview },
                    hasMore = false,
                    failed = snapshot.failed,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An unresolved membership is not evidence of an empty network. Retry reuses
                // successful feed/membership data and asks only for the failed work again.
                TmdbEntityRailPageResult(emptyList(), hasMore = false, failed = true)
            }
        }

    private suspend fun snapshot(
        context: String,
        language: String,
        onProgress: (List<RankedShow>) -> Unit,
    ): Snapshot {
        val obsolete = synchronized(lock) {
            inFlight.filterKeys { it != context }.values.toList().also {
                inFlight.keys.removeAll { it != context }
            }
        }
        obsolete.forEach { it.result.cancel() }
        val task = synchronized(lock) {
            pools[context]?.takeIf { it.fresh(now(), WEEKLY_TRENDING_POOL_TTL_MS) }
                ?.let { return Snapshot(it.value) }
            inFlight[context] ?: run {
                val progress = MutableStateFlow<List<RankedShow>>(emptyList())
                val result = scope.async(start = CoroutineStart.LAZY) {
                    val result = withTmdbConfiguration(keys, dispatcher) {
                        // A key may change between creating this job and its first dispatch.
                        if (keys.tmdbCacheKey("weekly-tv:$language") != context) {
                            throw CancellationException("TMDB configuration changed")
                        }
                        loadSnapshot(context, language, progress)
                    }
                    currentCoroutineContext().ensureActive()
                    synchronized(lock) {
                        if (!result.failed) {
                            pools[context] = Entry(result.items, now())
                            pools.trimToSize(4)
                        }
                    }
                    result
                }
                val created = SharedLoad(result, progress)
                inFlight[context] = created
                result.invokeOnCompletion {
                    synchronized(lock) { if (inFlight[context] === created) inFlight.remove(context) }
                }
                created
            }
        }
        return coroutineScope {
            val observer = launch(start = CoroutineStart.UNDISPATCHED) {
                task.progress.collect { onProgress(it) }
            }
            try {
                task.result.start()
                task.result.await()
            } finally {
                observer.cancel()
            }
        }
    }

    private suspend fun loadSnapshot(
        context: String,
        language: String,
        progress: MutableStateFlow<List<RankedShow>>,
    ): Snapshot {
        val generation = synchronized(lock) { cacheGeneration }
        val ranked = loadFeed(context, language)
        val visible = ranked.mapNotNull { result -> mapPreview(result, language)?.let { result.id to it } }
        val ordered = arrayOfNulls<RankedShow>(visible.size)
        val resolved = BooleanArray(visible.size)
        val failures = BooleanArray(visible.size)
        val progressLock = Any()
        coroutineScope {
            visible.mapIndexed { index, (id, preview) ->
                async {
                    var failed = false
                    val show = try {
                        RankedShow(preview, loadMembership(context, language, id))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                        null
                    }
                    synchronized(progressLock) {
                        ordered[index] = show
                        resolved[index] = true
                        failures[index] = failed
                        // Only publish a resolved rank prefix. New posters append; a later
                        // response can never insert ahead of a title the user is focusing.
                        val end = resolved.indexOfFirst { !it }.takeIf { it >= 0 } ?: resolved.size
                        val prefix = ordered.take(end).filterNotNull()
                        if (prefix.size > progress.value.size) progress.value = prefix
                    }
                }
            }.awaitAll()
        }
        currentCoroutineContext().ensureActive()
        synchronized(lock) {
            if (cacheGeneration == generation) {
                val time = now()
                persisted.entries.removeAll { !it.value.fresh(time, NETWORK_MEMBERSHIP_TTL_MS) }
                disk?.write(persisted.mapValues { (_, value) ->
                    PersistedNetworkMembership(value.value, value.storedAt)
                })
            }
        }
        return Snapshot(ordered.filterNotNull(), failures.any { it })
    }

    private suspend fun loadFeed(context: String, language: String): List<TmdbDiscoverResult> {
        synchronized(lock) {
            feeds[context]?.takeIf { it.fresh(now(), WEEKLY_TRENDING_POOL_TTL_MS) }
                ?.let { return it.value }
        }
        val first = loadPage(language, 1)
        val lastPage = (first.totalPages ?: 1).coerceIn(1, WEEKLY_TRENDING_PAGES)
        val following = coroutineScope {
            (2..lastPage).map { page -> async { loadPage(language, page) } }.awaitAll()
        }
        val ranked = (listOf(first) + following).flatMap { checkNotNull(it.results) }
            .distinctBy { it.id }.take(WEEKLY_TRENDING_LIMIT)
            .filter { it.id > 0 && !it.adult && isReleasedNetworkDate(it.firstAirDate, today()) }
        currentCoroutineContext().ensureActive()
        synchronized(lock) {
            feeds[context] = Entry(ranked, now())
            feeds.trimToSize(4)
        }
        return ranked
    }

    private suspend fun loadPage(language: String, page: Int): TmdbDiscoverResponse = permits.withPermit {
        val response = api.getWeeklyTrendingTv(TMDB_REQUEST_KEY, language, page)
        check(response.isSuccessful) { "TMDB weekly trending request failed" }
        checkNotNull(response.body()).also {
            check(it.page == page) { "TMDB weekly trending page did not match" }
            checkNotNull(it.results) { "TMDB weekly trending response was incomplete" }
        }
    }

    private suspend fun loadMembership(context: String, language: String, id: Int): Set<Int> {
        val key = MembershipKey(context, id)
        synchronized(lock) {
            memberships[key]?.takeIf { it.fresh(now(), NETWORK_MEMBERSHIP_TTL_MS) }
                ?.let { return it.value }
            if (!diskLoaded) {
                diskLoaded = true
                disk?.read()?.forEach { (id, entry) ->
                    persisted[id] = Entry(entry.networkIds, entry.storedAt)
                }
            }
            // Network association is public and language independent. On-disk records contain
            // no context/credential identifiers; explicit key changes clear this cache too.
            persisted[id]?.takeIf { it.fresh(now(), NETWORK_MEMBERSHIP_TTL_MS) }?.let {
                memberships[key] = it
                memberships.trimToSize(500)
                return it.value
            }
        }
        val networks = permits.withPermit {
            val response = api.getTvDetails(id, TMDB_REQUEST_KEY, language)
            if (response.code() == 404) {
                // A title removed since the ranked feed was generated cannot be shown.
                emptySet()
            } else {
                check(response.isSuccessful) { "TMDB network membership request failed" }
                val details = checkNotNull(response.body())
                check(details.id == id) { "TMDB network membership did not match" }
                checkNotNull(details.networks) { "TMDB network membership was incomplete" }
                    .mapNotNull { it.id?.takeIf { network -> network > 0 } }.toSet()
            }
        }
        currentCoroutineContext().ensureActive()
        synchronized(lock) {
            memberships[key] = Entry(networks, now())
            memberships.trimToSize(500)
            persisted[id] = memberships.getValue(key)
            persisted.trimToSize(500)
        }
        return networks
    }

    private fun invalidate() {
        val pending = synchronized(lock) {
            pools.clear()
            feeds.clear()
            memberships.clear()
            persisted.clear()
            diskLoaded = true
            cacheGeneration++
            disk?.clear()
            inFlight.values.toList().also { inFlight.clear() }
        }
        pending.forEach { it.result.cancel() }
    }

    private fun <K, V> LinkedHashMap<K, V>.trimToSize(maximum: Int) {
        while (size > maximum) remove(this.keys.first())
    }
}
