package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbNetworkDetailsResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class TmdbRuntimeKeyIntegrationTest {
    @Test fun `TMDB discovery scores are never represented as IMDb ratings in rail or browse`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getNetworkDetails(77, any()) } returns Response.success(
            TmdbNetworkDetailsResponse(id = 77, name = "Synthetic network")
        )
        coEvery { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(TmdbDiscoverResult(
                id = 123, name = "Rated TMDB fixture", posterPath = "/synthetic.jpg", voteAverage = 8.8, firstAirDate = "2020-01-01"
            )), totalPages = 1)
        )
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        val direct = service.network().items.single()
        assertEquals("Rated TMDB fixture", direct.name)
        assertEquals("https://image.tmdb.org/t/p/w500/synthetic.jpg", direct.poster)
        assertNull(direct.imdbRating)

        val browse = service.fetchEntityBrowse(TmdbEntityKind.NETWORK, 77, "series", language = "en")!!
        assertEquals(3, browse.rails.size)
        browse.rails.forEach { rail ->
            val item = rail.items.single()
            assertEquals(direct.name, item.name)
            assertEquals(direct.poster, item.poster)
            assertNull(item.imdbRating)
        }
    }

    @Test fun `repeated page uses cache but committed key change forces reload`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns page("Current")
        val keys = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler), keys)
        assertEquals("Current", service.network().items.single().name)
        assertEquals("Current", service.network().items.single().name)
        coVerify(exactly = 1) { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        keys.saveKey(TEST_KEY_B)
        assertEquals("Current", service.network().items.single().name)
        coVerify(exactly = 2) { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test fun `late old-key page cannot replace new-key cached results`() = runTest {
        val api = mockk<TmdbApi>()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        coEvery { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            if (calls.incrementAndGet() == 1) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                page("Obsolete")
            } else page("Replacement")
        }
        val keys = TmdbApiKeyStore(MemoryTmdbKeys(TEST_KEY_A))
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler), keys)
        val old = async { service.network() }
        started.await()
        keys.saveKey(TEST_KEY_B)
        assertEquals("Replacement", service.network().items.single().name)
        release.complete(Unit)
        assertTrue(runCatching { old.await() }.exceptionOrNull() is CancellationException)
        assertEquals("Replacement", service.network().items.single().name)
        assertEquals(2, calls.get())
    }

    @Test fun `HTTP failure is retryable and distinct from empty results`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returnsMany listOf(
            Response.error(401, "{}".toResponseBody()), page("Recovered")
        )
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        assertTrue(service.network().failed)
        val retried = service.network()
        assertFalse(retried.failed)
        assertEquals("Recovered", retried.items.single().name)
    }

    @Test fun `cancellation is not converted to an empty network`() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws CancellationException("Synthetic cancellation")
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        assertTrue(runCatching { service.network() }.exceptionOrNull() is CancellationException)
    }

    @Test fun `network popular response and cache exclude future unknown and invalid dates`() = runTest {
        val api = mockk<TmdbApi>()
        val today = java.time.LocalDate.now()
        val dates = listOf(today.toString(), today.plusDays(1).toString(), null, "2020", "2030-02-30")
        coEvery { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Response.success(
            TmdbDiscoverResponse(results = dates.mapIndexed { index, date ->
                TmdbDiscoverResult(id = index + 1, name = "Fixture $index", posterPath = "/fixture.jpg", firstAirDate = date)
            }, totalPages = 1)
        )
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        repeat(2) {
            val result = service.network()
            assertEquals(listOf("tmdb:1"), result.items.map { it.id })
            assertEquals(today.toString(), result.items.single().released)
        }
        coVerify(exactly = 1) { api.discoverTv(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    private suspend fun TmdbMetadataService.network() = fetchEntityRailPage(
        TmdbEntityKind.NETWORK, 77, TmdbEntityMediaType.TV, TmdbEntityRailType.POPULAR, "en", 1
    )

    private fun page(title: String) = Response.success(TmdbDiscoverResponse(
        results = listOf(TmdbDiscoverResult(id = 123, name = title, posterPath = "/synthetic.jpg", firstAirDate = "2020-01-01")),
        totalPages = 1
    ))
}
