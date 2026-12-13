package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import com.nuvio.tv.core.poster.withCustomPosterUrl
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.ui.util.asStable
import java.util.Locale

internal fun buildHomeNetworkRow(
    state: HomeNetworkRailState, title: String, landscape: Boolean,
    showRatings: Boolean, posterPattern: String = "",
): HeroCarouselRow {
    val catalog = CatalogRow("nuviofork_tmdb", "TMDB", "", "network_${state.network.id}",
        title, ContentType.SERIES, items = state.items, hasMore = false)
    val row = HeroCarouselRow(
        key = HOME_NETWORK_ROW_KEY, title = title, globalRowIndex = -2,
        items = state.items.map { buildCatalogItem(it.withCustomPosterUrl(posterPattern), catalog, landscape, 0, showImdbRatings = showRatings) }.asStable(),
        apiType = "series",
    )
    return row
}

internal fun buildHomeGenreRow(
    state: HomeGenreRailState, title: String, landscape: Boolean,
    showRatings: Boolean, posterPattern: String = "",
): HeroCarouselRow {
    val catalog = CatalogRow("kinno_genres", "TMDB", "", "genre_${state.genre.id}",
        title, ContentType.MOVIE, items = state.items, hasMore = false)
    val row = HeroCarouselRow(HOME_GENRE_ROW_KEY, title, -3,
        state.items.map { item ->
            // TMDB movie and series numeric IDs are separate namespaces.
            buildCatalogItem(item.withCustomPosterUrl(posterPattern), catalog.copy(type = item.type, rawType = item.apiType), landscape, 0,
                showImdbRatings = showRatings)
        }.asStable())
    return row
}

/** Map only consumed fields; status, progress completion and return-focus remain in live bindings. */
@Composable
internal fun rememberAddedHomePresentation(
    base: ModernHomePresentationState,
    network: HomeNetworkRailState?, genre: HomeGenreRailState?,
    customization: HomeCustomizationPreferences?,
    networkTitle: String, genreTitle: String,
    landscape: Boolean, showRatings: Boolean, posterPattern: String = "",
    featured: HomeFeaturedRailState? = null,
): ModernHomePresentationState {
    // buildCatalogItem uses default-locale numeric formatting. Observe configuration
    // changes and key the actual formatter locale without changing that contract.
    val configuredLocales = LocalConfiguration.current.locales
    val formatterLocale = Locale.getDefault()
    val networkRow = remember(network?.profileId, network?.network?.id, network?.items,
        networkTitle, landscape, showRatings, posterPattern, configuredLocales, formatterLocale) {
        network?.let { buildHomeNetworkRow(it, networkTitle, landscape, showRatings, posterPattern) }
    }
    val genreRow = remember(genre?.profileId, genre?.genre?.id, genre?.items,
        genreTitle, landscape, showRatings, posterPattern, configuredLocales, formatterLocale) {
        genre?.let { buildHomeGenreRow(it, genreTitle, landscape, showRatings, posterPattern) }
    }
    val featuredBase = featured?.rowKey?.let { key -> base.rows.list.firstOrNull { it.key == key } }
    val featuredRow = remember(featuredBase, featured?.profileId, featured?.collection?.id,
        featured?.selected?.folder?.id, featured?.entries, landscape, showRatings, posterPattern, configuredLocales, formatterLocale) {
        if (featuredBase != null && featured != null) buildHomeFeaturedRow(featuredBase, featured, landscape, showRatings, posterPattern) else null
    }
    if (networkRow == null && genreRow == null && customization == null && featuredRow == null) return base
    val needsDiscoverySetup = network?.phase == HomeNetworkPhase.SETUP || genre?.phase == HomeGenrePhase.SETUP
    return remember(base.rows, networkRow, genreRow, network?.profileId, genre?.profileId,
        customization?.sectionOrder, customization?.hiddenSections, featuredRow, featured?.profileId, needsDiscoverySetup) {
        assembleAddedHomePresentation(base, networkRow, genreRow, customization, featuredRow, needsDiscoverySetup)
    }
}

/** Reuse all source row objects and compute the unchanged lookups once, from visible rows. */
internal fun assembleAddedHomePresentation(
    base: ModernHomePresentationState,
    networkRow: HeroCarouselRow?, genreRow: HeroCarouselRow?,
    customization: HomeCustomizationPreferences?,
    featuredRow: HeroCarouselRow? = null,
    needsDiscoverySetup: Boolean = false,
): ModernHomePresentationState {
    if (networkRow == null && genreRow == null && customization == null && featuredRow == null) return base
    val rows = base.rows.list.map { if (featuredRow != null && it.key == featuredRow.key) featuredRow else it }.toMutableList()
    val afterContinueWatching = rows.indexOfFirst { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY } + 1
    networkRow?.let { rows.add(afterContinueWatching, it) }
    genreRow?.let {
        val networkIndex = rows.indexOfFirst { it.key == HOME_NETWORK_ROW_KEY }
        rows.add(if (networkIndex >= 0) networkIndex + 1 else afterContinueWatching, it)
    }
    val orderedRows = customization?.let { customizeAddedHomeRowList(rows, it) } ?: rows
    // A fresh profile can browse public and add-on catalogs before connecting TMDB.
    // Keep the setup routes available and respect a viewer's explicit section order.
    val finalRows = if (needsDiscoverySetup && customization?.sectionOrder.isNullOrEmpty()) {
        val (setup, discovery) = orderedRows.partition { it.key == HOME_NETWORK_ROW_KEY || it.key == HOME_GENRE_ROW_KEY }
        discovery + setup
    } else orderedRows
    return ModernHomePresentationState(finalRows.asStable(), buildCarouselRowLookups(finalRows))
}
