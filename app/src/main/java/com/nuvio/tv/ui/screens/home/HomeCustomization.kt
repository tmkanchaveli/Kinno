package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.domain.model.HomeCustomizationPreferences
import com.nuvio.tv.domain.model.orderedKnownIds
import com.nuvio.tv.ui.util.asStable

internal val HOME_ADDED_SECTION_KEYS = listOf(HOME_NETWORK_ROW_KEY, HOME_GENRE_ROW_KEY) +
    HOME_CATALOGS.map { HOME_CURATED_PREFIX + it.id }

internal fun HomeCustomizationPreferences.enabledNetworks(): List<HomeNetwork> =
    orderedKnownIds(networkOrder, HOME_NETWORKS.map { it.id }).filterNot { it in hiddenNetworks }
        .map { id -> HOME_NETWORKS.first { it.id == id } }

internal fun HomeCustomizationPreferences.enabledGenres(): List<HomeGenre> =
    orderedKnownIds(genreOrder, HOME_GENRES.map { it.id }).filterNot { it in hiddenGenres }
        .map { id -> HOME_GENRES.first { it.id == id } }

internal fun HomeCustomizationPreferences.enabledCuratedIds(): List<String> =
    orderedKnownIds(sectionOrder, HOME_ADDED_SECTION_KEYS)
        .filter { it.startsWith(HOME_CURATED_PREFIX) && it !in hiddenSections }
        .map { it.removePrefix(HOME_CURATED_PREFIX) }

/** Reorder only Kinno's added block. Existing addon ordering and CW identities stay intact. */
internal fun customizeAddedHomeRows(presentation: ModernHomePresentationState,
    preferences: HomeCustomizationPreferences): ModernHomePresentationState {
    val rows = customizeAddedHomeRowList(presentation.rows.list, preferences)
    return ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
}

/** Shared ordering policy; the combined path builds lookups only after final assembly. */
internal fun customizeAddedHomeRowList(inputRows: List<HeroCarouselRow>,
    preferences: HomeCustomizationPreferences): List<HeroCarouselRow> {
    val added = inputRows.filter { it.key in HOME_ADDED_SECTION_KEYS }.associateBy { it.key }
    val ordinary = inputRows.filterNot { it.key in HOME_ADDED_SECTION_KEYS }
    val selected = orderedKnownIds(preferences.sectionOrder, HOME_ADDED_SECTION_KEYS)
        .filterNot { it in preferences.hiddenSections }.mapNotNull(added::get)
    val rows = ordinary.filter { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY } + selected +
        ordinary.filterNot { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY }
    return rows
}
