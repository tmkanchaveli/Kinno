package com.nuvio.tv.ui.components.posteroptions

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.repository.LibraryRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PosterOptionsControllerShowTest {

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `show with item already in library exposes isInLibrary = true on first state emit`() = runTest {
        val controller = newController(
            isInLibrary = true,
            isWatched = false
        )
        controller.bind(backgroundScope)

        controller.show(samplePreview(), addonBaseUrl = null)
        runCurrent()

        val state = controller.state.value
        assertEquals(true, state.isInLibrary)
        assertEquals(false, state.isWatched)
        // Sanity: target was set so the dialog will actually render.
        assertTrue("target should be non-null after show()", state.target != null)
    }

    @Test
    fun `show with item not in library exposes isInLibrary = false`() = runTest {
        val controller = newController(
            isInLibrary = false,
            isWatched = false
        )
        controller.bind(backgroundScope)

        controller.show(samplePreview(), addonBaseUrl = null)
        runCurrent()

        val state = controller.state.value
        assertEquals(false, state.isInLibrary)
        assertEquals(false, state.isWatched)
        assertTrue("target should be non-null after show()", state.target != null)
    }

    @Test
    fun `show with watched movie exposes isWatched = true`() = runTest {
        val controller = newController(
            isInLibrary = false,
            isWatched = true
        )
        controller.bind(backgroundScope)

        controller.show(samplePreview(), addonBaseUrl = null)
        runCurrent()

        val state = controller.state.value
        assertEquals(true, state.isWatched)
    }

    @Test
    fun `successive show calls leave state with the latest item only`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val libraryRepository = mockk<LibraryRepository>(relaxed = true) {
            every { sourceMode } returns flowOf(LibrarySourceMode.LOCAL)
            every { listTabs } returns flowOf(emptyList())
            every { membershipListTabs } returns flowOf(emptyList())
            every { isInLibrary(any(), any()) } returns flowOf(false)
        }
        val watchProgressRepository = mockk<WatchProgressRepository>(relaxed = true) {
            every { isWatched(any(), any(), any(), any()) } returns flowOf(false)
        }
        val tmdbService = mockk<TmdbService>(relaxed = true) {
            coEvery { tmdbToImdb(111, "movie") } coAnswers {
                kotlinx.coroutines.delay(50)
                "tt0000001"
            }
            coEvery { tmdbToImdb(222, "movie") } returns "tt0000002"
        }
        val metaRepository = mockk<MetaRepository>(relaxed = true)
        val watchedSeriesStateHolder = mockk<WatchedSeriesStateHolder>(relaxed = true) {
            every { fullyWatchedSeriesIds } returns MutableStateFlow(emptySet())
        }
        val controller = PosterOptionsController(
            appContext = context,
            libraryRepository = libraryRepository,
            watchProgressRepository = watchProgressRepository,
            metaRepository = metaRepository,
            watchedSeriesStateHolder = watchedSeriesStateHolder,
            tmdbService = tmdbService
        )
        controller.bind(backgroundScope)

        controller.show(samplePreview(id = "tmdb:111"), addonBaseUrl = null)
        controller.show(samplePreview(id = "tmdb:222"), addonBaseUrl = null)
        runCurrent()

        val state = controller.state.value
        assertEquals("tt0000002", state.target?.id)
    }

    @Test
    fun `show with TMDB-rooted item resolves library state against canonical IMDB id`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val tmdbId = "tmdb:12345"
        val imdbId = "tt0987654"
        val libraryRepository = mockk<LibraryRepository>(relaxed = true) {
            every { sourceMode } returns flowOf(LibrarySourceMode.LOCAL)
            every { listTabs } returns flowOf(emptyList())
            every { membershipListTabs } returns flowOf(emptyList())
            // The item is stored under the canonical IMDB id; a query under the
            // raw TMDB id would miss.
            every { isInLibrary(tmdbId, any()) } returns flowOf(false)
            every { isInLibrary(imdbId, any()) } returns flowOf(true)
        }
        val watchProgressRepository = mockk<WatchProgressRepository>(relaxed = true) {
            every { isWatched(any(), any(), any(), any()) } returns flowOf(false)
        }
        val tmdbService = mockk<TmdbService>(relaxed = true) {
            coEvery { tmdbToImdb(12345, "movie") } returns imdbId
        }
        val metaRepository = mockk<MetaRepository>(relaxed = true)
        val watchedSeriesStateHolder = mockk<WatchedSeriesStateHolder>(relaxed = true) {
            every { fullyWatchedSeriesIds } returns MutableStateFlow(emptySet())
        }
        val controller = PosterOptionsController(
            appContext = context,
            libraryRepository = libraryRepository,
            watchProgressRepository = watchProgressRepository,
            metaRepository = metaRepository,
            watchedSeriesStateHolder = watchedSeriesStateHolder,
            tmdbService = tmdbService
        )
        controller.bind(backgroundScope)

        controller.show(samplePreview(id = tmdbId), addonBaseUrl = null)
        runCurrent()

        val state = controller.state.value
        assertEquals(true, state.isInLibrary)
        assertEquals(imdbId, state.target?.id)
    }

    @Test
    fun `series fetch keeps its originating profile through dismissal and another failed or successful poster action`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var profile = 1
        val ids = MutableStateFlow(setOf("tt-remove"))
        val badges = mockk<WatchedSeriesStateHolder>(relaxed = true) {
            every { fullyWatchedSeriesIds } returns ids
            every { activeProfileId } answers { profile }
        }
        val progress = mockk<WatchProgressRepository>(relaxed = true)
        val series = mockk<Meta> {
            every { videos } returns listOf(mockk(relaxed = true) {
                every { id } returns "episode"
                every { season } returns 1
                every { episode } returns 2
            })
        }
        val metadata = mockk<MetaRepository> {
            every { getMetaFromPrimaryAddon("series", any()) } answers {
                val id = secondArg<String>()
                flow {
                    if (id != "tt-other") gate.await()
                    if (id == "tt-fail") error("Fixture metadata failed")
                    emit(NetworkResult.Success(series))
                }
            }
        }
        val controller = newController(false, false, progress, metadata, badges)
        controller.bind(backgroundScope)
        for (id in listOf("tt-add", "tt-remove", "tt-fail", "tt-other")) {
            controller.show(samplePreview(id).copy(type = ContentType.SERIES, rawType = "series"), null)
            runCurrent()
            controller.toggleSeriesWatched()
            controller.dismiss()
        }
        coVerify(exactly = 1) { badges.setSeriesWatched(1, "tt-other", true) }
        profile = 2
        ids.value = setOf("another-profile")
        gate.complete(Unit)
        runCurrent()
        coVerify(exactly = 1) { progress.markAsCompletedBatch(match { it.single().contentId == "tt-add" }, 1) }
        coVerify(exactly = 1) { progress.removeFromHistoryBatch("tt-remove", null, listOf(Triple(1, 2, "episode")), 1) }
        coVerify(exactly = 0) { progress.markAsCompletedBatch(any(), 2) }
        coVerify(exactly = 0) { badges.setSeriesWatched(any(), "tt-fail", any()) }
        verify(exactly = 0) { badges.update(any()) }
    }

    private fun newController(isInLibrary: Boolean, isWatched: Boolean, progress: WatchProgressRepository? = null,
                              metadata: MetaRepository? = null, badges: WatchedSeriesStateHolder? = null): PosterOptionsController {
        val context = mockk<Context>(relaxed = true)
        val libraryRepository = mockk<LibraryRepository>(relaxed = true) {
            every { sourceMode } returns flowOf(LibrarySourceMode.LOCAL)
            every { listTabs } returns flowOf(emptyList())
            every { membershipListTabs } returns flowOf(emptyList())
            every { isInLibrary(any(), any()) } returns flowOf(isInLibrary)
        }
        val watchProgressRepository = mockk<WatchProgressRepository>(relaxed = true) {
            every { isWatched(any(), any(), any(), any()) } returns flowOf(isWatched)
        }
        val tmdbService = mockk<TmdbService>(relaxed = true)
        val metaRepository = mockk<MetaRepository>(relaxed = true)
        val watchedSeriesStateHolder = mockk<WatchedSeriesStateHolder>(relaxed = true) {
            every { fullyWatchedSeriesIds } returns MutableStateFlow(emptySet())
        }
        return PosterOptionsController(
            appContext = context,
            libraryRepository = libraryRepository,
            watchProgressRepository = progress ?: watchProgressRepository,
            metaRepository = metadata ?: metaRepository,
            watchedSeriesStateHolder = badges ?: watchedSeriesStateHolder,
            tmdbService = tmdbService
        )
    }

    private fun samplePreview(id: String = "tt1234567"): MetaPreview = MetaPreview(
        id = id,
        type = ContentType.MOVIE,
        name = "Sample Movie",
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList()
    )
}
