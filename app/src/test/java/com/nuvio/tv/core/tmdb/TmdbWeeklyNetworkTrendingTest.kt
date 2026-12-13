package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.*
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import retrofit2.Response

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TmdbWeeklyNetworkTrendingTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `restart reuses public membership but fetches a fresh authenticated weekly feed`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1)))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        val cache = temporary.newFile("memberships.bin")
        val dispatcher = StandardTestDispatcher(testScheduler)
        source(api, dispatcher, TmdbApiKeyStore(TestKeyPersistence()), cacheFile = cache).fetch(101, "en-US")
        val restarted = source(api, dispatcher, TmdbApiKeyStore(TestKeyPersistence()), cacheFile = cache)
        assertEquals("tmdb:1", restarted.fetch(101, "en-US").items.single().id)
        coVerify(exactly = 2) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 1) { api.getTvDetails(any(), any(), any()) }
        assertEquals(setOf(101), TmdbNetworkMembershipDiskCache(cache).read().getValue(1).networkIds)
    }

    @Test fun `persisted membership cannot turn rejected authentication into valid results`() = runTest {
        val api = mockk<TmdbApi>()
        val cache = temporary.newFile("memberships.bin")
        TmdbNetworkMembershipDiskCache(cache).write(mapOf(1 to PersistedNetworkMembership(setOf(101), 0)))
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns Response.error(401, "invalid".toResponseBody())
        val result = source(api, StandardTestDispatcher(testScheduler), now = { 1L }, cacheFile = cache).fetch(101, "en-US")
        assertTrue(result.failed)
        assertTrue(result.items.isEmpty())
        coVerify(exactly = 0) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `corrupt membership file falls back to network and explicit key change clears it`() = runTest {
        val api = mockk<TmdbApi>()
        val cache = temporary.newFile("memberships.bin").apply { writeText("broken-cache") }
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1)))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        val keys = TmdbApiKeyStore(TestKeyPersistence())
        val source = source(api, StandardTestDispatcher(testScheduler), keys, cacheFile = cache)
        assertFalse(source.fetch(101, "en-US").failed)
        assertTrue(cache.isFile)
        keys.saveKey("b".repeat(32))
        assertFalse(cache.exists())
        assertFalse(source.fetch(101, "en-US").failed)
        coVerify(exactly = 2) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `membership file is bounded to five hundred public records`() {
        val cache = temporary.newFile("memberships.bin")
        val disk = TmdbNetworkMembershipDiskCache(cache)
        disk.write((1..600).associateWith { PersistedNetworkMembership(setOf(101, 202), 123L) })
        val loaded = disk.read()
        assertEquals(500, loaded.size)
        assertFalse(loaded.containsKey(1))
        assertEquals(PersistedNetworkMembership(setOf(101, 202), 123L), loaded[600])
        assertTrue(cache.length() < 256 * 1024)
    }

    @Test fun `out of order membership responses append only resolved weekly rank prefixes`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1), item(2), item(3)))
        coEvery { api.getTvDetails(any(), any(), any()) } coAnswers {
            val id = firstArg<Int>()
            delay(when (id) { 1 -> 5L; 2 -> 30L; else -> 10L })
            details(id, listOf(101))
        }
        val observed = mutableListOf<List<String>>()
        val result = source(api, StandardTestDispatcher(testScheduler)).fetch(101, "en-US") {
            observed += it.map { item -> item.id }
        }
        val nonEmpty = observed.filter { it.isNotEmpty() }
        assertEquals(listOf("tmdb:1"), nonEmpty.first())
        assertFalse(nonEmpty.contains(listOf("tmdb:1", "tmdb:3")))
        nonEmpty.zipWithNext().forEach { (before, after) -> assertEquals(before, after.take(before.size)) }
        assertEquals(listOf("tmdb:1", "tmdb:2", "tmdb:3"), result.items.map { it.id })
    }

    @Test fun `partial failure retains verified matches and explicit error status`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1), item(2), item(3)))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        coEvery { api.getTvDetails(2, any(), any()) } returns Response.error(503, "unavailable".toResponseBody())
        coEvery { api.getTvDetails(3, any(), any()) } returns details(3, listOf(101))
        val result = source(api, StandardTestDispatcher(testScheduler)).fetch(101, "en-US")
        assertTrue(result.failed)
        assertEquals(listOf("tmdb:1", "tmdb:3"), result.items.map { it.id })
    }

    @Test fun `network tabs preserve weekly rank and share one authoritative membership load`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(
            listOf(item(3, popularity = 0.1), item(1, popularity = 1000.0), item(2, popularity = 50.0)))
        coEvery { api.getTvDetails(any(), any(), any()) } coAnswers {
            val id = firstArg<Int>()
            details(id, if (id == 2) listOf(202) else listOf(101))
        }
        val source = source(api, StandardTestDispatcher(testScheduler))
        assertEquals(listOf("tmdb:3", "tmdb:1"), source.fetch(101, "en-US").items.map { it.id })
        assertEquals(listOf("tmdb:2"), source.fetch(202, "en-US").items.map { it.id })
        val empty = source.fetch(303, "en-US")
        assertFalse(empty.failed)
        assertFalse(empty.hasMore)
        assertTrue(empty.items.isEmpty())
        coVerify(exactly = 1) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 3) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `five pages and one hundred titles are hard bounded with at most four requests`() = runTest {
        val api = mockk<TmdbApi>()
        var active = 0
        var maximum = 0
        coEvery { api.getWeeklyTrendingTv(any(), any(), any()) } coAnswers {
            active++; maximum = maxOf(maximum, active)
            delay(10)
            active--
            val page = thirdArg<Int>()
            feed(((page - 1) * 20 + 1..page * 20).map { item(it) }, page, totalPages = 500)
        }
        coEvery { api.getTvDetails(any(), any(), any()) } coAnswers {
            active++; maximum = maxOf(maximum, active)
            delay(10)
            active--
            details(firstArg(), listOf(101))
        }
        val result = source(api, StandardTestDispatcher(testScheduler)).fetch(101, "en-US")
        assertEquals((1..100).map { "tmdb:$it" }, result.items.map { it.id })
        assertTrue(maximum <= 4)
        coVerify(exactly = 5) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 100) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `switching tabs cancels only the waiter and reuses the running batch`() = runTest {
        val api = mockk<TmdbApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } coAnswers {
            started.complete(Unit)
            release.await()
            feed(listOf(item(1)))
        }
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101, 202))
        val source = source(api, StandardTestDispatcher(testScheduler))
        val first = async { source.fetch(101, "en-US") }
        started.await()
        first.cancelAndJoin()
        val next = async { source.fetch(202, "en-US") }
        release.complete(Unit)
        assertEquals("tmdb:1", next.await().items.single().id)
        coVerify(exactly = 1) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 1) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `failed membership is an error and retry reuses successful work`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1), item(2)))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        var failing = true
        coEvery { api.getTvDetails(2, any(), any()) } coAnswers {
            delay(10) // The successful sibling completes and can be retained before this failure.
            if (failing) Response.error(503, "unavailable".toResponseBody()) else details(2, listOf(202))
        }
        val source = source(api, StandardTestDispatcher(testScheduler))
        assertTrue(source.fetch(202, "en-US").failed)
        failing = false
        assertEquals("tmdb:2", source.fetch(202, "en-US").items.single().id)
        coVerify(exactly = 1) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 1) { api.getTvDetails(1, any(), any()) }
        coVerify(exactly = 2) { api.getTvDetails(2, any(), any()) }
    }

    @Test fun `removed and adult titles never populate a network and do not invent empty failures`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1), item(2).copy(adult = true)))
        coEvery { api.getTvDetails(1, any(), any()) } returns Response.error(404, "removed".toResponseBody())
        val result = source(api, StandardTestDispatcher(testScheduler)).fetch(101, "en-US")
        assertFalse(result.failed)
        assertTrue(result.items.isEmpty())
        coVerify(exactly = 0) { api.getTvDetails(2, any(), any()) }
    }

    @Test fun `hourly ranking refresh keeps daily membership cache then renews it after one day`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1)))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        var clock = 0L
        val source = source(api, StandardTestDispatcher(testScheduler), now = { clock })
        source.fetch(101, "en-US")
        clock = WEEKLY_TRENDING_POOL_TTL_MS - 1
        source.fetch(101, "en-US")
        coVerify(exactly = 1) { api.getWeeklyTrendingTv(any(), any(), any()) }
        clock = WEEKLY_TRENDING_POOL_TTL_MS
        source.fetch(101, "en-US")
        coVerify(exactly = 2) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 1) { api.getTvDetails(any(), any(), any()) }
        clock = 24 * WEEKLY_TRENDING_POOL_TTL_MS
        source.fetch(101, "en-US")
        coVerify(exactly = 2) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `language changes cancel obsolete shared work and do not cross result caches`() = runTest {
        val api = mockk<TmdbApi>()
        val oldStarted = CompletableDeferred<Unit>()
        val oldCancelled = CompletableDeferred<Unit>()
        coEvery { api.getWeeklyTrendingTv(any(), "en-US", 1) } coAnswers {
            oldStarted.complete(Unit)
            try { CompletableDeferred<Unit>().await(); feed(listOf(item(1))) }
            finally { oldCancelled.complete(Unit) }
        }
        coEvery { api.getWeeklyTrendingTv(any(), "fr-FR", 1) } returns feed(listOf(item(2)))
        coEvery { api.getTvDetails(2, any(), "fr-FR") } returns details(2, listOf(101))
        val source = source(api, StandardTestDispatcher(testScheduler))
        val old = async { source.fetch(101, "en-US") }
        oldStarted.await()
        assertEquals("tmdb:2", source.fetch(101, "fr-FR").items.single().id)
        oldCancelled.await()
        old.join()
        assertTrue(old.isCancelled)
        assertEquals("tmdb:2", source.fetch(101, "fr-FR").items.single().id)
        coVerify(exactly = 1) { api.getWeeklyTrendingTv(any(), "fr-FR", any()) }
    }

    @Test fun `credential revision invalidates ranked and membership caches`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1)))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        val keys = TmdbApiKeyStore(TestKeyPersistence())
        val source = source(api, StandardTestDispatcher(testScheduler), keys)
        source.fetch(101, "en-US")
        keys.saveKey("b".repeat(32))
        source.fetch(101, "en-US")
        coVerify(exactly = 2) { api.getWeeklyTrendingTv(any(), any(), any()) }
        coVerify(exactly = 2) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `an ignored page parameter fails instead of repeating page one as a larger sample`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), any(), any()) } returns feed(listOf(item(1)), totalPages = 2)
        assertTrue(source(api, StandardTestDispatcher(testScheduler)).fetch(101, "en-US").failed)
        coVerify(exactly = 0) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `service mapping preserves title and never mislabels TMDB score as IMDb`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getWeeklyTrendingTv(any(), "en-US", 1) } returns feed(listOf(item(1).copy(voteAverage = 9.2)))
        coEvery { api.getTvDetails(1, any(), "en-US") } returns details(1, listOf(101))
        val result = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
            .fetchNetworkWeeklyTrending(101, "en-US")
        assertEquals("Title 1", result.items.single().name)
        assertNull(result.items.single().imdbRating)
        assertEquals("2020-01-01", result.items.single().released)
    }

    @Test fun `future and missing dates cannot reuse persisted memberships as release evidence`() = runTest {
        val api = mockk<TmdbApi>()
        val cache = temporary.newFile("future-memberships.bin")
        TmdbNetworkMembershipDiskCache(cache).write((1..4).associateWith { PersistedNetworkMembership(setOf(101), 100L) })
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(
            item(1).copy(firstAirDate = "2030-01-02"), item(2).copy(firstAirDate = null),
            item(3).copy(firstAirDate = "2030-01-01"), item(4).copy(firstAirDate = "2030-02-30")))
        val result = source(api, StandardTestDispatcher(testScheduler), now = { 101L }, cacheFile = cache,
            today = { "2030-01-01" }).fetch(101, "en")
        assertEquals(listOf("tmdb:3"), result.items.map { it.id })
        assertFalse(result.failed)
        coVerify(exactly = 0) { api.getTvDetails(any(), any(), any()) }
    }

    @Test fun `cached weekly pool rechecks full release dates against current date`() = runTest {
        val api = mockk<TmdbApi>()
        var today = "2030-01-02"
        coEvery { api.getWeeklyTrendingTv(any(), any(), 1) } returns feed(listOf(item(1).copy(firstAirDate = "2030-01-02")))
        coEvery { api.getTvDetails(1, any(), any()) } returns details(1, listOf(101))
        val source = source(api, StandardTestDispatcher(testScheduler), today = { today })
        assertEquals(1, source.fetch(101, "en").items.size)
        today = "2030-01-01"
        assertTrue(source.fetch(101, "en").items.isEmpty())
        coVerify(exactly = 1) { api.getWeeklyTrendingTv(any(), any(), any()) }
    }

    private fun source(
        api: TmdbApi,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        keys: TmdbApiKeyStore? = null,
        now: () -> Long = System::currentTimeMillis,
        cacheFile: File? = null,
        today: () -> String = { "2030-01-01" },
    ) = TmdbWeeklyNetworkTrending(api, dispatcher, keys, { item, _ ->
        MetaPreview("tmdb:${item.id}", ContentType.SERIES, name = item.name.orEmpty(),
            poster = item.posterPath, posterShape = PosterShape.POSTER, background = null, logo = null,
            description = null, releaseInfo = null, imdbRating = null, genres = emptyList(), released = item.firstAirDate)
    }, now, membershipCacheFile = cacheFile, today = today)

    private fun item(id: Int, popularity: Double = 0.0) =
        TmdbDiscoverResult(id, name = "Title $id", posterPath = "/$id.jpg", popularity = popularity, firstAirDate = "2020-01-01")
    private fun feed(items: List<TmdbDiscoverResult>, page: Int = 1, totalPages: Int = 1) =
        Response.success(TmdbDiscoverResponse(page, items, totalPages, items.size))
    private fun details(id: Int, networks: List<Int>) =
        Response.success(TmdbDetailsResponse(id, networks = networks.map { TmdbNetwork(it) }))

    private class TestKeyPersistence : TmdbApiKeyPersistence {
        private var value: String? = "a".repeat(32)
        override fun read() = value
        override fun write(value: String?) { this.value = value }
    }
}
