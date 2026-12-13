package com.nuvio.tv.ui.screens.home

data class HomeGenreRailBinding(
    val state: HomeGenreRailState,
    val setVisible: (Boolean) -> Unit,
    val select: (Int) -> Unit,
    val retry: () -> Unit,
    val position: (Int) -> HomeNetworkPosition,
    val rememberPosition: (Int, HomeNetworkPosition) -> Unit,
    val openSettings: () -> Unit,
    val focusSelect: (Int) -> Unit = select,
    val viewAll: (HomeGenre) -> Unit = {},
    val onReturnFocusConsumed: (Long) -> Unit = {},
    val genres: List<HomeGenre> = HOME_GENRES,
)

internal val HOME_GENRE_TABS = HOME_GENRES.map { HomeNetwork(it.id, it.label) }

/** Reuse the tested tab/poster focus surface; the genre controller and requests remain separate. */
internal fun HomeGenreRailBinding.asTabRailBinding() = HomeNetworkRailBinding(
    state = HomeNetworkRailState(HomeNetwork(state.genre.id, state.genre.label),
        HomeNetworkPhase.valueOf(state.phase.name), state.items, state.profileId),
    activate = {}, select = select, retry = retry, position = position,
    rememberPosition = rememberPosition, openSettings = openSettings,
    viewAll = { tab -> HOME_GENRES.firstOrNull { it.id == tab.id }?.let(viewAll) }, focusSelect = focusSelect,
    returnFocusRequest = state.returnFocusRequest, onReturnFocusConsumed = onReturnFocusConsumed,
    tabs = genres.map { HomeNetwork(it.id, it.label) },
)

internal fun addHomeGenreRow(
    presentation: ModernHomePresentationState, state: HomeGenreRailState, title: String,
    landscape: Boolean, showRatings: Boolean, posterPattern: String = "",
): ModernHomePresentationState {
    val row = buildHomeGenreRow(state, title, landscape, showRatings, posterPattern)
    return assembleAddedHomePresentation(presentation, networkRow = null, genreRow = row, customization = null)
}
