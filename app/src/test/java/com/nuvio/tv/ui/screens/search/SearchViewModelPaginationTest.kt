package com.nuvio.tv.ui.screens.search

import android.content.Context
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.SearchHistoryDataStore
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.stableKey
import com.nuvio.tv.domain.model.previousStableKey
import com.nuvio.tv.domain.model.legacyKey
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.catalogSeeAllRow
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.components.posteroptions.PosterOptionsController
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val CATALOG_ID = "top"
private const val ADDON_ID = "addon"

/**
 * A page belongs to the search run that requested it. These cover both ways that used to break:
 * paging read the live text field rather than the submitted query, and a late page merged into
 * whatever rows were current when it landed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelPaginationTest {

    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `typing a single letter waits while keyboard or voice submission searches and retry preserves it`() = runTest {
        val repository = RecordingCatalogRepository()
        val viewModel = newViewModel(repository)
        viewModel.onEvent(SearchEvent.QueryChanged(" X "))
        advanceUntilIdle()
        assertTrue(repository.requests.isEmpty())
        assertEquals("", viewModel.uiState.value.submittedQuery)

        // Keyboard Done and recognized speech both dispatch SubmitSearch on the current text.
        viewModel.onEvent(SearchEvent.SubmitSearch)
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("X", state.catalogRows.single().items.single().name)
        assertTrue(state.canFocusSubmittedResult("X"))
        assertFalse(state.discoverInitialized)
        viewModel.onEvent(SearchEvent.Retry)
        advanceUntilIdle()
        assertEquals(2, repository.requests.size)

        viewModel.onEvent(SearchEvent.QueryChanged("M"))
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.catalogRows.isEmpty())
        assertTrue(viewModel.uiState.value.submittedQuery.isEmpty())
        assertEquals(2, repository.requests.size)
    }

    @Test
    fun `See All retains the chosen instance and pages only its shelf when manifest identifiers and names match`() = runTest {
        val providers = listOf("https://example.test/one", "https://example.test/two")
        val repository = RecordingCatalogRepository()
        val viewModel = newViewModel(repository, providerUrls = providers)
        viewModel.onEvent(SearchEvent.QueryChanged("wolf"))
        advanceUntilIdle()
        val state = viewModel.uiState.value
        val rows = state.catalogRows
        assertEquals(providers, rows.map { it.addonBaseUrl })
        assertEquals(listOf(1, 2), rows.map { state.shelfHeadings.getValue(it.stableKey()).sourceOrdinal })
        assertTrue(state.shelfHeadings.values.all { it.showProvider })
        val chosen = rows.last()
        val route = Screen.CatalogSeeAll.createRoute(chosen.catalogId, chosen.addonId, chosen.apiType, fromSearch = true, catalogKey = chosen.stableKey())
        val key = java.net.URLDecoder.decode(route.substringAfter("&catalogKey="), "UTF-8")
        assertFalse(route.contains("example.test"))
        assertEquals(chosen, rows.catalogSeeAllRow(key, chosen.legacyKey()))
        assertEquals(chosen, rows.catalogSeeAllRow(chosen.previousStableKey(), chosen.legacyKey()))
        val caseVariant = chosen.copy(addonBaseUrl = chosen.addonBaseUrl.replace("/two", "/TWO"))
        val sameOldKey = listOf(chosen, caseVariant)
        assertEquals(null, sameOldKey.catalogSeeAllRow(chosen.previousStableKey(), chosen.legacyKey()))
        assertEquals(caseVariant, sameOldKey.catalogSeeAllRow(caseVariant.stableKey(), chosen.legacyKey()))
        assertEquals(null, rows.catalogSeeAllRow(null, chosen.legacyKey()))
        assertEquals(chosen, listOf(chosen).catalogSeeAllRow(null, chosen.legacyKey()))

        viewModel.onEvent(SearchEvent.LoadMoreCatalog(key))
        advanceUntilIdle()
        val updated = viewModel.uiState.value.catalogRows
        assertEquals(listOf(providers[1] to 100), repository.requests.filter { it.second > 0 })
        assertEquals(1, updated.first().items.size)
        assertEquals("wolf page 100", updated.catalogSeeAllRow(key, chosen.legacyKey())!!.items.last().name)
        assertEquals(providers[1], updated.last().addonBaseUrl)
    }

    @Test
    fun `paging asks for the submitted query, not what is currently typed`() = runTest {
        val repository = RecordingCatalogRepository()
        val viewModel = newViewModel(repository)

        viewModel.onEvent(SearchEvent.QueryChanged("wolf"))
        advanceUntilIdle()
        assertEquals("wolf", viewModel.uiState.value.submittedQuery)

        // Typed after the run started and never submitted. Paging must ignore it.
        viewModel.onEvent(SearchEvent.QueryChanged("wolf of wall street"))
        repository.queries.clear()

        viewModel.onEvent(SearchEvent.LoadMoreCatalog(viewModel.uiState.value.catalogRows.single().stableKey()))
        advanceUntilIdle()

        assertTrue(
            "paging made no request",
            repository.queries.isNotEmpty()
        )
        assertTrue(
            "paged the live field instead of the submitted query: ${repository.queries}",
            repository.queries.all { it == "wolf" }
        )
    }

    @Test
    fun `a page that arrives after a new search does not merge into the new rows`() = runTest {
        val repository = RecordingCatalogRepository(pageDelayMs = 500)
        val viewModel = newViewModel(repository)

        viewModel.onEvent(SearchEvent.QueryChanged("wolf"))
        advanceUntilIdle()

        viewModel.onEvent(SearchEvent.LoadMoreCatalog(viewModel.uiState.value.catalogRows.single().stableKey()))
        // Start the paging job and let it suspend inside the fake's delay. Without this the
        // dispatcher would still have it queued, and the query change below would cancel a request
        // that never ran, which is not the case being covered.
        runCurrent()

        // A new search supersedes the run the page belongs to while it is genuinely in flight.
        viewModel.onEvent(SearchEvent.QueryChanged("alpha"))
        advanceUntilIdle()

        assertEquals("alpha", viewModel.uiState.value.submittedQuery)
        val titles = viewModel.uiState.value.catalogRows.flatMap { row -> row.items.map { it.name } }
        assertFalse(
            "a page from the previous query merged into the current rows: $titles",
            titles.any { it.startsWith("wolf page") }
        )
    }

    @Test
    fun `a total failure clears placeholders and an explicit retry recovers`() = runTest {
        val repository = RecordingCatalogRepository().apply { failingCatalogs.add(CATALOG_ID) }
        val viewModel = newViewModel(repository)
        viewModel.onEvent(SearchEvent.QueryChanged("wolf"))
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.catalogRows.isEmpty())
        assertFalse(viewModel.uiState.value.isSearching)
        assertEquals("Provider unavailable", viewModel.uiState.value.error)

        repository.failingCatalogs.clear()
        viewModel.onEvent(SearchEvent.Retry)
        advanceUntilIdle()
        assertEquals("wolf", viewModel.uiState.value.catalogRows.single().items.single().name)
        assertEquals(null, viewModel.uiState.value.error)
    }

    @Test
    fun `failed rows from the previous query retire while successful rows remain`() = runTest {
        val repository = RecordingCatalogRepository()
        val viewModel = newViewModel(repository, listOf("first", "second"))
        viewModel.onEvent(SearchEvent.QueryChanged("wolf"))
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.catalogRows.size)

        repository.failingCatalogs.add("first")
        viewModel.onEvent(SearchEvent.QueryChanged("alpha"))
        advanceUntilIdle()
        val result = viewModel.uiState.value
        assertEquals("second", result.catalogRows.single().catalogId)
        assertEquals("alpha", result.catalogRows.single().items.single().name)
        assertEquals(null, result.error)

        repository.failingCatalogs.add("second")
        viewModel.onEvent(SearchEvent.QueryChanged("bravo"))
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.catalogRows.isEmpty())
        assertEquals("Provider unavailable", viewModel.uiState.value.error)
    }

    /** Answers every query, recording what it was asked for and paging indefinitely. */
    private class RecordingCatalogRepository(
        private val pageDelayMs: Long = 0L
    ) : CatalogRepository {
        val queries = mutableListOf<String>()
        val requests = mutableListOf<Pair<String, Int>>()
        val failingCatalogs = mutableSetOf<String>()

        override fun getCatalog(
            addonBaseUrl: String,
            addonId: String,
            addonName: String,
            catalogId: String,
            catalogName: String,
            type: String,
            skip: Int,
            skipStep: Int,
            extraArgs: Map<String, String>,
            supportsSkip: Boolean,
            posterScreen: com.nuvio.tv.core.poster.CustomPosterScreen
        ): Flow<NetworkResult<CatalogRow>> = flow {
            val query = extraArgs["search"].orEmpty()
            requests.add(addonBaseUrl to skip)
            emit(NetworkResult.Loading)
            if (catalogId in failingCatalogs) {
                emit(NetworkResult.Error("Provider unavailable"))
                return@flow
            }
            if (skip > 0) {
                queries.add(query)
                if (pageDelayMs > 0) delay(pageDelayMs)
            }
            emit(NetworkResult.Success(row(catalogId, query, skip).copy(addonBaseUrl = addonBaseUrl)))
        }

        private fun row(catalogId: String, query: String, skip: Int): CatalogRow = CatalogRow(
            addonId = ADDON_ID,
            addonName = "Addon",
            addonBaseUrl = "https://example.test",
            catalogId = catalogId,
            catalogName = catalogId,
            type = ContentType.MOVIE,
            items = listOf(
                MetaPreview(
                    id = "${query}_$skip",
                    type = ContentType.MOVIE,
                    name = if (skip > 0) "$query page $skip" else query,
                    poster = null,
                    posterShape = PosterShape.POSTER,
                    background = null,
                    logo = null,
                    description = null,
                    releaseInfo = null,
                    imdbRating = null,
                    genres = emptyList()
                )
            ),
            hasMore = true,
            nextSkip = skip + 100,
            supportsSkip = true
        )
    }

    private class TestAddonRepository(private val addons: List<Addon>) : AddonRepository {
        override fun getInstalledAddons(): Flow<List<Addon>> = flowOf(addons)
        override suspend fun fetchAddon(baseUrl: String): NetworkResult<Addon> = error("unused")
        override suspend fun addAddon(url: String) = error("unused")
        override suspend fun removeAddon(url: String) = error("unused")
        override suspend fun setAddonOrder(urls: List<String>) = error("unused")
        override suspend fun setAddonEnabled(url: String, enabled: Boolean) = error("unused")
    }

    @Test
    fun `matching movie and series catalog names need no provider or numbering`() {
        val movie = CatalogDescriptor(type = ContentType.MOVIE, id = "top", name = "Popular")
        val series = CatalogDescriptor(type = ContentType.SERIES, id = "top", name = "Popular")
        val provider = Addon(id = "example", name = "Example", version = "1", description = null,
            logo = null, baseUrl = "https://example.test", catalogs = listOf(movie, series),
            types = listOf(ContentType.MOVIE, ContentType.SERIES), resources = emptyList())
        val headings = searchShelfHeadings(listOf(provider to movie, provider to series))
        assertEquals(2, headings.size)
        assertTrue(headings.values.all { !it.showProvider && !it.showCatalog && it.sourceOrdinal == null })
        val second = provider.copy(displayName = "Other", baseUrl = "https://other.test")
        val duplicateType = searchShelfHeadings(listOf(provider to movie, second to movie))
        assertTrue(duplicateType.values.all { it.showProvider && !it.showCatalog && it.sourceOrdinal == null })
    }

    private fun newViewModel(
        repository: CatalogRepository,
        catalogIds: List<String> = listOf(CATALOG_ID),
        providerUrls: List<String> = listOf("https://example.test")
    ): SearchViewModel {
        val addon = Addon(
            id = ADDON_ID,
            name = "Addon",
            version = "1",
            description = null,
            logo = null,
            baseUrl = "https://example.test",
            catalogs = catalogIds.map { id ->
                CatalogDescriptor(
                    type = ContentType.MOVIE,
                    id = id,
                    name = id,
                    extra = listOf(CatalogExtra(name = "search"))
                )
            },
            types = listOf(ContentType.MOVIE),
            resources = emptyList()
        )

        val layoutPreferences = mockk<LayoutPreferenceDataStore>()
        every { layoutPreferences.discoverLocation } returns flowOf(com.nuvio.tv.domain.model.DiscoverLocation.OFF)
        every { layoutPreferences.posterCardWidthDp } returns flowOf(126)
        every { layoutPreferences.posterLabelsEnabled } returns flowOf(true)
        every { layoutPreferences.catalogAddonNameEnabled } returns flowOf(true)
        every { layoutPreferences.posterCardHeightDp } returns flowOf(189)
        every { layoutPreferences.posterCardCornerRadiusDp } returns flowOf(12)
        every { layoutPreferences.catalogTypeSuffixEnabled } returns flowOf(true)
        every { layoutPreferences.hideUnreleasedContent } returns flowOf(false)

        val history = mockk<SearchHistoryDataStore>(relaxed = true)
        every { history.recentSearches } returns flowOf(emptyList())

        val watchProgress = mockk<WatchProgressRepository>()
        every { watchProgress.observeWatchedMovieIds() } returns flowOf(emptySet())

        val watchedSeries = mockk<WatchedSeriesStateHolder>()
        every { watchedSeries.fullyWatchedSeriesIds } returns MutableStateFlow(emptySet())

        return SearchViewModel(
            addonRepository = TestAddonRepository(providerUrls.map { addon.copy(baseUrl = it) }),
            catalogRepository = repository,
            metaRepository = mockk(relaxed = true),
            discoverSelectionDataStore = mockk(relaxed = true),
            layoutPreferenceDataStore = layoutPreferences,
            searchHistoryDataStore = history,
            watchProgressRepository = watchProgress,
            watchedSeriesStateHolder = watchedSeries,
            posterOptions = mockk<PosterOptionsController>(relaxed = true),
            serverCatalog = mockk { every { searchAddons } returns flowOf(emptyList()) },
            context = mockk<Context>(relaxed = true)
        )
    }
}
