package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.*
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class ImdbEpisodeRatingsRepositoryTest {
    private val imdb = mockk<ImdbTapframeApi>()
    private val graph = mockk<SeriesGraphApi>()
    private val dataset = mockk<ImdbEpisodeDatasetClient>()
    private val values = mapOf((1 to 1) to 7.5)

    @Test fun skipsBlankConfiguredEndpointsNormalizesIdAndCachesSuccess() = runTest {
        every { dataset.fetch("tt26598805") } returns values
        val repo = ImdbEpisodeRatingsRepository(imdb, graph, dataset, backgroundScope, { 0L }, false, false)
        val a = async { repo.getEpisodeRatings(" TT26598805:1:1 ", 23) }; runCurrent()
        assertEquals(values, a.await())
        assertEquals(values, repo.getEpisodeRatings("tt26598805", null))
        verify(exactly = 1) { dataset.fetch(any()) }
        coVerify(exactly = 0) { imdb.getSeasonRatings(any()) }
        coVerify(exactly = 0) { graph.getSeasonRatings(any()) }
    }
    @Test fun absenceRetriesAfterNinetySecondsRatherThanHalfAnHour() = runTest {
        var now = 0L
        every { dataset.fetch(any()) } returnsMany listOf(emptyMap(), values)
        val repo = ImdbEpisodeRatingsRepository(imdb, graph, dataset, backgroundScope, { now }, false, false)
        val a = async { repo.getEpisodeRatings("tt26598805", null) }; runCurrent()
        assertTrue(a.await().isEmpty())
        now = 89_999
        assertTrue(repo.getEpisodeRatings("tt26598805", null).isEmpty())
        now = 90_001
        val b = async { repo.getEpisodeRatings("tt26598805", null) }; runCurrent()
        assertEquals(values, b.await())
        verify(exactly = 2) { dataset.fetch(any()) }
    }
    @Test fun concurrentWaitersShareRequestAndOneCancelledScreenDoesNotCancelOthers() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { imdb.getSeasonRatings(any()) } coAnswers {
            gate.await()
            Response.success(listOf(SeriesGraphSeasonRatingsDto(listOf(
                SeriesGraphEpisodeRatingDto(seasonNumber = 1, episodeNumber = 1, voteAverage = 7.5)))))
        }
        val repo = ImdbEpisodeRatingsRepository(imdb, graph, dataset, backgroundScope, { 0L }, true, false)
        val a = async { repo.getEpisodeRatings("tt26598805", null) }
        val b = async { repo.getEpisodeRatings("tt26598805", null) }; runCurrent()
        a.cancel(); gate.complete(Unit); runCurrent()
        assertEquals(values, b.await())
        coVerify(exactly = 1) { imdb.getSeasonRatings(any()) }
    }
    @Test fun invalidIdentityDoesNotCallAnyService() = runTest {
        val repo = ImdbEpisodeRatingsRepository(imdb, graph, dataset, backgroundScope, { 0L }, false, false)
        assertTrue(repo.getEpisodeRatings("https://example.com", -1).isEmpty())
        verify { dataset wasNot Called }; coVerify(exactly = 0) { imdb.getSeasonRatings(any()) }
    }
    @Test fun positiveCacheExpiresAfterSixHours() = runTest {
        var now = 0L
        every { dataset.fetch(any()) } returns values
        val repo = ImdbEpisodeRatingsRepository(imdb, graph, dataset, backgroundScope, { now }, false, false)
        val a = async { repo.getEpisodeRatings("tt26598805", null) }; runCurrent(); a.await()
        now = 6 * 60 * 60_000L + 1
        val b = async { repo.getEpisodeRatings("tt26598805", null) }; runCurrent(); b.await()
        verify(exactly = 2) { dataset.fetch(any()) }
    }
    @Test fun requestsBeyondBoundedQueueDoNotStartAnotherWorker() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { imdb.getSeasonRatings(any()) } coAnswers { gate.await(); Response.success(emptyList()) }
        every { dataset.fetch(any()) } returns emptyMap()
        val repo = ImdbEpisodeRatingsRepository(imdb, graph, dataset, backgroundScope, { 0L }, true, false)
        val pending = (10000..10015).map { id -> async { repo.getEpisodeRatings("tt$id", null) } }
        runCurrent()
        assertTrue(repo.getEpisodeRatings("tt99999", null).isEmpty())
        coVerify(exactly = 2) { imdb.getSeasonRatings(any()) }
        gate.complete(Unit); runCurrent(); pending.forEach { it.await() }
    }
}
