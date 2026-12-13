package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.DiscoverLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPresentationRulesTest {

    @Test
    fun `exact title leads the results across providers with stable order for ties and other titles`() {
        val catalogs = listOf(row("Series", "Deception"), row("Movies", "Inception theory", "Inception", "Interstellar"),
            row("Other", "INCEPTION"))
        val ranked = catalogs.exactTitleFirst(" inception ")
        assertEquals(listOf("Movies", "Other", "Series"), ranked.map { it.catalogId })
        assertEquals(listOf("Inception", "Inception theory", "Interstellar"), ranked.first().items.map { it.name })
        assertTrue(catalogs === catalogs.exactTitleFirst("unknown"))
    }

    @Test
    fun `live search waits for two characters and explicit submission can search for one`() {
        assertEquals("", submittedSearchQuery("a"))
        assertEquals("a", submittedSearchQuery(" a ", explicit = true))
        assertEquals("ab", submittedSearchQuery(" ab "))
    }

    @Test
    fun `discover shortcut honors disabled and legacy sidebar preferences`() {
        assertFalse(DiscoverLocation.OFF.showSearchShortcut)
        assertTrue(DiscoverLocation.IN_SEARCH.showSearchShortcut)
        assertTrue(DiscoverLocation.IN_SIDEBAR.showSearchShortcut)
    }

    @Test
    fun `stored discover catalog is restored across media types`() {
        val current = discoverCatalog("current", "movie")
        val stored = discoverCatalog("stored", "series")

        val selected = resolveDiscoverCatalog(
            catalogs = listOf(current, stored),
            preferredKey = stored.key,
            currentKey = current.key
        )

        assertEquals(stored, selected)
    }

    @Test
    fun `current discover catalog is retained when stored catalog is unavailable`() {
        val current = discoverCatalog("current", "movie")

        val selected = resolveDiscoverCatalog(
            catalogs = listOf(discoverCatalog("first", "movie"), current),
            preferredKey = "missing",
            currentKey = current.key
        )

        assertEquals(current, selected)
    }

    @Test
    fun `available exact title can receive focus while another provider is pending`() {
        val state = SearchUiState(query = "Inception", submittedQuery = "Inception", resultsQuery = "Inception",
            isSearching = true, catalogRows = listOf(row("Movies", "Inception")))
        assertTrue(state.canFocusSubmittedResult("Inception"))
        assertFalse(state.copy(resultsQuery = "Previous").canFocusSubmittedResult("Inception"))
        assertFalse(state.copy(query = "Inception 2").canFocusSubmittedResult("Inception"))
        assertFalse(state.canFocusSubmittedResult(null)) // Viewer navigated away while results were pending.
        val fuzzy = state.copy(catalogRows = listOf(row("Series", "Deception")))
        assertFalse(fuzzy.canFocusSubmittedResult("Inception"))
        assertTrue(fuzzy.copy(isSearching = false).canFocusSubmittedResult("Inception"))
    }

    @Test
    fun `best match requires a real whole title and excludes partial input`() {
        val item = row("Movies", "Inception").items.single()
        assertTrue(item.matchesSearchTitle(" inception "))
        assertFalse(item.matchesSearchTitle("Inceptio"))
        assertFalse(item.matchesSearchTitle(""))
        assertFalse(item.copy(id = "__placeholder_movie").matchesSearchTitle("Inception"))
    }

    private fun row(catalog: String, vararg titles: String) = CatalogRow(
        addonId = catalog, addonName = catalog, addonBaseUrl = "https://example.test/$catalog",
        catalogId = catalog, catalogName = catalog, type = ContentType.MOVIE,
        items = titles.mapIndexed { index, name ->
            MetaPreview(id = "$catalog/$index", type = ContentType.MOVIE, name = name,
                poster = null, posterShape = PosterShape.POSTER, background = null,
                logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
        }
    )

    private fun discoverCatalog(key: String, type: String) = DiscoverCatalog(
        key = key,
        addonId = "addon",
        addonName = "Addon",
        addonBaseUrl = "https://example.com",
        catalogId = key,
        catalogName = key,
        type = type,
        genres = emptyList(),
        supportsSkip = false,
        skipStep = 100
    )
}
