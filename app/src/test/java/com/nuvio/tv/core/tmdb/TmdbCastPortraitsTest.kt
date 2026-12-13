package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.*
import com.nuvio.tv.domain.model.ContentType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class TmdbCastPortraitsTest {
    @Test fun movieCreditsPopulatePortraitsRolesAndIdsWithoutOtherMetadataRequests() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getMovieCredits(10, any(), "en-US") } returns Response.success(
            TmdbCreditsResponse(cast = listOf(
                TmdbCastMember(id = 7, name = "Actor", character = "Lead", profilePath = "/actor.jpg"),
                TmdbCastMember(id = 8, name = "No photo", profilePath = null)
            ))
        )
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        val cast = service.fetchCastForPortraits("10", ContentType.MOVIE, "en_US")!!
        assertEquals("https://image.tmdb.org/t/p/w500/actor.jpg", cast[0].photo)
        assertEquals("Lead", cast[0].character); assertEquals(7, cast[0].tmdbId)
        assertEquals("No photo", cast[1].name); assertNull(cast[1].photo)
        assertEquals(cast, service.fetchCastForPortraits("10", ContentType.MOVIE, "en-US"))
        coVerify(exactly = 1) { api.getMovieCredits(any(), any(), any()) }
        coVerify(exactly = 0) { api.getMovieDetails(any(), any(), any()) }
    }

    @Test fun televisionUsesAggregateCastAndPreservesTheProfilePath() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getTvAggregateCredits(20, any(), "en") } returns Response.success(
            TmdbAggregateCreditsResponse(cast = listOf(TmdbAggregateCastMember(
                id = 9, name = "Actor", profilePath = "/tv-actor.jpg",
                roles = listOf(TmdbAggregateRole(character = "Helen"))
            )))
        )
        val cast = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
            .fetchCastForPortraits("20", ContentType.SERIES, "en")!!
        assertEquals("https://image.tmdb.org/t/p/w500/tv-actor.jpg", cast.single().photo)
        assertEquals("Helen", cast.single().character); assertEquals(9, cast.single().tmdbId)
        coVerify(exactly = 0) { api.getMovieCredits(any(), any(), any()) }
    }

    @Test fun simultaneousRequestsShareOneCreditsResponse() = runTest {
        val api = mockk<TmdbApi>(); val gate = CompletableDeferred<Unit>()
        coEvery { api.getMovieCredits(10, any(), any()) } coAnswers {
            gate.await()
            Response.success(TmdbCreditsResponse(cast = listOf(TmdbCastMember(id = 7, name = "Actor", profilePath = "/a.jpg"))))
        }
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        val first = async { service.fetchCastForPortraits("10", ContentType.MOVIE) }
        val second = async { service.fetchCastForPortraits("10", ContentType.MOVIE) }
        runCurrent(); gate.complete(Unit)
        assertEquals(first.await(), second.await())
        coVerify(exactly = 1) { api.getMovieCredits(any(), any(), any()) }
    }

    @Test fun failedRequestCanBeRetriedInsteadOfCachingMissingPhotos() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getMovieCredits(10, any(), any()) } returnsMany listOf(
            Response.error<TmdbCreditsResponse>(503, "Unavailable".toResponseBody()),
            Response.success(TmdbCreditsResponse(cast = listOf(TmdbCastMember(name = "Actor", profilePath = "/a.jpg"))))
        )
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        assertNull(service.fetchCastForPortraits("10", ContentType.MOVIE))
        assertNotNull(service.fetchCastForPortraits("10", ContentType.MOVIE)?.single()?.photo)
        coVerify(exactly = 2) { api.getMovieCredits(any(), any(), any()) }
    }

    @Test fun successfulEmptyCreditsAreCachedButLanguagesStaySeparate() = runTest {
        val api = mockk<TmdbApi>()
        coEvery { api.getMovieCredits(10, any(), any()) } returns Response.success(TmdbCreditsResponse())
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        assertEquals(emptyList<Any>(), service.fetchCastForPortraits("10", ContentType.MOVIE, "en"))
        service.fetchCastForPortraits("10", ContentType.MOVIE, "en")
        service.fetchCastForPortraits("10", ContentType.MOVIE, "fr")
        coVerify(exactly = 2) { api.getMovieCredits(any(), any(), any()) }
    }

    @Test fun invalidIdsDoNotMakeNetworkRequests() = runTest {
        val api = mockk<TmdbApi>()
        val service = TmdbMetadataService(api, StandardTestDispatcher(testScheduler))
        assertNull(service.fetchCastForPortraits("private-local-id", ContentType.MOVIE))
        assertNull(service.fetchCastForPortraits("0", ContentType.MOVIE))
        coVerify(exactly = 0) { api.getMovieCredits(any(), any(), any()) }
    }
}
