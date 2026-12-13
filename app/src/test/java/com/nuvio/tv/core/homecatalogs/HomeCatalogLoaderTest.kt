package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.domain.model.MetaPreview
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeCatalogLoaderTest {
    private fun json(count: Int = 25) = (1..count).joinToString(",", "[", "]") {
        """{"id":$it,"title":"Source $it","mediatype":"movie","adult":false,"release_year":2026}"""
    }
    private fun artwork(id: Int, language: String = "en-US") = HomeCatalogMetadata(
        "$language detail $id", "https://image.tmdb.org/t/p/w500/$id.jpg", null, null,
        null, emptyList(), null, null,
    )
    private class Metadata : HomeCatalogMetadataSource {
        var context = HomeCatalogConfiguration(0, true)
        var fetch: suspend (HomeCatalogReference, String) -> HomeCatalogMetadata? = { ref, language ->
            HomeCatalogMetadata("$language detail ${ref.tmdbId}", "https://image.tmdb.org/t/p/w500/${ref.tmdbId}.jpg",
                null, null, null, emptyList(), null, null)
        }
        val calls = mutableListOf<Pair<Int, String>>()
        private val listeners = mutableListOf<() -> Unit>()
        var active = 0
        var peak = 0
        override fun configuration() = context
        override fun onInvalidated(listener: () -> Unit) { listeners += listener }
        fun change() { context = context.copy(revision = context.revision + 1); listeners.forEach { it() } }
        override suspend fun get(reference: HomeCatalogReference, language: String, revision: Long): HomeCatalogMetadata? {
            calls += reference.tmdbId to language
            active++; peak = maxOf(peak, active)
            return try { fetch(reference, language) } finally { active-- }
        }
    }
    private fun TestScope.loader(feed: HomeCatalogFeed, metadata: Metadata, now: () -> Long = { 1000L }) =
        HomeCatalogLoader(feed, metadata, StandardTestDispatcher(testScheduler), now,
            // Match the production SupervisorJob while keeping test-owned cleanup and scheduling.
            CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])))

    @Test fun firstPaintIsSixHonestTitlesBeforeMetadataAndProgressAlwaysRetainsSourceOrder() = runTest {
        val metadata = Metadata()
        val release = CompletableDeferred<Unit>()
        metadata.fetch = { ref, language -> release.await(); delay((7 - ref.tmdbId) * 5L); artwork(ref.tmdbId, language) }
        val loader = loader(HomeCatalogFeed { json(6) }, metadata)
        val progress = mutableListOf<List<MetaPreview>>()
        val result = async { loader.fetchShelf("trending_movies", "en-US", 6) { progress += it } }
        runCurrent()
        assertEquals((1..6).map { "Source $it" }, progress.first().map { it.name })
        assertTrue(progress.first().all { it.poster == null && it.imdbRating == null })
        assertEquals(4, metadata.calls.size)
        release.complete(Unit)
        advanceUntilIdle()
        assertFalse(result.await().metadataIncomplete)
        progress.forEach { assertEquals((1..it.size).map { id -> "tmdb:$id" }, it.map { item -> item.id }) }
        assertEquals(4, metadata.peak)
    }

    @Test fun sixThenTwentyReusesDetailsAndNeverHydratesBeyondRequestedPrefix() = runTest {
        val metadata = Metadata()
        var feeds = 0
        val loader = loader(HomeCatalogFeed { feeds++; json() }, metadata)
        assertEquals(6, loader.fetchShelf("trending_movies", "en-US", 6).items.size)
        assertEquals(6, metadata.calls.size)
        val expanded = loader.fetchShelf("trending_movies", "en-US", 20)
        assertEquals(20, expanded.items.size)
        assertEquals(20, metadata.calls.size)
        assertEquals(1, feeds)
        assertTrue(expanded.fromCache)
        assertEquals(1000L, expanded.savedAtMillis)
        val warmProgress = mutableListOf<List<MetaPreview>>()
        loader.fetchShelf("trending_movies", "en-US", 6) { warmProgress += it }
        assertTrue("Warm first paint must not regress cached posters to stubs", warmProgress.first().all { it.poster != null })
    }

    @Test fun concurrentShelvesShareFourPermitsAndSameTitleInflightWork() = runTest {
        val metadata = Metadata()
        val release = CompletableDeferred<Unit>()
        metadata.fetch = { ref, lang -> release.await(); artwork(ref.tmdbId, lang) }
        val loader = loader(HomeCatalogFeed { json(6) }, metadata)
        val a = async { loader.fetchShelf("trending_movies", "en-US", 6) }
        val b = async { loader.fetchShelf("coming_soon", "en-US", 6) }
        runCurrent()
        assertEquals(4, metadata.active)
        release.complete(Unit)
        assertEquals(a.await().items, b.await().items)
        assertEquals(6, metadata.calls.size)
        assertEquals(4, metadata.peak)
    }

    @Test fun cancellingOneWaiterDoesNotCancelAnotherWaitersSharedMetadata() = runTest {
        val metadata = Metadata()
        val release = CompletableDeferred<Unit>()
        metadata.fetch = { ref, lang -> release.await(); artwork(ref.tmdbId, lang) }
        val loader = loader(HomeCatalogFeed { json(6) }, metadata)
        val abandoned = async { loader.fetchShelf("trending_movies", "en-US", 6) }
        runCurrent()
        val survivor = async { loader.fetchShelf("trending_movies", "en-US", 6) }
        runCurrent(); abandoned.cancel(); runCurrent()
        release.complete(Unit)
        assertFalse(survivor.await().metadataIncomplete)
        assertEquals(6, metadata.calls.size)
    }

    @Test fun failedMetadataKeepsHonestReferencesAndCanRetryWithoutRefetchingFeed() = runTest {
        val metadata = Metadata()
        var feeds = 0
        metadata.fetch = { _, _ -> throw IllegalStateException("untrusted remote message") }
        val loader = loader(HomeCatalogFeed { feeds++; json(2) }, metadata)
        val initial = loader.fetchShelf("trending_movies", "en-US")
        assertFalse(initial.failed)
        assertTrue(initial.metadataIncomplete)
        assertEquals(listOf("Source 1", "Source 2"), initial.items.map { it.name })
        metadata.fetch = { ref, lang -> artwork(ref.tmdbId, lang) }
        assertFalse(loader.fetchShelf("trending_movies", "en-US").metadataIncomplete)
        assertEquals(1, feeds)
        assertEquals(4, metadata.calls.size)
    }

    @Test fun missingKeyUsesPublicTitlesWithoutCallingMetadataOrMislabelingFailure() = runTest {
        val metadata = Metadata().apply { context = HomeCatalogConfiguration(0, false) }
        val loader = loader(HomeCatalogFeed { json(8) }, metadata)
        val result = loader.fetchShelf("trending_movies", "en-US")
        assertEquals(8, result.items.size)
        assertTrue(result.metadataIncomplete)
        assertFalse(result.failed)
        assertTrue(metadata.calls.isEmpty())
    }

    @Test fun languageAndConfigurationChangesCannotReuseWrongMetadata() = runTest {
        val metadata = Metadata()
        val loader = loader(HomeCatalogFeed { json(1) }, metadata)
        assertEquals("en-US detail 1", loader.fetchShelf("trending_movies", "en-US").items.single().name)
        assertEquals("ka-GE detail 1", loader.fetchShelf("trending_movies", "ka-GE").items.single().name)
        metadata.change()
        loader.fetchShelf("trending_movies", "en-US")
        assertEquals(3, metadata.calls.size)
    }

    @Test fun configurationChangeCancelsOldHydrationAndLateWorkCannotPublish() = runTest {
        val metadata = Metadata()
        val release = CompletableDeferred<Unit>()
        metadata.fetch = { _, _ -> release.await(); artwork(1) }
        val loader = loader(HomeCatalogFeed { json(1) }, metadata)
        var progress = 0
        val old = async { loader.fetchShelf("trending_movies", "en-US") { progress++ } }
        runCurrent()
        assertEquals(1, progress)
        metadata.change()
        runCurrent()
        assertTrue(runCatching { old.await() }.exceptionOrNull() is CancellationException)
        release.complete(Unit)
        metadata.fetch = { ref, lang -> artwork(ref.tmdbId, lang) }
        assertFalse(loader.fetchShelf("trending_movies", "en-US").metadataIncomplete)
        assertEquals(1, progress)
        assertEquals(2, metadata.calls.size)
    }

    @Test fun feedAndMetadataTtlsAndFutureClockAreIndependent() = runTest {
        var clock = 1000L
        var feeds = 0
        val metadata = Metadata()
        val loader = loader(HomeCatalogFeed { feeds++; json(1) }, metadata) { clock }
        loader.fetchShelf("trending_movies", "en-US")
        clock += 3_600_000L
        loader.fetchShelf("trending_movies", "en-US")
        assertEquals(2, feeds)
        assertEquals(1, metadata.calls.size)
        clock += 24 * 3_600_000L
        loader.fetchShelf("trending_movies", "en-US")
        assertEquals(2, metadata.calls.size)
        clock = 0
        loader.fetchShelf("trending_movies", "en-US")
        assertEquals(4, feeds)
        assertEquals(3, metadata.calls.size)
    }

    @Test fun failedFeedAndAuthoritativeEmptyRemainDistinctAndInvalidIdsNeverFetch() = runTest {
        var feeds = 0
        val metadata = Metadata()
        val loader = loader(HomeCatalogFeed { if (++feeds == 1) throw HomeCatalogException() else "[]" }, metadata)
        assertTrue(loader.fetchShelf("trending_movies", "en-US").failed)
        val empty = loader.fetchShelf("trending_movies", "en-US")
        assertFalse(empty.failed)
        assertTrue(empty.items.isEmpty())
        assertTrue(loader.fetchShelf("trending_movies", "en-US").fromCache)
        assertTrue(loader.fetchShelf("https://outside.invalid", "en-US").failed)
        assertEquals(2, feeds)
        assertTrue(metadata.calls.isEmpty())
    }

    @Test fun zeroLimitDoesNoWorkAndTopTenNeverHydratesMoreThanTenValidTitles() = runTest {
        var feeds = 0
        val metadata = Metadata()
        val loader = loader(HomeCatalogFeed { feeds++; json(25) }, metadata)
        assertTrue(loader.fetchShelf("trending_movies", "en-US", 0).items.isEmpty())
        assertEquals(0, feeds)
        val result = loader.fetchShelf("top10_movies", "en-US", 500)
        assertEquals(10, result.items.size)
        assertEquals(10, metadata.calls.size)
        assertEquals(1, feeds)
    }

    @Test fun cancellingOneFeedWaiterKeepsTheSharedAnonymousRequestUseful() = runTest {
        var feeds = 0
        val release = CompletableDeferred<Unit>()
        val metadata = Metadata()
        val loader = loader(HomeCatalogFeed { feeds++; release.await(); json(1) }, metadata)
        val abandoned = async { loader.fetchShelf("trending_movies", "en-US") }
        runCurrent()
        val survivor = async { loader.fetchShelf("trending_movies", "en-US") }
        runCurrent(); abandoned.cancel(); release.complete(Unit)
        assertEquals(1, survivor.await().items.size)
        assertEquals(1, feeds)
    }

    @Test fun comingSoonSkipsKnownPastAndTodayBeforePublishingAndFillsFromLaterReferences() = runTest {
        val metadata = Metadata()
        metadata.fetch = { ref, language -> artwork(ref.tmdbId, language).copy(released = when {
            ref.tmdbId < 9 -> "2026-11-14"
            ref.tmdbId == 9 -> "2026-11-15"
            else -> "2026-11-16"
        }) }
        val loader = loader(HomeCatalogFeed { json(30) }, metadata) { Instant.parse("2026-11-15T23:59:59Z").toEpochMilli() }
        val progress = mutableListOf<List<MetaPreview>>()
        val result = loader.fetchShelf("coming_soon", "en-US", 6) { progress += it }
        assertEquals((10..15).map { "tmdb:$it" }, result.items.map { it.id })
        assertEquals(15, metadata.calls.size)
        assertTrue(progress.first().size <= 6)
        progress.forEach { snapshot -> assertEquals(result.items.take(snapshot.size).map { it.id }, snapshot.map { it.id }) }
    }

    @Test fun comingSoonRetainsUnknownAndYearOnlyDatesWithoutPretendingTheyAreFuture() = runTest {
        val metadata = Metadata()
        metadata.fetch = { ref, language -> if (ref.tmdbId == 1) null else artwork(ref.tmdbId, language).copy(released = "invalid") }
        val loader = loader(HomeCatalogFeed { json(4) }, metadata) { Instant.parse("2026-11-15T00:00:00Z").toEpochMilli() }
        val result = loader.fetchShelf("coming_soon", "en-US", 2)
        assertEquals(listOf("tmdb:1", "tmdb:2"), result.items.map { it.id })
        assertNull(result.items.first().released)
        assertNull(result.items.last().released)
        assertEquals("2026", result.items.first().releaseInfo)
        assertTrue(result.metadataIncomplete)
        assertEquals(2, metadata.calls.size)
    }

    @Test fun comingSoonScansBeyondTwentyReferencesButStopsAtTwoHundredFifty() = runTest {
        val metadata = Metadata()
        metadata.fetch = { ref, language -> artwork(ref.tmdbId, language).copy(
            released = if (ref.tmdbId <= 24) "2026-11-14" else "2026-11-16") }
        val loader = loader(HomeCatalogFeed { json(300) }, metadata) { Instant.parse("2026-11-15T00:00:00Z").toEpochMilli() }
        val result = loader.fetchShelf("coming_soon", "en-US", 2)
        assertEquals(listOf("tmdb:25", "tmdb:26"), result.items.map { it.id })
        assertEquals(26, metadata.calls.size)
        val allPast = Metadata().apply { fetch = { ref, lang -> artwork(ref.tmdbId, lang).copy(released = "2020-01-01") } }
        val bounded = loader(HomeCatalogFeed { json(300) }, allPast) { Instant.parse("2026-11-15T00:00:00Z").toEpochMilli() }
        assertTrue(bounded.fetchShelf("coming_soon", "en-US", 2).items.isEmpty())
        assertEquals(250, allPast.calls.size)
    }

    @Test fun ordinaryShelfHideUnreleasedFiltersBeforePublicationAndDoesNotPoisonUnfilteredCache() = runTest {
        val metadata = Metadata()
        metadata.fetch = { ref, lang -> when (ref.tmdbId) {
            1 -> null
            2 -> artwork(2, lang).copy(released = "2026-12-01")
            3 -> artwork(3, lang).copy(released = "2026-11-15")
            else -> null
        } }
        val body = """[
          {"id":1,"title":"Future year","mediatype":"movie","release_year":2027},
          {"id":2,"title":"Future date","mediatype":"movie","release_year":2026},
          {"id":3,"title":"Released today","mediatype":"movie","release_year":2026},
          {"id":4,"title":"Unknown date","mediatype":"movie"}
        ]"""
        val loader = loader(HomeCatalogFeed { body }, metadata) { Instant.parse("2026-11-15T12:00:00Z").toEpochMilli() }
        val progress = mutableListOf<List<MetaPreview>>()
        val filtered = loader.fetchShelf("trending_movies", "en-US", 2, hideUnreleased = true) { progress += it }
        assertEquals(listOf("tmdb:3", "tmdb:4"), filtered.items.map { it.id })
        progress.forEach { assertTrue(it.none { item -> item.id in setOf("tmdb:1", "tmdb:2") }) }
        val unfiltered = loader.fetchShelf("trending_movies", "en-US", 2, hideUnreleased = false)
        assertEquals(listOf("tmdb:1", "tmdb:2"), unfiltered.items.map { it.id })
        assertTrue(unfiltered.fromCache)
    }

    @Test fun comingSoonIsFutureSpecificEvenWhenOrdinaryShelfHideUnreleasedIsEnabled() = runTest {
        val metadata = Metadata().apply { fetch = { ref, lang -> artwork(ref.tmdbId, lang).copy(released = "2026-11-16") } }
        val loader = loader(HomeCatalogFeed { json(1) }, metadata) { Instant.parse("2026-11-15T12:00:00Z").toEpochMilli() }
        assertEquals(1, loader.fetchShelf("coming_soon", "en-US", hideUnreleased = true).items.size)
        assertTrue(loader.fetchShelf("trending_movies", "en-US", hideUnreleased = true).items.isEmpty())
    }
}
