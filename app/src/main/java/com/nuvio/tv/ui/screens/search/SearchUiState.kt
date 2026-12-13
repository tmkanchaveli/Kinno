package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.Immutable
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.catalogRowStableKey
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.domain.model.MetaPreview

internal const val MIN_LIVE_QUERY_LENGTH = 2

internal fun submittedSearchQuery(rawQuery: String, explicit: Boolean = false): String =
    rawQuery.trim().takeIf { explicit || it.length >= MIN_LIVE_QUERY_LENGTH }.orEmpty()

// Legacy sidebar placement keeps its entry under the horizontal TV shell.
internal val DiscoverLocation.showSearchShortcut: Boolean
    get() = this != DiscoverLocation.OFF

internal fun MetaPreview.matchesSearchTitle(query: String): Boolean =
    query.isNotBlank() && !id.startsWith("__placeholder_") && name.trim().equals(query.trim(), ignoreCase = true)

/** Promote whole-title matches across providers, preserving provider order for every tie. */
internal fun List<CatalogRow>.exactTitleFirst(query: String): List<CatalogRow> {
    val title = query.trim()
    if (title.isEmpty()) return this
    val matches = mutableListOf<CatalogRow>()
    val others = mutableListOf<CatalogRow>()
    for (row in this) {
        val (exact, remaining) = row.items.partition { it.matchesSearchTitle(title) }
        if (exact.isEmpty()) {
            others += row
        } else {
            matches += row.copy(items = exact + remaining)
        }
    }
    return if (matches.isEmpty()) this else matches + others
}

/** A confirmed search can hand off focus as soon as this query has a whole-title match. */
internal fun SearchUiState.canFocusSubmittedResult(pending: String?): Boolean {
    if (pending.isNullOrBlank() || pending != submittedQuery.trim() || pending != resultsQuery || query.trim() != pending) return false
    val first = catalogRows.firstNotNullOfOrNull { row ->
        row.items.firstOrNull { !it.id.startsWith("__placeholder_") }
    } ?: return false
    return !isSearching || first.matchesSearchTitle(pending)
}

data class SearchShelfHeading(
    val showProvider: Boolean,
    val showCatalog: Boolean,
    val sourceOrdinal: Int? = null
)

/** Keep headings stable in configured order, even when results arrive or move into Best match. */
internal fun searchShelfHeadings(targets: List<Pair<Addon, CatalogDescriptor>>): Map<String, SearchShelfHeading> {
    // A provider's Movies and Series shelves are distinct even if both are called Popular.
    // Disambiguate within a media type only. Never display a provider URL as an identifier.
    data class Shelf(val type: String, val provider: String, val name: String)
    val shelves = targets.map { (addon, catalog) ->
        Shelf(catalog.apiType.lowercase(), addon.displayName.trim().lowercase(), catalog.name.trim().lowercase())
    }
    val typeCounts = shelves.groupingBy { it.type }.eachCount()
    val providerCounts = shelves.groupingBy { it.type to it.provider }.eachCount()
    val shelfCounts = shelves.groupingBy { it }.eachCount()
    val occurrences = mutableMapOf<Shelf, Int>()
    return buildMap {
        targets.forEachIndexed { index, (addon, catalog) ->
            val shelf = shelves[index]
            val ordinal = if (shelfCounts.getValue(shelf) > 1) {
                (occurrences.getOrDefault(shelf, 0) + 1).also { occurrences[shelf] = it }
            } else null
            val heading = SearchShelfHeading(
                showProvider = typeCounts.getValue(shelf.type) > 1,
                showCatalog = providerCounts.getValue(shelf.type to shelf.provider) > 1,
                sourceOrdinal = ordinal
            )
            put(catalogRowStableKey(addon.id, addon.baseUrl, catalog.apiType, catalog.id), heading)
        }
    }
}

@Immutable
data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val resultsQuery: String = "",
    val isSearching: Boolean = false,
    val error: String? = null,
    val needsSearchCatalog: Boolean = false,
    val catalogRows: List<CatalogRow> = emptyList(),
    val shelfHeadings: Map<String, SearchShelfHeading> = emptyMap(),
    val installedAddons: List<Addon> = emptyList(),
    val discoverLocation: DiscoverLocation = DiscoverLocation.IN_SEARCH,
    val discoverInitialized: Boolean = false,
    val discoverLoading: Boolean = false,
    val discoverLoadingMore: Boolean = false,
    val discoverRequestFailed: Boolean = false,
    val discoverCatalogs: List<DiscoverCatalog> = emptyList(),
    val selectedDiscoverType: String = "movie",
    val selectedDiscoverCatalogKey: String? = null,
    val selectedDiscoverGenre: String? = null,
    val discoverResults: List<MetaPreview> = emptyList(),
    val pendingDiscoverResults: List<MetaPreview> = emptyList(),
    val discoverHasMore: Boolean = true,
    val discoverPage: Int = 1,
    val posterLabelsEnabled: Boolean = true,
    val catalogAddonNameEnabled: Boolean = true,
    val catalogTypeSuffixEnabled: Boolean = true,
    val posterCardWidthDp: Int = 126,
    val posterCardHeightDp: Int = 189,
    val posterCardCornerRadiusDp: Int = 12,
    val recentSearches: List<String> = emptyList(),
    val suggestions: List<String> = emptyList()
)

@Immutable
data class DiscoverCatalog(
    val key: String,
    val addonId: String,
    val addonName: String,
    val addonBaseUrl: String,
    val catalogId: String,
    val catalogName: String,
    val type: String,
    val genres: List<String>,
    val supportsSkip: Boolean,
    val skipStep: Int
)
