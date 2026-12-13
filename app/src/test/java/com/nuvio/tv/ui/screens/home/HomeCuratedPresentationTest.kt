package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.stableKey
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic

class HomeCuratedPresentationTest {
    private fun preview(id: String, name: String = id) = MetaPreview(id, ContentType.MOVIE, name = name,
        poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
        description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
    private fun presentation(vararg keys: String) = keys.map { HeroCarouselRow(it, it, 0, StableList()) }
        .let { ModernHomePresentationState(it.asStable(), buildCarouselRowLookups(it)) }
    private fun build(base: ModernHomePresentationState = presentation(), state: HomeCuratedRowsState = HomeCuratedRowsState(),
        enabled: List<CatalogRow> = emptyList(), cache: HomeCuratedPresentationCache = HomeCuratedPresentationCache()) =
        addHomeCuratedRows(base, state, enabled, false, false, cache)
    private fun catalog(url: String, items: List<MetaPreview> = listOf(preview("provider"))) =
        CatalogRow("addon", "Provider", "https://addon.invalid", url, "Provider title", ContentType.MOVIE, items = items)

    @Test fun continueWatchingStaysFirstThenAllNineSourcesThenExistingRows() {
        val result = build(presentation("ordinary1", MODERN_CONTINUE_WATCHING_ROW_KEY, "ordinary2"))
        assertEquals(listOf(MODERN_CONTINUE_WATCHING_ROW_KEY) + HOME_CATALOGS.map { HOME_CURATED_PREFIX + it.id } +
            listOf("ordinary1", "ordinary2"), result.rows.list.map { it.key })
        assertEquals(0, result.lookups.rowIndexByKey.map[MODERN_CONTINUE_WATCHING_ROW_KEY])
    }

    @Test fun noExistingContentStillHasNineStableEightItemLoadingRows() {
        val result = build()
        assertEquals(9, result.rows.list.size)
        result.rows.list.forEach { row ->
            assertTrue(row.isLoading)
            assertEquals(8, row.items.list.size)
            assertTrue(row.items.list.all { it.imageUrl == PLACEHOLDER_IMAGE_URL })
            assertTrue(row.items.list.all { (it.payload as ModernPayload.Catalog).itemId.startsWith("__placeholder_") })
            assertEquals(row.items.list.map { it.key }.toSet(), result.lookups.activeItemKeysByRow.map[row.key])
        }
    }

    @Test fun emptyAndFailedSourcesRetainTheirRowSlotWithoutFakeCards() {
        val state = HomeCuratedRowsState(shelves = mapOf(
            "trending_movies" to HomeCuratedShelfState(HomeCuratedPhase.ERROR),
            "trending_shows" to HomeCuratedShelfState(HomeCuratedPhase.EMPTY),
        ))
        val result = build(state = state)
        assertEquals(HOME_CATALOGS.map { HOME_CURATED_PREFIX + it.id }, result.rows.list.map { it.key })
        assertTrue(result.rows.list.take(2).all { it.items.list.isEmpty() && !it.isLoading })
    }

    @Test fun publicArtworkRespectsProviderAvailabilityExistingArtAndCustomPosters() {
        val imdb = "tt28535715"
        val guest = preview(imdb).copy(imdbId = imdb)
        val ready = HomeCuratedRowsState(shelves = mapOf(
            "trending_movies" to HomeCuratedShelfState(HomeCuratedPhase.READY, listOf(guest))))
        val cache = HomeCuratedPresentationCache()
        fun card(state: HomeCuratedRowsState = ready, enabled: Boolean = true, matched: List<CatalogRow> = emptyList(),
                 pattern: String = "") = addHomeCuratedRows(presentation(), state, matched, true, false, cache,
            posterPattern = pattern, allowPublicArtwork = enabled).rows.list.first().items.list.single()
        assertEquals("https://images.metahub.space/background/medium/$imdb/img", card().imageUrl)
        assertNull(card(enabled = false).heroPreview.frozenBackdropUrl)
        assertNull(card(matched = listOf(catalog(HOME_CATALOGS.first().url, listOf(guest)))).imageUrl)
        fun withItem(item: MetaPreview) = ready.copy(shelves = mapOf("trending_movies" to HomeCuratedShelfState(HomeCuratedPhase.READY, listOf(item))))
        assertNull(card(withItem(guest.copy(imdbId = "tt1/foreign"))).imageUrl)
        assertEquals("https://art.example/own", card(withItem(guest.copy(background = "https://art.example/own"))).imageUrl)
        val sparse = guest.copy(imdbId = null, poster = " ", background = "https://art.example/own")
        assertEquals("https://images.metahub.space/poster/small/$imdb/img", card(withItem(sparse)).metaPreview!!.poster)
        assertEquals(" ", card(withItem(sparse.copy(id = "local:42"))).metaPreview!!.poster)
        assertEquals("https://custom.example/landscape/$imdb", card(pattern = "https://custom.example/{shape}/{imdb_id}").imageUrl)
    }

    @Test fun progressAndHydrationKeepTypedIdentityAndReuseEveryUnchangedRow() {
        val cache = HomeCuratedPresentationCache()
        val a = preview("tmdb:5", "Source title")
        val firstState = HomeCuratedRowsState(shelves = mapOf("trending_movies" to HomeCuratedShelfState(HomeCuratedPhase.LOADING, listOf(a))))
        val first = build(state = firstState, cache = cache)
        val secondState = firstState.copy(shelves = firstState.shelves +
            ("trending_movies" to HomeCuratedShelfState(HomeCuratedPhase.READY, listOf(a.copy(name = "Hydrated title", poster = "https://image.invalid/5.jpg"), preview("tt1234567")))))
        val second = build(state = secondState, cache = cache)
        val firstItem = first.rows.list.first().items.list.first()
        val secondItem = second.rows.list.first().items.list.first()
        assertEquals("kinno_curated:trending_movies:movie:tmdb:5", secondItem.key)
        assertEquals(firstItem.key, secondItem.key)
        assertEquals((firstItem.payload as ModernPayload.Catalog).focusKey, (secondItem.payload as ModernPayload.Catalog).focusKey)
        assertEquals("Hydrated title", secondItem.title)
        assertEquals(2, second.rows.list.first().items.list.size)
        for (index in 1..8) assertSame(first.rows.list[index], second.rows.list[index])
    }

    @Test fun exactEnabledPublicSourceIsReusedAndOnlyItsOldRowIsRemoved() {
        val original = catalog(HOME_CATALOGS.first().url.removeSuffix("/json") + "/", listOf(preview("two"), preview("one")))
        val base = presentation(original.stableKey(), "unrelated")
        val result = build(base, enabled = listOf(original))
        val row = result.rows.list.first()
        assertEquals("Trending in Movies", row.title)
        assertEquals(listOf("two", "one"), row.items.list.map { (it.payload as ModernPayload.Catalog).itemId })
        assertFalse(row.isLoading)
        assertFalse(result.rows.list.any { it.key == original.stableKey() })
        assertEquals("unrelated", result.rows.list.last().key)
    }

    @Test fun disabledOrSameNamedDifferentProviderCannotSuppressBuiltins() {
        val disabled = catalog(HOME_CATALOGS.first().url)
        val other = catalog("https://other.invalid/lists/snoak/trending-movies").copy(catalogName = "Trending in Movies")
        val result = build(presentation(disabled.stableKey(), other.stableKey()), enabled = listOf(other))
        assertTrue(result.rows.list.first().isLoading)
        assertTrue(result.rows.list.any { it.key == disabled.stableKey() })
        assertTrue(result.rows.list.any { it.key == other.stableKey() })
        assertTrue(matchedHomeCatalogSources(listOf(other)).isEmpty())
    }

    @Test fun onlyWholeAllowlistedUrlsInExplicitSourceFieldsMatch() {
        val url = HOME_CATALOGS.first().url
        val extra = catalog("custom").copy(extraArgs = mapOf("source" to url))
        assertEquals(extra, matchedHomeCatalogSources(listOf(extra))["trending_movies"])
        val baseUrl = catalog("custom").copy(addonBaseUrl = url)
        assertEquals(baseUrl, matchedHomeCatalogSources(listOf(baseUrl))["trending_movies"])
        val invalid = listOf("$url?key=untrusted", "$url.evil", "https://mdblist.com.evil/lists/snoak/trending-movies/json", "prefix:$url")
        invalid.forEach { assertTrue(matchedHomeCatalogSources(listOf(catalog(it))).isEmpty()) }
        assertTrue(matchedHomeCatalogSources(listOf(catalog(url, emptyList()))).isEmpty())
    }

    @Test fun realCardsDeduplicateTypedIdsAndTopTenCapWithoutReordering() {
        val items = (1..15).map { preview("tmdb:$it") }
        val state = HomeCuratedRowsState(shelves = mapOf("top10_movies" to HomeCuratedShelfState(HomeCuratedPhase.READY,
            items.take(1) + items)))
        val row = build(state = state).rows.list.first { it.key == HOME_CURATED_PREFIX + "top10_movies" }
        assertEquals((1..10).map { "tmdb:$it" }, row.items.list.map { (it.payload as ModernPayload.Catalog).itemId })
    }

    @Test fun comingSoonReuseDropsKnownPastAndTodayButKeepsUnknownAndYearOnly() {
        val source = HOME_CATALOGS.first { it.id == "coming_soon" }
        val clock = Clock.fixed(Instant.parse("2026-11-15T23:59:59Z"), ZoneOffset.UTC)
        val existing = catalog(source.url, listOf(
            preview("past").copy(released = "2026-11-14"),
            preview("today").copy(released = "2026-11-15T23:59:59Z"),
            preview("future").copy(released = "2026-11-16"),
            preview("unknown"), preview("yearOnly").copy(releaseInfo = "2020"),
        ))
        assertEquals(listOf("future", "unknown", "yearOnly"),
            matchedHomeCatalogSources(listOf(existing), hideUnreleased = true, clock = clock)
                .getValue("coming_soon").items.map { it.id })
        val allPast = existing.copy(items = existing.items.take(2))
        assertFalse("All-past source must not suppress a fresh built-in fetch",
            matchedHomeCatalogSources(listOf(allPast), clock = clock).containsKey("coming_soon"))
    }

    @Test fun ordinaryExactSourceReuseRespectsExistingHideUnreleasedPreference() {
        val clock = Clock.fixed(Instant.parse("2026-11-15T12:00:00Z"), ZoneOffset.UTC)
        val existing = catalog(HOME_CATALOGS.first().url, listOf(
            preview("futureYear").copy(releaseInfo = "2027"),
            preview("futureDate").copy(released = "2026-12-01"),
            preview("unknown"),
        ))
        assertEquals(3, matchedHomeCatalogSources(listOf(existing), hideUnreleased = false, clock = clock)
            .getValue("trending_movies").items.size)
        assertEquals(listOf("unknown"), matchedHomeCatalogSources(listOf(existing), hideUnreleased = true, clock = clock)
            .getValue("trending_movies").items.map { it.id })
    }

    @Test fun recreatedBindingsReuseTheOwnersMappedRowsWithoutRetainingUi() {
        val ownerCache = HomeCuratedPresentationCache()
        val state = HomeCuratedRowsState(shelves = mapOf("trending_movies" to
            HomeCuratedShelfState(HomeCuratedPhase.READY, listOf(preview("one")))))
        fun binding() = HomeCuratedRowsBinding(state.copy(), {}, {}, presentationCache = ownerCache)
        val firstBinding = binding()
        val first = build(state = firstBinding.state, cache = firstBinding.presentationCache)
        val returnedBinding = binding()
        val returned = build(state = returnedBinding.state, cache = returnedBinding.presentationCache)
        assertNotSame(firstBinding, returnedBinding)
        first.rows.list.indices.forEach { assertSame(first.rows.list[it], returned.rows.list[it]) }
    }

    @Test fun profileLanguageKeyAndReadinessChangesDiscardPriorMappedRows() {
        val cache = HomeCuratedPresentationCache()
        val initial = HomeCuratedContext(1, "en-US", 1L, true)
        cache.configure(initial)
        val original = build(cache = cache)
        cache.configure(initial)
        assertSame(original.rows.list.first(), build(cache = cache).rows.list.first())
        for (context in listOf(initial.copy(profileId = 2), initial.copy(language = "fr-FR"),
            initial.copy(configurationRevision = 2L), initial.copy(ready = false), initial.copy(hideUnreleased = true))) {
            cache.configure(initial)
            val before = build(cache = cache)
            cache.configure(context)
            val next = build(cache = cache)
            assertNotSame(before.rows.list.first(), next.rows.list.first())
        }
    }

    @Test fun localeAndTimeZoneChangesInvalidateFormattingWithoutClearingOnEveryCall() {
        var formatting = "en-US" to "UTC"
        val cache = HomeCuratedPresentationCache { formatting }
        val original = build(cache = cache)
        assertSame(original.rows.list.first(), build(cache = cache).rows.list.first())
        formatting = "fr-FR" to "UTC"
        val translated = build(cache = cache)
        assertNotSame(original.rows.list.first(), translated.rows.list.first())
        formatting = "fr-FR" to "Asia/Tbilisi"
        val rezoned = build(cache = cache)
        assertNotSame(translated.rows.list.first(), rezoned.rows.list.first())
        assertSame(rezoned.rows.list.first(), build(cache = cache).rows.list.first())
    }

    @Test fun retainedCacheStillRechecksEligibilityAcrossMidnight() {
        val cache = HomeCuratedPresentationCache()
        val state = HomeCuratedRowsState(shelves = mapOf("coming_soon" to
            HomeCuratedShelfState(HomeCuratedPhase.READY, listOf(
                preview("releasesAtMidnight").copy(released = "2026-11-16"), preview("unknown")))))
        fun at(instant: String) = addHomeCuratedRows(presentation(), state, emptyList(), false, false, cache,
            clock = Clock.fixed(Instant.parse(instant), ZoneOffset.UTC))
            .rows.list.first { it.key == HOME_CURATED_PREFIX + "coming_soon" }
        // The JVM android.jar supplies no date-pattern implementation. Native
        // HomeReleaseDateFormattingTest covers that platform API; this test owns
        // the retained cache's real before/after-midnight eligibility boundary.
        mockkStatic(android.text.format.DateFormat::class)
        try {
            every { android.text.format.DateFormat.getBestDateTimePattern(any(), any()) } returns "d MMMM yyyy"
            val before = at("2026-11-15T23:59:59Z")
            val after = at("2026-11-16T00:00:00Z")
            assertEquals(2, before.items.list.size)
            assertEquals(listOf("unknown"), after.items.list.map { (it.payload as ModernPayload.Catalog).itemId })
            assertNotSame(before, after)
        } finally {
            unmockkStatic(android.text.format.DateFormat::class)
        }
    }

    @Test fun hiddenKinnoShelfLeavesIndependentlyEnabledExactSourceAddonUntouched() {
        val source = catalog(HOME_CATALOGS.first().url)
        val base = presentation(source.stableKey(), "ordinary")
        val result = addHomeCuratedRows(base, HomeCuratedRowsState(), listOf(source), false, false,
            HomeCuratedPresentationCache(), enabledIds = emptySet())
        assertEquals(base.rows.list, result.rows.list)
        assertSame(base.rows.list.first(), result.rows.list.first())
        assertTrue(result.rows.list.none { it.key.startsWith(HOME_CURATED_PREFIX) })
    }

}
