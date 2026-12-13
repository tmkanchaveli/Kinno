package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.tmdb.TmdbCollectionSourceResolver
import com.nuvio.tv.core.trakt.TraktPublicListSourceResolver
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.CatalogRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFeaturedSourceLoaderTest {
    private val tmdbSource = TmdbCollectionSource(TmdbCollectionSourceType.LIST, "TMDB list", tmdbId = 7)
    private val traktSource = TraktCollectionSource("Public list", 9)
    private fun request(sources: List<CollectionSource>, hide: Boolean = false, addons: List<Addon> = listOf(FeaturedTestData.addon())) =
        HomeFeaturedRequest(FeaturedTestData.context().copy(language = "fr", hideUnreleased = hide, addons = addons),
            "featured", CollectionFolder("a", "Folder", sources = sources), LocalDate.of(2026, 11, 17))

    @Test fun allExistingSourceTypesMergeInConfiguredOrderDespiteCompletionOrderAndKeepProviderMetadata() = runTest {
        val catalogs = mockk<CatalogRepository>(); val tmdb = mockk<TmdbCollectionSourceResolver>(); val trakt = mockk<TraktPublicListSourceResolver>()
        val addon = FeaturedTestData.addon().copy(catalogs = listOf(CatalogDescriptor(ContentType.MOVIE,
            id = "featured", name = "Movies", pageSize = 50, extraSupported = listOf("skip"))))
        val addonRow = FeaturedTestData.row(listOf(FeaturedTestData.meta("7"), FeaturedTestData.meta("8")))
        val tmdbRow = FeaturedTestData.row(listOf(FeaturedTestData.meta("7", ContentType.SERIES)), "").copy(addonId = "tmdb")
        every { catalogs.getCatalog(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns flow {
            delay(20); emit(NetworkResult.Success(addonRow))
        }
        every { tmdb.resolveForLanguage(tmdbSource, 1, "fr") } returns flowOf(NetworkResult.Success(tmdbRow))
        every { trakt.resolve(traktSource, 1) } returns flowOf(NetworkResult.Error("Unavailable"))
        val loader = HomeFeaturedSourceLoader(catalogs, tmdb, trakt, StandardTestDispatcher(testScheduler))
        val result = loader.fetch(request(listOf(FeaturedTestData.source("Drama"), tmdbSource, traktSource), addons = listOf(addon)))
        assertEquals(listOf("movie:7", "series:7", "movie:8"), result.entries.map { "${it.preview.apiType}:${it.preview.id}" })
        assertTrue(result.failed); assertTrue(result.entries.all { it.catalog.items.isEmpty() })
        assertEquals("https://provider.invalid", result.entries.first().catalog.addonBaseUrl)
        verify(exactly = 1) { catalogs.getCatalog("https://provider.invalid", "provider", "provider", "featured", "Movies",
            "movie", 0, 50, mapOf("genre" to "Drama"), true, CustomPosterScreen.HOME) }
    }

    @Test fun timeoutRetainsACompletedValidSourceAndCancelsTheSlowSource() = runTest {
        val catalogs = mockk<CatalogRepository>(); val tmdb = mockk<TmdbCollectionSourceResolver>(); val trakt = mockk<TraktPublicListSourceResolver>()
        var cancelled = false
        every { tmdb.resolveForLanguage(tmdbSource, 1, "fr") } returns flowOf(NetworkResult.Success(FeaturedTestData.row(listOf(FeaturedTestData.meta("valid")))))
        every { trakt.resolve(traktSource, 1) } returns flow {
            try { delay(10_000); emit(NetworkResult.Success(FeaturedTestData.row(emptyList()))) }
            finally { cancelled = true }
        }
        val result = HomeFeaturedSourceLoader(catalogs, tmdb, trakt, StandardTestDispatcher(testScheduler), 100)
            .fetch(request(listOf(tmdbSource, traktSource)))
        assertTrue(result.failed); assertTrue(cancelled); assertEquals(listOf("valid"), result.entries.map { it.preview.id })
    }

    @Test fun externalCancellationPropagatesInsteadOfBecomingAnErrorPublication() = runTest {
        val catalogs = mockk<CatalogRepository>(); val tmdb = mockk<TmdbCollectionSourceResolver>(); val trakt = mockk<TraktPublicListSourceResolver>()
        var cancelled = false
        every { tmdb.resolveForLanguage(tmdbSource, 1, "fr") } returns flow {
            try { delay(10_000); emit(NetworkResult.Success(FeaturedTestData.row(emptyList()))) }
            finally { cancelled = true }
        }
        val loader = HomeFeaturedSourceLoader(catalogs, tmdb, trakt, StandardTestDispatcher(testScheduler))
        val pending = backgroundScope.async { loader.fetch(request(listOf(tmdbSource))) }
        runCurrent(); pending.cancel(); runCurrent(); assertTrue(pending.isCancelled); assertTrue(cancelled)
    }

    @Test fun releaseFilteringUsesExistingSourceSpecificMissingDateRules() = runTest {
        val catalogs = mockk<CatalogRepository>(); val tmdb = mockk<TmdbCollectionSourceResolver>(); val trakt = mockk<TraktPublicListSourceResolver>()
        every { catalogs.getCatalog(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            flowOf(NetworkResult.Success(FeaturedTestData.row(listOf(FeaturedTestData.meta("addon-unknown", release = null), FeaturedTestData.meta("addon-future", release = "2099")))))
        every { tmdb.resolveForLanguage(tmdbSource, 1, "fr") } returns flowOf(NetworkResult.Success(FeaturedTestData.row(listOf(
            FeaturedTestData.meta("tmdb-unknown", release = null), FeaturedTestData.meta("released")))))
        val result = HomeFeaturedSourceLoader(catalogs, tmdb, trakt, StandardTestDispatcher(testScheduler))
            .fetch(request(listOf(FeaturedTestData.source(), tmdbSource), hide = true))
        assertEquals(listOf("addon-unknown", "released"), result.entries.map { it.preview.id })
    }

    @Test fun disabledOrAbsentDeclaredAddonCannotBeUsedThroughAnotherProfileOrFallback() = runTest {
        val catalogs = mockk<CatalogRepository>(); val tmdb = mockk<TmdbCollectionSourceResolver>(); val trakt = mockk<TraktPublicListSourceResolver>()
        val loader = HomeFeaturedSourceLoader(catalogs, tmdb, trakt, StandardTestDispatcher(testScheduler))
        val disabled = FeaturedTestData.addon().copy(enabled = false)
        val result = loader.fetch(request(listOf(FeaturedTestData.source()), addons = listOf(disabled)))
        assertTrue(result.failed); assertTrue(result.entries.isEmpty())
        verify(exactly = 0) { catalogs.getCatalog(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test fun currentProfileUrlOrderEnabledStatesAndCredentialCaseFilterTheCachedAddonEmission() {
        val a = FeaturedTestData.addon("https://one.invalid/Path?token=Case", "a")
        val b = FeaturedTestData.addon("https://two.invalid", "b")
        val old = FeaturedTestData.addon("https://old-profile.invalid", "old")
        val result = configuredFeaturedAddons(listOf("https://two.invalid/manifest.json", "HTTPS://ONE.INVALID/Path/manifest.json?token=Case"),
            mapOf("https://two.invalid" to false), mapOf(a.baseUrl to "Current name"), listOf(old, b, a))
        assertEquals(listOf("a"), result.map { it.id }); assertEquals("Current name", result.single().displayName)
        assertTrue(configuredFeaturedAddons(listOf("https://one.invalid/path?token=case"), emptyMap(), emptyMap(), listOf(a)).isEmpty())
        assertEquals(listOf("b", "a"), configuredFeaturedAddons(listOf(b.baseUrl, a.baseUrl), emptyMap(), emptyMap(), listOf(a, b)).map { it.id })
    }

    @Test fun roundRobinDedupAndPreviewLimitKeepActualMediaNamespaces() {
        val a = listOf(FeaturedTestData.entry("7"), FeaturedTestData.entry("8"))
        val b = listOf(FeaturedTestData.entry("7", ContentType.SERIES), FeaturedTestData.entry("8"), FeaturedTestData.entry("9"))
        val merged = mergeFeaturedSources(listOf(a, b))
        assertEquals(listOf("movie:7", "series:7", "movie:8", "movie:9"), merged.map { "${it.preview.apiType}:${it.preview.id}" })
        assertEquals(2, mergeFeaturedSources(listOf(a, b), 2).size)
    }
}
