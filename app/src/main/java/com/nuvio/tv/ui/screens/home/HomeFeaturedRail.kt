package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.poster.withCustomPosterUrl
import com.nuvio.tv.ui.util.asStable

data class HomeFeaturedRailBinding(
    val state: HomeFeaturedRailState,
    val setVisible: (Boolean) -> Unit,
    val select: (Int) -> Unit,
    val focusSelect: (Int) -> Unit,
    val retry: () -> Unit,
    val position: (Int) -> HomeNetworkPosition,
    val rememberPosition: (Int, HomeNetworkPosition) -> Unit,
    val browse: (Int) -> Unit,
    val consumeReturnFocus: (Long) -> Unit,
) {
    fun asTabRailBinding(): HomeNetworkRailBinding? {
        val selected = state.selected ?: return null
        val tabs = state.choices.map { HomeNetwork(it.tabId, it.folder.title) }
        return HomeNetworkRailBinding(
            HomeNetworkRailState(HomeNetwork(selected.tabId, selected.folder.title), state.phase,
                state.entries.map { it.preview }, state.profileId),
            activate = {}, select = select, retry = retry, position = position, rememberPosition = rememberPosition,
            openSettings = {}, viewAll = { browse(it.id) }, focusSelect = focusSelect,
            returnFocusRequest = state.returnFocusRequest, onReturnFocusConsumed = consumeReturnFocus, tabs = tabs)
    }
}

/** Keep the real collection row identity/order but replace folder payloads with selected-folder titles. */
internal fun buildHomeFeaturedRow(
    base: HeroCarouselRow,
    state: HomeFeaturedRailState,
    landscape: Boolean,
    showRatings: Boolean,
    posterPattern: String,
): HeroCarouselRow {
    val collection = state.collection ?: return base
    val selected = state.selected ?: return base
    if (base.key != state.rowKey) return base
    val prefix = "featured:${collection.id.length}:${collection.id}:${selected.folder.id.length}:${selected.folder.id}:"
    val items = state.entries.map { entry ->
        val meta = entry.preview.withCustomPosterUrl(posterPattern)
        // A source may contain mixed movie/series numeric IDs; include the actual media namespace.
        val catalog = entry.catalog.copy(type = meta.type, rawType = meta.apiType)
        val mapped = buildCatalogItem(meta, catalog, landscape, 0, showImdbRatings = showRatings)
        val payload = mapped.payload as ModernPayload.Catalog
        mapped.copy(key = prefix + mapped.key, payload = payload.copy(focusKey = prefix + payload.focusKey))
    }
    return base.copy(items = items.asStable(), supportsSkip = false, hasMore = false, isLoading = false)
}
