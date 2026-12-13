package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.HomeLayout

internal enum class HomeContentMode { WAITING, NO_ADDONS, NO_CATALOGS, ERROR, EMPTY, CONTENT }

/** An emitted CW snapshot can precede its ordered carousel row by a presentation build. */
internal fun homeStartupShelfReady(
    row: HeroCarouselRow?,
    expectsContinueWatching: Boolean,
    terminalOrHeroOnly: Boolean,
): Boolean {
    if (expectsContinueWatching && row?.key != MODERN_CONTINUE_WATCHING_ROW_KEY) return false
    val first = row?.items?.list?.firstOrNull()
    if (first == null) return terminalOrHeroOnly
    val catalog = first.payload as? ModernPayload.Catalog
    return catalog == null || !catalog.itemId.startsWith("__placeholder_")
}

private fun HomeUiState.hasIndependentContent(): Boolean =
    (heroSectionEnabled && heroItems.isNotEmpty()) ||
        homeRows.any { it is HomeRow.CollectionRow } ||
        (continueWatchingEnabled && (continueWatchingItems.isNotEmpty() || upcomingItems.isNotEmpty()))

/** Classic and Grid can finish with no providers. Modern waits for its own mounted shelf. */
internal fun homeCatalogStartupReady(state: HomeUiState, initialCwResolved: Boolean): Boolean {
    if (state.homeLayout == HomeLayout.MODERN || !state.layoutPreferencesReady || state.isLoading) return false
    if (state.continueWatchingEnabled && !initialCwResolved) return false
    // A resolved setup message is terminal. A blank snapshot during account sync is not.
    return state.error != null || state.hasIndependentContent() || state.catalogRows.any { it.items.isNotEmpty() }
}

/** A missing catalog should not hide usable history, collections, hero picks or public shelves. */
internal fun homeContentMode(
    state: HomeUiState,
    hasCuratedShelves: Boolean,
    noAddonsError: String,
    noCatalogAddonsError: String,
): HomeContentMode {
    if (!state.layoutPreferencesReady) return HomeContentMode.WAITING
    return when {
        hasCuratedShelves || state.catalogRows.isNotEmpty() || state.hasIndependentContent() -> HomeContentMode.CONTENT
        state.isLoading -> HomeContentMode.WAITING
        state.error == noAddonsError -> HomeContentMode.NO_ADDONS
        state.error == noCatalogAddonsError -> HomeContentMode.NO_CATALOGS
        state.error != null -> HomeContentMode.ERROR
        else -> HomeContentMode.EMPTY
    }
}
