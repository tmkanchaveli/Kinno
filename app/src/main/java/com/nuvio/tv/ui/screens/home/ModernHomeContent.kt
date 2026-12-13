@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    kotlinx.coroutines.FlowPreview::class
)

package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.navigation.LocalPrimaryPreloadInput

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.LocalKinnoGlassBackdrop
import com.nuvio.tv.ui.theme.kinnoArtworkInset
import dev.chrisbanes.haze.HazeState

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.nuvio.tv.ui.screens.home.HomePageLaunchedEffect as LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.nuvio.tv.ui.screens.home.rememberHomePageCoroutineScope as rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.metrics.performance.PerformanceMetricsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import coil3.request.CachePolicy
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import kotlin.math.abs
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.nuvio.tv.R
import com.nuvio.tv.LocalArtworkTopInset
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.ContinueWatchingOptionsDialog
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalContentViewportHeight
import com.nuvio.tv.ui.util.LocalRecompositionHighlighterEnabled
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.StableRef
import com.nuvio.tv.ui.util.asStable
import com.nuvio.tv.ui.util.formatHeroRuntime
import com.nuvio.tv.ui.util.recompositionHighlighter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Height of the wide card as a fraction of its width, matching the 2.5:1 shape of the mobile card.
private const val WIDE_CARD_HEIGHT_RATIO = 0.4f

private class ItemIdentitySnapshot(
    var byRow: Map<String, StableList<String>> = emptyMap()
)

internal fun findRelocatedItemIndex(
    previousIdentities: List<String>?,
    currentIdentities: List<String>,
    storedIndex: Int?
): Int? {
    if (storedIndex == null) return null
    val previousIdentity = previousIdentities?.getOrNull(storedIndex) ?: return null
    return currentIdentities.indexOf(previousIdentity).takeIf { it >= 0 }
}

@Composable
fun ModernHomeContent(
    uiState: HomeUiState,
    networkRail: HomeNetworkRailBinding? = null,
    genreRail: HomeGenreRailBinding? = null,
    curatedRows: HomeCuratedRowsBinding? = null,
    homeCategoryKey: String = "all",
    customization: com.nuvio.tv.domain.model.HomeCustomizationPreferences? = null,
    modernPresentation: ModernHomePresentationState = ModernHomePresentationState(),
    focusState: HomeScreenFocusState,
    // Taken as State: enrichment changes on most focus moves, and taking the values as
    // parameters recomposed all of the home content each time instead of only the hero state.
    enrichingItemId: State<String?>,
    enrichedPreviews: State<Map<String, MetaPreview>>,
    failedEnrichmentIds: State<Set<String>>,
    trailerPreviewUrls: Map<String, String> = emptyMap(),
    trailerPreviewAudioUrls: Map<String, String> = emptyMap(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit = {},
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit = {},
    showContinueWatchingManualPlayOption: Boolean = false,
    onRequestTrailerPreview: (String, String, String?, String) -> Unit,
    onLoadMoreCatalog: (String, String, String, String) -> Unit,
    onRemoveContinueWatching: (String, Int?, Int?, Boolean) -> Unit,
    onMarkContinueWatchingWatched: (ContinueWatchingItem) -> Unit = {},
    isCatalogItemWatched: (MetaPreview) -> Boolean = { false },
    onCatalogItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onItemFocus: (MetaPreview) -> Unit = {},
    onPreloadAdjacentItem: (MetaPreview) -> Unit = {},
    onSaveFocusState: (Int, Int, String?, Map<String, String>, Map<String, Int>, Map<String, String>, Int, Int) -> Unit,
    onFocusedRowKeyChanged: (String?) -> Unit = {},
    scrollToTopTrigger: Int = 0,
    onRequestLazyCatalogLoad: (String) -> Unit = {},
    onRowItemFocusedCallback: (String, Int, Boolean) -> Unit = { _, _, _ -> },
    blockLeftOnFirstExpandedItem: Boolean = false,
    featuredRail: HomeFeaturedRailBinding? = null,
    onNavigateToLibrary: (() -> Unit)? = null,
    onStartupShelfReady: (() -> Unit)? = null,
    onOpenLayout: (() -> Unit)? = null,
) {
    val pageActive = LocalPrimaryPageActive.current
    val detailReturn = LocalHomeDetailReturn.current
    val heroDetailsRequester = remember { FocusRequester() }
    val heroLibraryRequester = remember { FocusRequester() }
    val heroActionsFocused = remember { mutableStateOf(false) }
    val latestPageActive = rememberUpdatedState(pageActive)
    val onRowItemFocusedPassedDown = rememberUpdatedState(onRowItemFocusedCallback)
    val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
    val sidebarExpanded = LocalSidebarExpanded.current
    val isSidebarExpanded = remember(sidebarExpanded) { derivedStateOf { sidebarExpanded } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val useLandscapePosters = uiState.modernLandscapePostersEnabled
    val alwaysShowLandscapeClearlogo = uiState.alwaysShowLandscapeClearlogo
    val petrol = useKinnoPetrol
    val fullScreenBackdrop = effectiveFullscreenHeroBackdrop(uiState.modernHeroFullScreenBackdropEnabled, petrol)
    val trailerPlaybackTarget = uiState.focusedPosterBackdropTrailerPlaybackTarget
    val effectiveAutoplayEnabled =
        uiState.focusedPosterBackdropTrailerEnabled &&
            (useLandscapePosters || uiState.focusedPosterBackdropExpandEnabled)
    val landscapeExpandedCardMode =
        useLandscapePosters &&
            effectiveAutoplayEnabled &&
            trailerPlaybackTarget == FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD
    val effectiveExpandEnabled =
        (uiState.focusedPosterBackdropExpandEnabled && !useLandscapePosters) ||
            landscapeExpandedCardMode
    val shouldActivateFocusedPosterFlow =
        effectiveExpandEnabled ||
            (effectiveAutoplayEnabled &&
                trailerPlaybackTarget == FocusedPosterTrailerPlaybackTarget.HERO_MEDIA)
    val networkTitle = androidx.compose.ui.res.stringResource(R.string.home_networks_title)
    val genreTitle = androidx.compose.ui.res.stringResource(R.string.home_genres_title)
    val homePosterPattern = com.nuvio.tv.core.poster.patternForScreen(uiState.customPosterUrlPattern,
        com.nuvio.tv.core.poster.CustomPosterScreen.HOME, uiState.customPosterEnabledScreens)
    val presentation = rememberAddedHomePresentation(
        base = modernPresentation, network = networkRail?.state, genre = genreRail?.state,
        customization = customization, networkTitle = networkTitle, genreTitle = genreTitle,
        landscape = useLandscapePosters, showRatings = uiState.homeImdbRatingsVisibility.showRatings,
        posterPattern = homePosterPattern, featured = featuredRail?.state,
    )
    val carouselRows = presentation.rows

    val hasCollections = remember(uiState.homeRows) {
        uiState.homeRows.any { it is HomeRow.CollectionRow }
    }
    val hasCatalogs = uiState.catalogRows.isNotEmpty()
    if (hasCollections && !hasCatalogs && uiState.installedAddonsCount > 0 && uiState.isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
        return
    }

    val startupFirstRow = carouselRows.list.firstOrNull()
    val startupReady = if (onStartupShelfReady == null) false else {
        val terminal = when (startupFirstRow?.key) {
            null -> (uiState.heroSectionEnabled && uiState.heroItems.isNotEmpty()) ||
                (!uiState.isLoading && !hasCollections && !hasCatalogs && customization != null)
            HOME_NETWORK_ROW_KEY -> networkRail?.state?.phase.let {
                it == HomeNetworkPhase.SETUP || it == HomeNetworkPhase.EMPTY || it == HomeNetworkPhase.ERROR
            }
            HOME_GENRE_ROW_KEY -> genreRail?.state?.phase.let {
                it == HomeGenrePhase.SETUP || it == HomeGenrePhase.EMPTY || it == HomeGenrePhase.ERROR
            }
            featuredRail?.state?.rowKey -> featuredRail?.state?.phase.let {
                it == HomeNetworkPhase.EMPTY || it == HomeNetworkPhase.ERROR
            }
            else -> !startupFirstRow.isLoading
        }
        homeStartupShelfReady(startupFirstRow,
            expectsContinueWatching = uiState.continueWatchingEnabled && uiState.continueWatchingItems.isNotEmpty(),
            terminalOrHeroOnly = terminal)
    }
    // Tabbed shelves enter on their controls. Ordinary shelves enter on the first poster.
    // A viewer who has already used the header, or is restoring a position, owns that focus.
    val startupInput = LocalPrimaryPreloadInput.current
    val startupFocusCard = startupFirstRow?.takeIf { row ->
        startupReady && !focusState.hasSavedFocus && detailReturn?.target == null &&
            startupInput?.hasReceivedInput == false && row.key != HOME_NETWORK_ROW_KEY &&
            row.key != HOME_GENRE_ROW_KEY && row.key != featuredRail?.state?.rowKey
    }?.items?.list?.firstOrNull()

    if (carouselRows.list.isEmpty()) {
        if (startupReady) LaunchedEffect(Unit) { onStartupShelfReady?.invoke() }
        if (uiState.heroSectionEnabled && uiState.heroItems.isNotEmpty()) {
            var activeId by remember { mutableStateOf(uiState.heroItems.first().id) }
            val item = uiState.heroItems.firstOrNull { it.id == activeId } ?: uiState.heroItems.first()
            val context = LocalContext.current
            val configuration = LocalConfiguration.current
            val density = LocalDensity.current
            val stills = remember(item.background, item.landscapePoster, item.rawPosterUrl, item.poster, configuration, density, context) {
                val width = with(density) { configuration.screenWidthDp.dp.roundToPx().coerceAtLeast(1) }
                val height = with(density) { configuration.screenHeightDp.dp.roundToPx().coerceAtLeast(1) }
                val sources = listOfNotNull(item.background, item.landscapePoster, item.rawPosterUrl, item.poster)
                    .filter { it.isNotBlank() && !it.isPlaceholder() }.distinct()
                homeHeroRequests(context, sources, homeHeroArtworkQuality(context, width, height))
            }
            Box(modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().kinnoArtworkInset(LocalArtworkTopInset.current)) {
                    SettledHomeArtwork(stills?.preferred, Modifier.fillMaxSize(), stills?.provider,
                        fallbacks = stills?.fallbacks.orEmpty(), focusKey = item.id)
                    HomeShelfArtworkShade(Modifier.fillMaxSize())
                }
                com.nuvio.tv.ui.components.HeroCarousel(
                    items = uiState.heroItems.asStable(),
                    showBackdrop = false,
                    onActiveItemChanged = { activeId = it.id },
                    showImdbRatings = uiState.homeImdbRatingsVisibility.showRatings,
                    descriptionAutoScrollEnabled = uiState.heroDescriptionAutoScrollEnabled,
                    onItemClick = { item ->
                        onNavigateToDetail(item.id, item.apiType, "")
                    },
                    onItemFocus = { item -> onItemFocus(item) }
                )
            }
        } else if (customization != null && !uiState.isLoading && onOpenLayout != null) {
            HomeSetupPrompt(
                message = androidx.compose.ui.res.stringResource(R.string.home_customize_empty),
                action = androidx.compose.ui.res.stringResource(R.string.layout_title),
                onClick = onOpenLayout
            )
        }
        return
    }

    val carouselLookups = presentation.lookups
    val rowIndexByKey = carouselLookups.rowIndexByKey
    val rowByKey = carouselLookups.rowByKey
    val rowKeyByGlobalRowIndex = carouselLookups.rowKeyByGlobalRowIndex
    val activeRowKeys = carouselLookups.activeRowKeys
    val activeCatalogItemIds = carouselLookups.activeCatalogItemIds

    // Keep recent rows through D-pad reversals and prepare a bounded area ahead.
    val rowCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.5f, behindFraction = 1f) }
    val verticalRowListState = rememberLazyListState(
        cacheWindow = rowCacheWindow,
        initialFirstVisibleItemIndex = focusState.verticalScrollIndex,
        initialFirstVisibleItemScrollOffset = focusState.verticalScrollOffset
    )
    val isVerticalRowsScrollingState = remember(verticalRowListState) {
        derivedStateOf { verticalRowListState.isScrollInProgress }
    }

    val rowListStates = remember { mutableStateMapOf<String, LazyListState>() }
    val loadMoreRequestedTotals = remember { mutableStateMapOf<String, Int>() }

    val focusedItemByRow = remember { mutableStateMapOf<String, Int>() }
    val itemIdentitySnapshot = remember { ItemIdentitySnapshot() }
    val stableFocusedItemByRow = remember { StableRef<MutableMap<String, Int>>(focusedItemByRow) }
    val stableRowListStates = remember { StableRef<MutableMap<String, LazyListState>>(rowListStates) }
    val stableLoadMoreRequestedTotals = remember { StableRef<MutableMap<String, Int>>(loadMoreRequestedTotals) }
    // Every focus move writes focusedItemByRow, so reading it observably here recomposed this
    // whole composable on each D-pad press. The restore below only cares whether the map is still
    // empty when this runs, and the map is never cleared, so the read does not need observing.
    if (focusState.hasSavedFocus && Snapshot.withoutReadObservation { focusedItemByRow.isEmpty() }) {
        // Every row is saved, so restore every row, not only the one that held focus.
        val rowsByKey = carouselRows.list.associateBy { it.key }
        focusState.focusedItemKeyByRow.forEach { (rowKey, savedItemKey) ->
            if (savedItemKey.isBlank()) return@forEach
            val row = rowsByKey[rowKey] ?: return@forEach
            val itemIndex = row.items.list.indexOfFirst { it.key == savedItemKey }
            if (itemIndex >= 0) focusedItemByRow[rowKey] = itemIndex
        }
    }

    val focusHolder = remember {
        object {
            var activeRowKey: String? = null
            var activeItemIndex: Int = 0
        }
    }
    val activeRowKey = remember { mutableStateOf<String?>(null) }
    val rowAlignmentRequest = remember { mutableIntStateOf(0) }
    val enlargedFirstShelfPoster = remember { mutableStateOf<String?>(null) }
    // Row controls choose a browse position; only a poster chooses hero content.
    val selectedHeroItem = remember { mutableStateOf(reconcileInitialModernHeroItem(null, carouselRows.list)) }
    val focusedArtwork = remember(homeCategoryKey) { HomeFocusedArtwork() }
    val settledHeroItemKey = remember { mutableStateOf(selectedHeroItem.value?.key) }
    val committedHeroScene = remember { mutableStateOf<ModernHeroSceneState?>(null) }
    var displayedHomeCategoryKey by remember { mutableStateOf(homeCategoryKey) }
    val networkControlsFocused = remember { mutableStateOf(false) }
    val compactHero = remember { mutableStateOf(false) }
    val firstRowKey = rememberUpdatedState(carouselRows.list.firstOrNull()?.key)
    // Only input/focus events change this state. Observing scroll offsets here would let
    // viewport resizing and BringIntoView feed back into the hero's own target height.
    val heroBrowseScroll = remember(verticalRowListState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && verticalRowListState.canScrollForward) {
                    compactHero.value = true
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && (consumed.y > 0f || available.y > 0f) && !verticalRowListState.canScrollBackward) {
                    compactHero.value = false
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!verticalRowListState.canScrollBackward) compactHero.value = false
                return Velocity.Zero
            }
        }
    }
    val activeItemIndex = remember { mutableIntStateOf(0) }
    var initialAutoSelectedKey by remember { mutableStateOf<String?>(null) }
    val pendingRowFocusKey = remember { mutableStateOf<String?>(null) }
    val pendingRowFocusIndex = remember { mutableStateOf<Int?>(null) }
    val pendingRowFocusNonce = remember { mutableIntStateOf(0) }
    val restoredFromSavedState = remember { mutableStateOf(false) }
    val heroItem = remember {
        val initialHero = carouselRows.list.firstOrNull()?.items?.list?.firstOrNull()?.heroPreview
        mutableStateOf<HeroPreview?>(initialHero)
    }
    val optionsItem = remember { mutableStateOf<ContinueWatchingItem?>(null) }
    val lastFocusedContinueWatchingIndex = remember { mutableIntStateOf(-1) }
    val lastHeroNavigationAtMs = remember { mutableLongStateOf(0L) }
    val heroFocusSettleDelayMs = remember { mutableLongStateOf(HOME_HERO_TAP_DWELL_MS) }
    val isFastScrolling = remember { mutableStateOf(false) }
    val heroSelectionPending = remember {
        derivedStateOf { selectedHeroItem.value?.key != settledHeroItemKey.value }
    }
    val focusedCatalogSelection = remember { mutableStateOf<FocusedCatalogSelection?>(null) }
    var lastRequestedTrailerFocusKey by remember { mutableStateOf<String?>(null) }
    val expandedCatalogFocusKey = remember { mutableStateOf<String?>(null) }
    val focusedHeroMediaNonce = remember { mutableIntStateOf(0) }
    val heroPlayback = remember { HomeTrailerPlayback() }
    val expansionInteractionNonce = remember { mutableIntStateOf(0) }

    LaunchedEffect(homeCategoryKey) {
        if (displayedHomeCategoryKey != homeCategoryKey) {
            displayedHomeCategoryKey = homeCategoryKey
            // A category is a new browse context, not a focus move within a row.
            // Replace the whole preview pair without pulling focus off its tab.
            val first = carouselRows.list.firstOrNull()?.items?.list?.firstOrNull()
            selectedHeroItem.value = first
            heroItem.value = first?.heroPreview
            committedHeroScene.value = null
            networkControlsFocused.value = false
            focusedCatalogSelection.value = null
            expandedCatalogFocusKey.value = null
            first?.metaPreview?.let(onItemFocus)
        }
    }

    LaunchedEffect(presentation) {
        // The network setup row can compose Home before synced Continue Watching
        // or catalogs arrive. Seed the first real scene without moving focus off
        // the header; subsequent refreshes must retain the user's selected scene.
        val selected = selectedHeroItem.value
        if (selected == null) {
            val initial = reconcileInitialModernHeroItem(null, carouselRows.list)
            if (initial != null) {
                selectedHeroItem.value = initial
                heroItem.value = initial.heroPreview
                initial.metaPreview?.let(onItemFocus)
            }
        } else {
            selectedHeroItem.value = selected.latestIn(presentation)
        }
        focusedArtwork.item?.let { focused ->
            val updated = if (focused === selected) selectedHeroItem.value else focused.latestIn(presentation)
            if (updated != null && updated !== focused) focusedArtwork.focus(updated)
        }
    }

    // Improved Back navigation: when focused item is not the first in a row,
    // scroll the row to the start and focus the first item instead of opening the sidebar.
    // Disabled when the sidebar owns focus (expanded) so Back can exit the app.
    val backScrollScope = rememberCoroutineScope()
    val contentHasFocus = remember { mutableStateOf(false) }
    val fullscreenTrailerPlaying = remember { mutableStateOf(false) }
    val fullscreenTrailerDismiss = remember { mutableStateOf<(() -> Unit)?>(null) }
    val shouldInterceptBack = remember {
        derivedStateOf {
            if (!contentHasFocus.value) return@derivedStateOf false
            if (fullscreenTrailerPlaying.value) return@derivedStateOf true
            val rowKey = activeRowKey.value ?: return@derivedStateOf false
            val itemIndex = focusedItemByRow[rowKey] ?: 0
            itemIndex > 0
        }
    }
    IsolatedReadScope {
        BackHandler(enabled = pageActive && shouldInterceptBack.value) {
            if (fullscreenTrailerPlaying.value) {
                fullscreenTrailerDismiss.value?.invoke()
                return@BackHandler
            }
            val rowKey = activeRowKey.value ?: return@BackHandler
            val listState = rowListStates[rowKey]
            focusedItemByRow[rowKey] = 0
            pendingRowFocusKey.value = rowKey
            pendingRowFocusIndex.value = 0
            pendingRowFocusNonce.intValue++
            backScrollScope.launch {
                listState?.scrollToItem(0, 0)
            }
        }
    }

    val handledScrollToTopTrigger = remember { mutableIntStateOf(0) }
    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > handledScrollToTopTrigger.intValue) {
            handledScrollToTopTrigger.intValue = scrollToTopTrigger
            compactHero.value = false
            carouselRows.list.firstOrNull()?.let { first ->
                focusHolder.activeRowKey = first.key
                activeRowKey.value = first.key
                activeItemIndex.intValue = focusedItemByRow[first.key] ?: 0
                // Activating a Home category scrolls its content but keeps the
                // category control focused until the user explicitly enters it.
                if (!isSidebarExpanded.value) {
                    pendingRowFocusKey.value = first.key
                    pendingRowFocusIndex.value = activeItemIndex.intValue
                    pendingRowFocusNonce.intValue++
                } else {
                    pendingRowFocusKey.value = null
                    pendingRowFocusIndex.value = null
                }
            }
            verticalRowListState.scrollToItem(0, 0)
        }
    }

    val currentView = LocalView.current
    val metricsHolder = PerformanceMetricsState.getHolderForHierarchy(currentView)
    LaunchedEffect(verticalRowListState) {
        snapshotFlow { verticalRowListState.isScrollInProgress }
            .collect { scrolling ->
                metricsHolder.state?.putState("HomeScrolling", scrolling.toString())
            }
    }
    val currentEnrichingItemId by rememberUpdatedState(enrichingItemId)
    LaunchedEffect(Unit) {
        snapshotFlow { currentEnrichingItemId.value != null }
            .collect { enriching ->
                metricsHolder.state?.putState("HeroEnriching", enriching.toString())
            }
    }

    // Both effects restart when the settled selection or scroll state changes. Hosting them in their
    // own scope keeps those changes from recomposing the whole home content on every focus move.
    IsolatedReadScope {
        LaunchedEffect(
            focusedCatalogSelection.value?.focusKey,
            expansionInteractionNonce.intValue,
            shouldActivateFocusedPosterFlow,
            trailerPlaybackTarget,
            uiState.focusedPosterBackdropExpandDelaySeconds,
            verticalRowListState.isScrollInProgress,
            // Re-run when the sidebar takes/returns focus so a pending expand cannot
            // complete while the user is on the Home button (#2815).
            isSidebarExpanded.value
        ) {
            // Always clear first so sidebar open / selection change collapses immediately.
            expandedCatalogFocusKey.value = null
            if (!shouldActivateFocusedPosterFlow) return@LaunchedEffect
            if (isSidebarExpanded.value) return@LaunchedEffect
            if (verticalRowListState.isScrollInProgress) return@LaunchedEffect
            val selection = focusedCatalogSelection.value ?: return@LaunchedEffect
            if (selection.payload !is ModernPayload.Catalog) return@LaunchedEffect
            val expansionDelayMs = (uiState.focusedPosterBackdropExpandDelaySeconds.coerceAtLeast(0) * 1000L).coerceAtLeast(150L)
            delay(expansionDelayMs)
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
            if (shouldActivateFocusedPosterFlow &&
                !isSidebarExpanded.value &&
                !verticalRowListState.isScrollInProgress &&
                focusedCatalogSelection.value?.focusKey == selection.focusKey
            ) {
                expandedCatalogFocusKey.value = selection.focusKey
            }
        }

        LaunchedEffect(
            focusedCatalogSelection.value?.focusKey,
            effectiveAutoplayEnabled,
            verticalRowListState.isScrollInProgress
        ) {
            if (!effectiveAutoplayEnabled) {
                lastRequestedTrailerFocusKey = null
                return@LaunchedEffect
            }
            if (verticalRowListState.isScrollInProgress) return@LaunchedEffect
            val selection = focusedCatalogSelection.value ?: run {
                lastRequestedTrailerFocusKey = null
                return@LaunchedEffect
            }
            val payload = selection.payload as? ModernPayload.Catalog ?: run {
                lastRequestedTrailerFocusKey = null
                return@LaunchedEffect
            }
            if (selection.focusKey == lastRequestedTrailerFocusKey) return@LaunchedEffect
            delay(150)
            if (focusedCatalogSelection.value?.focusKey != selection.focusKey) return@LaunchedEffect
            onRequestTrailerPreview(
                payload.itemId,
                payload.trailerTitle,
                payload.trailerReleaseInfo,
                payload.trailerApiType
            )
            lastRequestedTrailerFocusKey = selection.focusKey
        }
    }

    val currentItemIdentitiesByRow = carouselLookups.itemIdentitiesByRow.map
    if (itemIdentitySnapshot.byRow !== currentItemIdentitiesByRow) {
        // Runs when the rows change, not when focus does: reading focusedItemByRow observably here
        // would subscribe this whole composable to every focus move.
        Snapshot.withoutReadObservation {
            currentItemIdentitiesByRow.forEach { (rowKey, currentIdentities) ->
                val storedIndex = focusedItemByRow[rowKey]
                val relocatedIndex = findRelocatedItemIndex(
                    previousIdentities = itemIdentitySnapshot.byRow[rowKey]?.list,
                    currentIdentities = currentIdentities.list,
                    storedIndex = storedIndex
                )
                if (relocatedIndex != null && relocatedIndex != storedIndex) {
                    focusedItemByRow[rowKey] = relocatedIndex
                    // The hero reads its own index, synced by an effect keyed on the row size, so it
                    // would land a frame late and show whatever took the old index meanwhile.
                    if (rowKey == activeRowKey.value) {
                        focusHolder.activeItemIndex = relocatedIndex
                        activeItemIndex.intValue = relocatedIndex
                    }
                }
            }
        }
        itemIdentitySnapshot.byRow = currentItemIdentitiesByRow
    }

    LaunchedEffect(carouselRows, focusState.hasSavedFocus, startupReady) {
        rowListStates.keys.retainAll(activeRowKeys)
        loadMoreRequestedTotals.keys.retainAll(activeRowKeys)
        val staleSelection = focusedCatalogSelection.value?.let { selection ->
            when (val payload = selection.payload) {
                is ModernPayload.Catalog -> !payload.itemId.startsWith("__placeholder_") && payload.itemId !in activeCatalogItemIds.set
                is ModernPayload.CollectionFolder -> carouselRows.list.none { row ->
                    row.items.list.any { item ->
                        (item.payload as? ModernPayload.CollectionFolder)?.focusKey == selection.focusKey
                    }
                }
                is ModernPayload.ContinueWatching -> true
            }
        } ?: false
        if (staleSelection) {
            focusedCatalogSelection.value = null
            expandedCatalogFocusKey.value = null
        }
        val currentSelection = focusedCatalogSelection.value
        val currentCatalogPayload = currentSelection?.payload as? ModernPayload.Catalog
        if (currentSelection != null && currentCatalogPayload != null && currentCatalogPayload.itemId.startsWith("__placeholder_")) {
            val activeKey = focusHolder.activeRowKey
            val activeIdx = focusHolder.activeItemIndex
            val activeRow = activeKey?.let { rowByKey.map[it] }
            val realItem = activeRow?.items?.list?.getOrNull(activeIdx)
            val realPayload = realItem?.payload as? ModernPayload.Catalog
            if (realPayload != null && !realPayload.itemId.startsWith("__placeholder_")) {
                focusedCatalogSelection.value = FocusedCatalogSelection(
                    focusKey = realPayload.focusKey,
                    payload = realPayload
                )
                lastRequestedTrailerFocusKey = null
                expandedCatalogFocusKey.value = null
            }
        }

        carouselRows.list.forEach { row ->
            if (row.items.list.isNotEmpty() && row.key !in focusedItemByRow) {
                focusedItemByRow[row.key] = 0
            }
        }

        if (!restoredFromSavedState.value && focusState.hasSavedFocus) {
            val savedRowKey = focusState.focusedRowKey ?: when {
                focusState.focusedRowIndex == -1 && uiState.continueWatchingEnabled && uiState.continueWatchingItems.isNotEmpty() -> "continue_watching"
                focusState.focusedRowIndex >= 0 -> rowKeyByGlobalRowIndex.map[focusState.focusedRowIndex]
                else -> null
            }

            val resolvedRow = savedRowKey?.let { rowByKey.map[it] } ?: carouselRows.list.firstOrNull()
            if (resolvedRow != null) {
                val savedItemKey = focusState.focusedItemKeyByRow[resolvedRow.key]
                val resolvedIndex = if (savedItemKey != null) {
                    resolvedRow.items.list.indexOfFirst { it.key == savedItemKey }.coerceAtLeast(0)
                } else {
                    focusState.focusedItemIndex
                        .coerceAtLeast(0)
                        .coerceAtMost((resolvedRow.items.list.size - 1).coerceAtLeast(0))
                }

                focusHolder.activeRowKey = resolvedRow.key
                focusHolder.activeItemIndex = resolvedIndex
                activeRowKey.value = resolvedRow.key
                compactHero.value = resolvedRow.key != firstRowKey.value
                activeItemIndex.intValue = resolvedIndex
                focusedItemByRow[resolvedRow.key] = resolvedIndex
                heroItem.value = resolvedRow.items.getOrNull(resolvedIndex)?.heroPreview
                    ?: resolvedRow.items.firstOrNull()?.heroPreview
                pendingRowFocusKey.value = resolvedRow.key
                pendingRowFocusIndex.value = resolvedIndex
                pendingRowFocusNonce.intValue++
                restoredFromSavedState.value = true
                return@LaunchedEffect
            }
        }

        val hadActiveRow = focusHolder.activeRowKey != null
        val existingActive = focusHolder.activeRowKey?.let { rowByKey[it] }
        val firstRow = carouselRows.list.firstOrNull()
        val preparingFirstShelf = startupReady && !focusState.hasSavedFocus && startupInput?.hasReceivedInput == false
        val wasSetupRail = (existingActive?.key == HOME_NETWORK_ROW_KEY && networkRail?.state?.phase == HomeNetworkPhase.SETUP) ||
            (existingActive?.key == HOME_GENRE_ROW_KEY && genreRail?.state?.phase == HomeGenrePhase.SETUP)
        val moveToFirstShelf = !focusState.hasSavedFocus && existingActive != null && firstRow != null &&
            existingActive.key == initialAutoSelectedKey && existingActive.key != firstRow.key &&
            (preparingFirstShelf || (wasSetupRail && !contentHasFocus.value && !heroActionsFocused.value))

        val resolvedActive = when {
            moveToFirstShelf -> firstRow
            existingActive != null -> existingActive
            hadActiveRow -> null // Wait for data to reappear
            else -> firstRow     // Initial state
        }

        if (resolvedActive != null) {
            val resolvedIndex = focusedItemByRow[resolvedActive.key]
                ?.coerceIn(0, (resolvedActive.items.size - 1).coerceAtLeast(0))
                ?: 0
            focusHolder.activeRowKey = resolvedActive.key
            focusHolder.activeItemIndex = resolvedIndex
            activeRowKey.value = resolvedActive.key
            activeItemIndex.intValue = resolvedIndex
            focusedItemByRow[resolvedActive.key] = resolvedIndex
            heroItem.value = resolvedActive.items.getOrNull(resolvedIndex)?.heroPreview
                ?: resolvedActive.items.firstOrNull()?.heroPreview
            if (preparingFirstShelf && resolvedActive.key == firstRow?.key) {
                resolvedActive.items.getOrNull(resolvedIndex)?.let { initial ->
                    if (selectedHeroItem.value?.key != initial.key) {
                        selectedHeroItem.value = initial
                        settledHeroItemKey.value = initial.key
                        initial.metaPreview?.let(onItemFocus)
                    }
                }
            }

            if (!focusState.hasSavedFocus && (!hadActiveRow || moveToFirstShelf)) {
                if (moveToFirstShelf) {
                    compactHero.value = false
                    verticalRowListState.requestScrollToItem(0)
                }
                initialAutoSelectedKey = resolvedActive.key
                pendingRowFocusKey.value = resolvedActive.key
                pendingRowFocusIndex.value = resolvedIndex
                pendingRowFocusNonce.intValue++
            }
        }

        if (!restoredFromSavedState.value && carouselRows.list.isNotEmpty()) {
            restoredFromSavedState.value = true
        }
    }

    LaunchedEffect(focusState.verticalScrollIndex, focusState.verticalScrollOffset) {
        val targetIndex = focusState.verticalScrollIndex
        val targetOffset = focusState.verticalScrollOffset
        if (verticalRowListState.firstVisibleItemIndex == targetIndex &&
            verticalRowListState.firstVisibleItemScrollOffset == targetOffset
        ) {
            return@LaunchedEffect
        }
        if (targetIndex > 0 || targetOffset > 0) {
            verticalRowListState.scrollToItem(targetIndex, targetOffset)
        }
    }

    // These derive from each other inside the derivations instead of through remember keys, so
    // nothing here reads them during composition of this whole function. The focused row and item
    // change on every D-pad press, and reading them here used to recompose all of the home content.
    val activeRowState = remember(carouselRows, rowByKey) {
        derivedStateOf {
            val activeKey = activeRowKey.value
            if (activeKey == null) null
            else rowByKey[activeKey]
        }
    }
    // Written from the scope below the same way rememberUpdatedState would be, for the dispose save.
    val latestActiveRowHolder = remember { mutableStateOf<HeroCarouselRow?>(null) }

    IsolatedReadScope {
        val activeRow = activeRowState.value

        LaunchedEffect(activeRow?.key, activeRow?.items?.size) {
            val row = activeRow ?: return@LaunchedEffect
            val savedIdx = focusedItemByRow[row.key] ?: 0
            val clampedIndex = savedIdx.coerceIn(0, (row.items.size - 1).coerceAtLeast(0))
            if (focusHolder.activeItemIndex != clampedIndex) {
                focusHolder.activeItemIndex = clampedIndex
                activeItemIndex.intValue = clampedIndex
            }
            focusedItemByRow[row.key] = clampedIndex
        }

        latestActiveRowHolder.value = activeRow
    }

    LaunchedEffect(verticalRowListState, homeCategoryKey) {
        snapshotFlow {
            // A network header can return to the same card. Only observe scroll and dwell
            // while a different poster is waiting. Idle also cancels a superseded selection.
            HomeHeroCommitRequest.forSelection(selectedHeroItem.value?.key, settledHeroItemKey.value) { pending ->
                HomeHeroCommitRequest(
                    itemKey = pending,
                    scrolling = verticalRowListState.isScrollInProgress,
                    navigationAtMillis = lastHeroNavigationAtMs.longValue,
                    settleMillis = heroFocusSettleDelayMs.longValue,
                )
            }
        }.settledHomeHeroKeys().collect { key ->
            if (selectedHeroItem.value?.key == key && !verticalRowListState.isScrollInProgress) {
                settledHeroItemKey.value = key
            }
        }
    }

    val latestCarouselRows by rememberUpdatedState(carouselRows)
    val latestVerticalRowListState by rememberUpdatedState(verticalRowListState)
    val latestRowIndexByKey = rememberUpdatedState(rowIndexByKey)
    val firstShelfMeasurement by rememberUpdatedState(remember(
        pageActive, homeCategoryKey, networkRail?.state?.profileId, carouselRows.list.firstOrNull(),
        petrol, useLandscapePosters, LocalDensity.current, LocalArtworkTopInset.current,
        LocalContentViewportHeight.current, uiState.posterCardWidthDp, uiState.posterCardHeightDp,
        uiState.continueWatchingCardStyle, uiState.posterLabelsEnabled,
    ) { FirstShelfMeasurement() })
    LaunchedEffect(verticalRowListState) {
        var previousRowKey: String? = null
        var alignment: Job? = null

        fun pendingScroll(
            rowKey: String,
            previous: String?,
            fastScrollLanding: Boolean,
        ): (suspend CoroutineScope.() -> Unit)? {
            val indices = latestRowIndexByKey.value.map
            val index = indices[rowKey] ?: return null
            val list = verticalRowListState
            if (index == 0 && enlargedFirstShelfPoster.value == rowKey) {
                val layout = list.layoutInfo
                val shelf = layout.visibleItemsInfo.firstOrNull { it.key == rowKey }
                if (shelf != null) {
                    // The first shelf includes the hero spacer. Reveal the whole poster when
                    // larger text leaves part of that shelf below the initial viewport.
                    val offset = (shelf.size - layout.viewportEndOffset).coerceAtLeast(0)
                    if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == offset) return null
                    return { list.animateScrollToItem(0, offset) }
                }
            }
            val measured = firstShelfMeasurement
            val down = previous == MODERN_CONTINUE_WATCHING_ROW_KEY && rowKey == HOME_NETWORK_ROW_KEY
            val up = previous == HOME_NETWORK_ROW_KEY && rowKey == MODERN_CONTINUE_WATCHING_ROW_KEY
            val adjacent = !fastScrollLanding && latestPageActive.value &&
                indices[MODERN_CONTINUE_WATCHING_ROW_KEY] == 0 && indices[HOME_NETWORK_ROW_KEY] == 1
            if (!adjacent || !up && previous != rowKey) measured.distance = 0
            if (list.firstVisibleItemIndex == index && list.firstVisibleItemScrollOffset == 0) return null
            val distance = if (adjacent && (down || up)) {
                val info = list.layoutInfo
                val cw = info.visibleItemsInfo.firstOrNull { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY &&
                    it.offset < info.viewportEndOffset && it.offset + it.size > info.viewportStartOffset }
                val network = info.visibleItemsInfo.firstOrNull { it.key == HOME_NETWORK_ROW_KEY &&
                    it.offset < info.viewportEndOffset && it.offset + it.size > info.viewportStartOffset }
                if (down && cw?.offset == 0 && network != null && list.firstVisibleItemIndex == 0 &&
                    list.firstVisibleItemScrollOffset == 0 && network.offset == cw.size + info.mainAxisItemSpacing
                ) {
                    measured.distance = network.offset
                    measured.viewportSize = info.viewportSize
                    measured.networkHeight = network.size
                }
                when {
                    down -> network?.offset
                    cw != null -> cw.offset
                    list.firstVisibleItemIndex == 1 && list.firstVisibleItemScrollOffset == 0 &&
                        network?.offset == 0 && measured.distance > 0 &&
                        info.viewportSize == measured.viewportSize && network.size == measured.networkHeight ->
                        -measured.distance
                    else -> null
                }
            } else null
            if (up) measured.distance = 0
            return scroll@{
                if (distance == null) {
                    list.animateScrollToItem(index, 0)
                } else {
                    // On return the focused card starts clipped above the shelf viewport.
                    val easing = if (up) LinearOutSlowInEasing else FastOutSlowInEasing
                    list.animateScrollBy(distance.toFloat(), tween(200, easing = easing))
                    val latestIndex = latestRowIndexByKey.value.map[rowKey] ?: return@scroll
                    if (list.firstVisibleItemIndex != latestIndex || list.firstVisibleItemScrollOffset != 0) {
                        list.scrollToItem(latestIndex, 0)
                    }
                }
            }
        }

        snapshotFlow { Triple(activeRowKey.value, rowAlignmentRequest.intValue, enlargedFirstShelfPoster.value) }.collect { (rowKey) ->
            // A replaced scroll must finish cancelling before another can run its final snap.
            alignment?.let { if (!it.isCompleted) it.cancelAndJoin() }
            val previous = previousRowKey
            previousRowKey = rowKey
            if (rowKey == null) return@collect

            if (isFastScrolling.value) {
                alignment = launch(start = CoroutineStart.UNDISPATCHED) {
                    snapshotFlow { isFastScrolling.value }.first { !it }
                    pendingScroll(rowKey, previous, fastScrollLanding = true)?.invoke(this)
                }
            } else {
                val motion = pendingScroll(rowKey, previous, fastScrollLanding = false) ?: return@collect
                alignment = launch(start = CoroutineStart.UNDISPATCHED, block = motion)
            }
        }
    }
    val latestSavedScrollAnchors by rememberUpdatedState(focusState.catalogRowScrollAnchors)
    HomePageOnExitEffect {
        // The VM cancels the request, so a retained same-item selection must be allowed to retry.
        lastRequestedTrailerFocusKey = null
        val row = latestActiveRowHolder.value
        val focusedRowKey = row?.key
        // Only save focus state if home screen actually had focus (focusedRowKey is not null)
        // This prevents saving invalid state like row -1 when sidebar was open
        if (focusedRowKey == null) {
            // Home screen didn't have focus, don't overwrite the saved state
            detailReturn?.onHidden(null)
            return@HomePageOnExitEffect
        }

        val focusedRowIndex = focusedRowKey?.let { latestRowIndexByKey.value.map[it] } ?: -1
        val focusedItemIndex = activeItemIndex.intValue
        detailReturn?.onHidden(HomeDetailReturnTarget(
            rowKey = focusedRowKey,
            itemKey = row?.items?.list?.getOrNull(focusedItemIndex)?.key,
            itemIndex = focusedItemIndex,
            tabId = when (focusedRowKey) {
                HOME_NETWORK_ROW_KEY -> networkRail?.state?.network?.id
                HOME_GENRE_ROW_KEY -> genreRail?.state?.genre?.id
                else -> if (focusedRowKey == featuredRail?.state?.rowKey) featuredRail?.state?.selected?.tabId else null
            },
        ))

        val focusedItemKeyByRow = latestCarouselRows
            .associate { rowState ->
                val focusedIdx = focusedItemByRow[rowState.key] ?: 0
                val itemKey = rowState.items.list.getOrNull(focusedIdx)?.key ?: ""
                rowState.key to itemKey
            }

        val catalogRowScrollStates = latestCarouselRows
            .associate { rowState ->
                val scrollIndex = rowListStates[rowState.key]?.firstVisibleItemIndex
                    ?: (focusedItemByRow[rowState.key] ?: 0)
                rowState.key to scrollIndex
            }

        // A row not composed since the return has no state: keep the anchor it came back with.
        val liveRowKeys = latestCarouselRows.map { it.key }.toSet()
        val catalogRowScrollAnchors = latestSavedScrollAnchors.filterKeys { it in liveRowKeys } + latestCarouselRows
            .mapNotNull { rowState ->
                val state = rowListStates[rowState.key] ?: return@mapNotNull null
                // The card last measured there: an off-screen row is not re-measured when items land in front.
                val anchorKey = (state.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index == state.firstVisibleItemIndex }?.key as? String)
                    ?.takeIf { key -> rowState.items.list.any { it.key == key } }
                    ?: rowState.items.list.getOrNull(state.firstVisibleItemIndex)?.key
                    ?: return@mapNotNull null
                rowState.key to anchorKey
            }
            .toMap()

        onSaveFocusState(
            latestVerticalRowListState.firstVisibleItemIndex,
            latestVerticalRowListState.firstVisibleItemScrollOffset,
            focusedRowKey,
            focusedItemKeyByRow,
            catalogRowScrollStates,
            catalogRowScrollAnchors,
            focusedRowIndex,
            focusedItemIndex
        )
    }

    LaunchedEffect(pageActive, detailReturn?.target, carouselRows) {
        if (!pageActive) return@LaunchedEffect
        val target = detailReturn?.target?.takeIf { detailReturn.ready } ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        if (!latestPageActive.value || detailReturn.target != target) return@LaunchedEffect
        if (target.heroAction != null) {
            val origin = if (target.heroAction == HomeHeroAction.LIBRARY && onNavigateToLibrary != null) {
                heroLibraryRequester
            } else heroDetailsRequester
            repeat(3) {
                withFrameNanos { }
                if (!latestPageActive.value || lifecycleOwner.lifecycle.currentState != Lifecycle.State.RESUMED || detailReturn.target != target) return@LaunchedEffect
                if (runCatching { origin.requestFocus() }.getOrDefault(false)) {
                    detailReturn.consume()
                    return@LaunchedEffect
                }
            }
            // Refreshed metadata can remove/disable the hero action; fall back to its saved card.
            detailReturn.fallBackToRow()
            return@LaunchedEffect
        }
        val row = rowByKey.map[target.rowKey] ?: carouselRows.list.firstOrNull() ?: run {
            detailReturn.consume()
            return@LaunchedEffect
        }
        val targetIndex = row.items.list.indexOfFirst { it.key == target.itemKey }.takeIf { it >= 0 }
            ?: target.itemIndex.coerceIn(0, (row.items.list.size - 1).coerceAtLeast(0))
        val rowIndex = rowIndexByKey.map[row.key]
        if (rowIndex != null && verticalRowListState.layoutInfo.visibleItemsInfo.none { it.index == rowIndex }) {
            verticalRowListState.scrollToItem(rowIndex)
        }
        if (!latestPageActive.value || lifecycleOwner.lifecycle.currentState != Lifecycle.State.RESUMED || detailReturn.target != target) return@LaunchedEffect
        // The explicit target owns this entry. Synchronize the current selection before
        // publishing the request so a previously focused card cannot claim it as well.
        focusedItemByRow[row.key] = targetIndex
        focusHolder.activeRowKey = row.key
        focusHolder.activeItemIndex = targetIndex
        activeRowKey.value = row.key
        activeItemIndex.intValue = targetIndex
        pendingRowFocusKey.value = row.key
        pendingRowFocusIndex.value = targetIndex
        pendingRowFocusNonce.intValue++
    }

    val portraitBaseWidth = uiState.posterCardWidthDp.dp
    val portraitBaseHeight = uiState.posterCardHeightDp.dp
    val portraitModernPosterScale = 1.08f
    val landscapeModernPosterScale = 1.34f
    val portraitCatalogCardWidth = portraitBaseWidth * 0.84f * portraitModernPosterScale
    val portraitCatalogCardHeight = portraitBaseHeight * 0.84f * portraitModernPosterScale
    val landscapeCatalogCardWidth = portraitBaseWidth * 1.24f * landscapeModernPosterScale
    val landscapeCatalogCardHeight = landscapeCatalogCardWidth * (9f / 16f)
    // Poster style reuses the portrait catalog dimensions so its artwork matches the catalogs below it.
    val continueWatchingStyle = uiState.continueWatchingCardStyle
    val continueWatchingScale = 1.34f
    val continueWatchingCardWidth = when (continueWatchingStyle) {
        ContinueWatchingCardStyle.POSTER -> portraitCatalogCardWidth
        // Wide still scales with the poster width setting so it matches the rest of the row.
        ContinueWatchingCardStyle.WIDE -> portraitBaseWidth * 2.1f
        ContinueWatchingCardStyle.CARD -> portraitBaseWidth * 1.24f * continueWatchingScale
    }
    val continueWatchingCardHeight = when (continueWatchingStyle) {
        ContinueWatchingCardStyle.POSTER -> portraitCatalogCardHeight
        ContinueWatchingCardStyle.WIDE -> continueWatchingCardWidth * WIDE_CARD_HEIGHT_RATIO
        ContinueWatchingCardStyle.CARD -> continueWatchingCardWidth * (9f / 16f)
    }

    val localConfiguration = LocalConfiguration.current
    val screenWidth = localConfiguration.screenWidthDp.dp
    val screenHeight = LocalContentViewportHeight.current ?: localConfiguration.screenHeightDp.dp
    val artworkTopInset = LocalArtworkTopInset.current
    val localHeroGlassBackdrop = remember { HazeState() }
    val heroGlassBackdrop = LocalKinnoGlassBackdrop.current ?: localHeroGlassBackdrop

    val ground = NuvioTheme.colors.Background
    Box(modifier = Modifier.fillMaxSize()) {
            val posterCardCornerRadius = remember(uiState.posterCardCornerRadiusDp) { uiState.posterCardCornerRadiusDp.dp }
            val rowHorizontalPadding = modernHomeGutter

            val activeCarouselItemState = selectedHeroItem

            val resolvedHeroState = remember(activeCarouselItemState, enrichedPreviews, enrichingItemId, heroItem, uiState.heroEnrichmentEnabled, uiState.homeImdbRatingsVisibility, failedEnrichmentIds) {
                derivedStateOf {
                    val activeCarouselItem = activeCarouselItemState.value
                    val activeItemId = activeCarouselItem?.metaPreview?.id
                    val enrichingId = enrichingItemId.value
                    val enrichmentActive = enrichingId != null && enrichingId == activeItemId

                    val enrichedItem = activeItemId?.let { enrichedPreviews.value[it] }
                        ?.takeIf { it.apiType == activeCarouselItem?.metaPreview?.apiType }
                    val enrichedHero = if (enrichedItem != null) {
                        HeroPreview(
                            title = enrichedItem.name,
                            logo = enrichedItem.logo,
                            description = enrichedItem.description,
                            contentTypeText = activeCarouselItem?.heroPreview?.contentTypeText,
                            isSeries = isSeriesType(enrichedItem.apiType),
                            yearText = extractYearText(enrichedItem.type, enrichedItem.releaseInfo, enrichedItem.released)
                                ?: activeCarouselItem?.heroPreview?.yearText,
                            runtimeText = formatHeroRuntime(enrichedItem.runtime)
                                ?: activeCarouselItem?.heroPreview?.runtimeText,
                            imdbText = enrichedItem.imdbRating
                                ?.let { String.format(java.util.Locale.US, "%.1f", it) },
                            ageRatingText = enrichedItem.ageRating,
                            statusText = enrichedItem.status,
                            countryText = enrichedItem.country,
                            languageText = enrichedItem.language?.uppercase(),
                            genres = enrichedItem.genres.take(3).asStable(),
                            poster = listOf(enrichedItem.poster, activeCarouselItem?.heroPreview?.poster)
                                .firstOrNull { !it.isNullOrBlank() && !it.isPlaceholder() },
                            originalPoster = enrichedItem.rawPosterUrl ?: activeCarouselItem?.heroPreview?.originalPoster,
                            backdrop = enrichedItem.backdropUrl,
                            imageUrl = activeCarouselItem?.heroPreview?.imageUrl,
                            mdbListRatings = enrichedItem.mdbListRatings,
                            mdbListRatingOrder = enrichedItem.mdbListRatingOrder,
                            frozenBackdropUrl = activeCarouselItem?.heroPreview?.frozenBackdropUrl,
                            frozenLogoUrl = activeCarouselItem?.heroPreview?.frozenLogoUrl
                        )
                    } else null

                    val resolvedHero = when {
                        activeCarouselItem == null -> null
                        enrichmentActive -> activeCarouselItem.heroPreview
                        enrichedHero != null -> enrichedHero
                        else -> activeCarouselItem.heroPreview
                    }
                    
                    // Only use the real enrichmentActive flag from the ViewModel.
                    // Additionally, if enrichment is enabled but no enriched data exists yet
                    // for this item, treat as pending to avoid showing un-enriched addon data.
                    // Exception: if enrichment already failed for this item, show addon data.
                    // Also treat as pending when activeCarouselItem is null (row not yet resolved).
                    val heroEnrichmentEnabled = uiState.heroEnrichmentEnabled
                    val enrichmentFailed = activeItemId != null && activeItemId in failedEnrichmentIds.value
                    val effectiveEnrichmentActive = activeCarouselItem == null || enrichmentActive ||
                        (enrichedHero == null && activeItemId != null && heroEnrichmentEnabled && !enrichmentFailed)
                    
                    val heroBackdrop = resolvedHero?.sharpArtworkSources()?.firstOrNull()
                    
                    Triple(heroBackdrop, resolvedHero, effectiveEnrichmentActive)
                }
            }

            val expandedFocusedSelectionState = remember {
                derivedStateOf {
                    focusedCatalogSelection.value
                        ?.takeIf { it.focusKey == expandedCatalogFocusKey.value }
                        ?.takeIf { it.payload is ModernPayload.Catalog }
                }
            }

            val heroTrailerUrlsState = remember(trailerPreviewUrls, trailerPreviewAudioUrls) {
                derivedStateOf {
                    val expandedFocusedSelection = expandedFocusedSelectionState.value
                    val itemId = (expandedFocusedSelection?.payload as? ModernPayload.Catalog)?.itemId
                    val url = itemId?.let { trailerPreviewUrls[it] }
                    val audioUrl = itemId?.let { trailerPreviewAudioUrls[it] }
                    url to audioUrl
                }
            }
            // Derived so that this composable only recomposes when the collection video actually
            // changes. Reading focusedCatalogSelection directly here recomposed all of the home
            // content each time a catalog card settled focus, where both values stay null.
            val collectionHeroVideoUrlState = remember {
                derivedStateOf {
                    (focusedCatalogSelection.value?.payload as? ModernPayload.CollectionFolder)?.heroVideoUrl
                }
            }
            val collectionHeroVideoPlaybackKeyState = remember {
                derivedStateOf {
                    val focusKey = focusedCatalogSelection.value?.focusKey
                    val url = collectionHeroVideoUrlState.value?.takeIf { it.isNotBlank() }
                    if (focusKey != null && url != null) "$focusKey::${focusedHeroMediaNonce.intValue}::$url" else null
                }
            }
            val collectionHeroVideoUrl = collectionHeroVideoUrlState.value
            val collectionHeroVideoPlaybackKey = collectionHeroVideoPlaybackKeyState.value
            val isScrollStoppedState = remember(verticalRowListState) {
                derivedStateOf { !verticalRowListState.isScrollInProgress }
            }
            val shouldPlayCatalogHeroTrailerState = remember(
                pageActive,
                isScrollStoppedState,
                effectiveAutoplayEnabled,
                trailerPlaybackTarget,
                heroTrailerUrlsState,
                isSidebarExpanded,
                heroSelectionPending
            ) {
                derivedStateOf {
                    pageActive && isScrollStoppedState.value &&
                        effectiveAutoplayEnabled &&
                        !isSidebarExpanded.value &&
                        !heroSelectionPending.value &&
                        trailerPlaybackTarget == FocusedPosterTrailerPlaybackTarget.HERO_MEDIA &&
                        !heroTrailerUrlsState.value.first.isNullOrBlank()
                }
            }
            val shouldPlayCollectionHeroVideoState = remember(
                pageActive,
                isScrollStoppedState,
                collectionHeroVideoUrl,
                collectionHeroVideoPlaybackKey,
                isSidebarExpanded
            ) {
                derivedStateOf {
                    pageActive && isScrollStoppedState.value &&
                        !isSidebarExpanded.value &&
                        !collectionHeroVideoUrl.isNullOrBlank() &&
                        collectionHeroVideoPlaybackKey != null &&
                        heroPlayback.endedCollectionKey != collectionHeroVideoPlaybackKey
                }
            }
            val heroMediaDataState = remember(shouldPlayCollectionHeroVideoState, collectionHeroVideoUrl, heroTrailerUrlsState, collectionHeroVideoPlaybackKey) {
                derivedStateOf {
                    val shouldPlayCollectionHeroVideo = shouldPlayCollectionHeroVideoState.value
                    val (heroTrailerUrl, heroTrailerAudioUrl) = heroTrailerUrlsState.value
                    val url = if (shouldPlayCollectionHeroVideo) collectionHeroVideoUrl else heroTrailerUrl
                    val audioUrl = if (shouldPlayCollectionHeroVideo) null else heroTrailerAudioUrl
                    val playbackKey = if (shouldPlayCollectionHeroVideo) collectionHeroVideoPlaybackKey else
                        heroTrailerUrl?.let { url -> "${expandedFocusedSelectionState.value?.focusKey}::${focusedHeroMediaNonce.intValue}::$url" }
                    Triple(url, audioUrl, playbackKey)
                }
            }
            val shouldPlayHeroTrailerState = remember(shouldPlayCatalogHeroTrailerState, shouldPlayCollectionHeroVideoState) {
                derivedStateOf { shouldPlayCatalogHeroTrailerState.value || shouldPlayCollectionHeroVideoState.value }
            }
            val heroMediaMutedState = remember(uiState.focusedPosterBackdropTrailerMuted) {
                derivedStateOf { uiState.focusedPosterBackdropTrailerMuted }
            }
            val heroTrailerFirstFrameRendered by remember(heroMediaDataState) {
                derivedStateOf { heroPlayback.renderedKey != null && heroPlayback.renderedKey == heroMediaDataState.value.third }
            }

            // Collection hero videos should trigger the same fullscreen layout
            // and content fade as catalog trailers — otherwise the video plays
            // "behind" the collection cards instead of expanding into the hero area (#2683).
            val isTrailerPlayingFullscreenState = remember(
                fullScreenBackdrop,
                heroMediaDataState,
                shouldPlayCatalogHeroTrailerState,
                shouldPlayCollectionHeroVideoState
            ) {
                derivedStateOf {
                    fullScreenBackdrop &&
                        (shouldPlayCatalogHeroTrailerState.value || shouldPlayCollectionHeroVideoState.value) &&
                        heroTrailerFirstFrameRendered
                }
            }
            // Keep the top-level flag in sync so the row-scroll BackHandler
            // stays disabled while a fullscreen trailer is visible.
            fullscreenTrailerPlaying.value = isTrailerPlayingFullscreenState.value
            fullscreenTrailerDismiss.value = remember(focusedCatalogSelection, expandedCatalogFocusKey) {
                {
                    focusedCatalogSelection.value = null
                    expandedCatalogFocusKey.value = null
                }
            }
            val liveHeroSceneState = remember(
                resolvedHeroState,
                shouldPlayHeroTrailerState,
                heroMediaDataState,
                heroMediaMutedState,
                fullScreenBackdrop
            ) {
                derivedStateOf {
                    val (heroBackdrop, resolvedHero, enrichmentActive) = resolvedHeroState.value
                    val (heroMediaUrl, heroMediaAudioUrl, heroMediaPlaybackKey) = heroMediaDataState.value
                    val preview = resolvedHero
                    ModernHeroSceneState(
                        heroBackdrop = heroBackdrop,
                        preview = preview,
                        enrichmentActive = enrichmentActive,
                        shouldPlayTrailer = shouldPlayHeroTrailerState.value,
                        trailerFirstFrameRendered = heroTrailerFirstFrameRendered,
                        trailerUrl = heroMediaUrl,
                        trailerAudioUrl = heroMediaAudioUrl,
                        trailerPlaybackKey = heroMediaPlaybackKey,
                        trailerMuted = heroMediaMutedState.value,
                        fullScreenBackdrop = fullScreenBackdrop,
                        actionTarget = activeCarouselItemState.value?.payload,
                    )
                }
            }
            val displayedHeroScene = remember(liveHeroSceneState, verticalRowListState) {
                derivedStateOf {
                    commitModernHeroScene(
                        incoming = liveHeroSceneState.value,
                        previous = committedHeroScene.value,
                        hold = networkControlsFocused.value || heroSelectionPending.value ||
                            verticalRowListState.isScrollInProgress,
                        allowProviderPreview = true,
                    )
                }
            }
            LaunchedEffect(displayedHeroScene) {
                snapshotFlow { displayedHeroScene.value }.collect { scene ->
                    if (scene.preview != null && committedHeroScene.value != scene) committedHeroScene.value = scene
                }
            }
            val artworkScene = remember(displayedHeroScene, liveHeroSceneState, focusedArtwork) {
                derivedStateOf {
                    focusedArtwork.retainShot(displayedHeroScene.value.forFocusedArtwork(
                        focusedArtwork.item, liveHeroSceneState.value, settledHeroItemKey.value))
                }
            }
            val heroSceneStateLambda = remember(artworkScene, isSidebarExpanded) {
                { artworkScene.value.let { scene ->
                    val canLoad = latestPageActive.value && (focusedArtwork.item == null ||
                        (contentHasFocus.value && !networkControlsFocused.value && !isSidebarExpanded.value))
                    scene.copy(artworkFetchAllowed = canLoad,
                        shouldPlayTrailer = latestPageActive.value && scene.shouldPlayTrailer)
                } }
            }
            var visibleArtworkScene by remember(homeCategoryKey) {
                mutableStateOf<ModernHeroSceneState?>(null)
            }
            val onArtworkShown: (ImageRequest?) -> Unit = remember(heroSceneStateLambda, homeCategoryKey) {
                { model: ImageRequest? ->
                    val scene = heroSceneStateLambda()
                    visibleArtworkScene = scene.takeIf { model != null && it.heroBackdrop == model.data }
                    visibleArtworkScene?.let(focusedArtwork::shown)
                }
            }
            if (startupReady) LaunchedEffect(startupFocusCard?.key) {
                // The regular card focus callback confirms a mounted target. Hero decoding
                // proceeds independently, so a cold artwork cache cannot hold the remote.
                if (startupFocusCard != null) snapshotFlow {
                    contentHasFocus.value && focusedArtwork.item?.key == startupFocusCard.key
                }.first { it }
                onStartupShelfReady?.invoke()
            }
            // The same title may gain fresh metadata. Two titles sharing a URL still have separate focus visits.
            LaunchedEffect(heroSceneStateLambda, homeCategoryKey) {
                snapshotFlow {
                    val current = heroSceneStateLambda()
                    current.takeIf { it.heroBackdrop != null && it.heroBackdrop == visibleArtworkScene?.heroBackdrop }
                }.collect { scene ->
                    val previous = visibleArtworkScene
                    if (scene != null && previous != null && scene.actionTarget == previous.actionTarget &&
                        scene.heroBackdrop == previous.heroBackdrop) {
                        visibleArtworkScene = scene
                    }
                }
            }
            val captionScene = remember(artworkScene, focusedArtwork) {
                {
                    val scene = artworkScene.value
                    val card = focusedArtwork.item
                    // Actual card focus drives the title, its facts and its actions in one frame.
                    // Decoded-image publication still owns the separate Home-to-Details still.
                    if (card != null && scene.actionTarget == card.payload &&
                        (card.payload as? ModernPayload.Catalog)?.itemId?.startsWith("__placeholder_") != true
                    ) scene else scene.captionForArtwork(visibleArtworkScene)
                }
            }

            val isFullScreenState = remember(liveHeroSceneState) {
                derivedStateOf { liveHeroSceneState.value.fullScreenBackdrop }
            }
            val isFullScreenLambda = remember(isFullScreenState) {
                { isFullScreenState.value }
            }

            val localDensity = LocalDensity.current
            val rowsViewportHeightFraction = if (useLandscapePosters) 0.49f else 0.52f
            val largeText = localDensity.fontScale > 1.2f
            val expandedRowsViewportHeight = remember(screenHeight, artworkTopInset, petrol, rowsViewportHeightFraction, localDensity.fontScale) {
                val standard = if (petrol) {
                    // The first shelf starts at 464/1080 of the complete picture, before
                    // its own 8dp top inset. Its scrolling viewport stays fixed.
                    ((screenHeight + artworkTopInset) * (1f - 464f / 1080f)).coerceAtMost(screenHeight)
                } else (screenHeight * rowsViewportHeightFraction + 28.dp).coerceAtMost(screenHeight)
                val extraForText = if (largeText) 72.dp * (localDensity.fontScale - 1f).coerceAtMost(1.4f) else 0.dp
                (standard - extraForText).coerceAtLeast(screenHeight * 0.32f)
            }
            val expandedIntroAvailableState = remember(verticalRowListState) {
                derivedStateOf {
                    !compactHero.value && !verticalRowListState.isScrollInProgress &&
                        verticalRowListState.firstVisibleItemIndex == 0 &&
                        verticalRowListState.firstVisibleItemScrollOffset == 0
                }
            }
            val expandedIntroAvailable by expandedIntroAvailableState
            val canRetainFirstIntro = pageActive && petrol &&
                carouselRows.list.getOrNull(0)?.key == MODERN_CONTINUE_WATCHING_ROW_KEY &&
                carouselRows.list.getOrNull(1)?.key == HOME_NETWORK_ROW_KEY
            val composeIntroContent = remember(expandedIntroAvailableState, canRetainFirstIntro) {
                derivedStateOf {
                    expandedIntroAvailableState.value || (canRetainFirstIntro &&
                        verticalRowListState.firstVisibleItemIndex <= 1 &&
                        (activeRowKey.value == MODERN_CONTINUE_WATCHING_ROW_KEY ||
                            (activeRowKey.value == HOME_NETWORK_ROW_KEY && networkControlsFocused.value)))
                }
            }
            // Compose honors the system animator scale, including Remove animations.
            val heroCollapseProgress = animateFloatAsState(
                targetValue = if (expandedIntroAvailable) 0f else 1f,
                animationSpec = tween(NuvioTheme.motion.durations.hero, easing = NuvioTheme.motion.easings.standard),
                label = "modernHomeHeroCollapse"
            )
            // Semantics changes only at the visibility boundary. Reading the animated
            // float here would recompose the whole Home content on every draw frame.
            val expandedSemanticsVisible by remember(expandedIntroAvailableState, heroCollapseProgress) {
                derivedStateOf { expandedIntroAvailableState.value && heroCollapseProgress.value < 0.30f }
            }
            val compactSemanticsVisible by remember(heroCollapseProgress) {
                derivedStateOf { heroCollapseProgress.value >= 0.30f }
            }
            // The list has one fixed viewport. The first row owns a permanent intro
            // spacer, which scrolls away naturally instead of resizing focused content.
            val compactBandHeight = (screenHeight * if (largeText) 0.34f else 0.28f).coerceAtMost(160.dp)
            val rowsViewportHeight = screenHeight - compactBandHeight
            val expandedHeroHeight = screenHeight - expandedRowsViewportHeight
            val introSpacerHeight = (expandedHeroHeight - compactBandHeight).coerceAtLeast(0.dp)
            val artworkFadeEnd = remember(expandedHeroHeight, compactBandHeight, verticalRowListState) {
                {
                    // Retire artwork below the compact band in the same draw as
                    // the row handoff. An animated mask can trail the list and
                    // expose a bright horizontal cut for the first few frames.
                    if (compactHero.value || verticalRowListState.isScrollInProgress ||
                        verticalRowListState.firstVisibleItemIndex != 0 ||
                        verticalRowListState.firstVisibleItemScrollOffset != 0
                    ) compactBandHeight else expandedHeroHeight
                }
            }
            val rowTitleLineHeight = MaterialTheme.typography.titleMedium.lineHeight
            val rowTitleHeight = remember(rowTitleLineHeight, localDensity) {
                with(localDensity) {
                    runCatching { rowTitleLineHeight.toDp() }
                        .getOrDefault(NuvioTheme.spacing.xl)
                }
            }
            val expandedHeroBackdropHeight = remember(screenHeight, expandedRowsViewportHeight, rowTitleHeight) {
                (screenHeight - expandedRowsViewportHeight + rowTitleHeight + 14.dp).coerceAtMost(screenHeight)
            }
            val verticalRowBringIntoViewSpec = remember(localDensity, defaultBringIntoViewSpec) {
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                object : BringIntoViewSpec {
                    override val scrollAnimationSpec: AnimationSpec<Float> = defaultBringIntoViewSpec.scrollAnimationSpec
                    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                        // Whole rows own vertical alignment. A child poster or tab
                        // must not independently scroll its heading out of view.
                        return 0f
                    }
                }
            }
            val contentFocusRequester = LocalContentFocusRequester.current
            val heroMediaWidthPx = with(localDensity) { screenWidth.roundToPx().coerceAtLeast(1) }
            // Keep the decode request fixed while the visible backdrop animates; otherwise
            // every intermediate height would create a new image request.
            val heroMediaHeightPx = with(localDensity) { (screenHeight + artworkTopInset).roundToPx().coerceAtLeast(1) }
            val horizontalTap = remember(pageActive, homeCategoryKey) { HomeHeroTap() }
            val applyReleasedTap: (String?, Int) -> Unit = remember(horizontalTap, liveHeroSceneState, verticalRowListState) {
                apply@{ row: String?, index: Int ->
                    if (!horizontalTap.takeFor(row, index, android.os.SystemClock.uptimeMillis())) return@apply
                    if (verticalRowListState.isScrollInProgress || isFastScrolling.value || networkControlsFocused.value) return@apply
                    val selected = selectedHeroItem.value ?: return@apply
                    val payload = selected.payload
                    if (payload !is ModernPayload.Catalog && payload !is ModernPayload.ContinueWatching) return@apply
                    val scene = liveHeroSceneState.value
                    // A short release confirms this adjacent card. Start even a cold
                    // request now; the renderer keeps the last still until pixels arrive.
                    if (scene.actionTarget == payload && scene.heroBackdrop != null && !scene.enrichmentActive &&
                        !scene.shouldPlayTrailer && !scene.preview?.title.isNullOrBlank()) {
                        settledHeroItemKey.value = selected.key
                    }
                }
            }

            val heroMediaModifier = remember(expandedHeroBackdropHeight, screenHeight, artworkTopInset, fullScreenBackdrop) {
                // One fixed media plane continues behind the glass chrome. Only
                // its draw origin extends upward; content/focus geometry stays local.
                if (fullScreenBackdrop) {
                    Modifier.align(Alignment.TopStart).fillMaxWidth()
                        .wrapContentHeight(Alignment.Top, unbounded = true)
                        .height(screenHeight + artworkTopInset).offset(y = -artworkTopInset)
                } else {
                    Modifier.align(Alignment.TopEnd).offset(x = NuvioTheme.spacing.huge)
                        .fillMaxWidth(MODERN_HERO_MEDIA_WIDTH_FRACTION)
                        .wrapContentHeight(Alignment.Top, unbounded = true)
                        .height(expandedHeroBackdropHeight + artworkTopInset).offset(y = -artworkTopInset)
                }
            }
            val heroArtworkFadeEnd = remember(artworkFadeEnd, artworkTopInset) {
                { artworkFadeEnd() + artworkTopInset }
            }
            val shelfArtworkModifier = remember(screenHeight, artworkTopInset) {
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .wrapContentHeight(Alignment.Top, unbounded = true)
                    .height(screenHeight + artworkTopInset).offset(y = -artworkTopInset)
            }

            val fullScreenBackdropUpdated by rememberUpdatedState(fullScreenBackdrop)
            val shouldPlayCatalogHeroTrailerUpdated by rememberUpdatedState(shouldPlayCatalogHeroTrailerState.value)
            val shouldPlayCollectionHeroVideoUpdated by rememberUpdatedState(shouldPlayCollectionHeroVideoState.value)
            val heroTrailerFirstFrameRenderedUpdated by rememberUpdatedState(heroTrailerFirstFrameRendered)

            val latestMedia = rememberUpdatedState(heroMediaDataState)
            val onTrailerEndedLambda = remember {
                { key: String ->
                    heroPlayback.finish(key, latestMedia.value.value.third, collectionHeroVideoPlaybackKeyState.value) {
                        expandedCatalogFocusKey.value = null
                    }
                }
            }
            val onFirstFrameRenderedLambda = remember {
                { key: String -> heroPlayback.firstFrame(key, latestMedia.value.value.third) }
            }

            // This sibling contains only background artwork/shading. Hero labels and
            // controls below must never enter their own refraction source.
            Box(Modifier.fillMaxSize().kinnoArtworkInset(artworkTopInset)
                .cacheHomeArtwork(pageActive) { heroSceneStateLambda().shouldPlayTrailer }
                .background(ground)) {
              // Expand the captured bounds into chrome, then restore the original
              // scene origin so media crop, fades and content coordinates do not move.
              Box(Modifier.fillMaxSize().padding(top = artworkTopInset)) {
                CompositionLocalProvider(LocalHomeFocusedArtwork provides focusedArtwork) {
                    ModernHeroSection(
                        heroSceneState = heroSceneStateLambda,
                        isFullScreen = isFullScreenLambda,
                        heroMediaWidthPx = heroMediaWidthPx,
                        heroMediaHeightPx = heroMediaHeightPx,
                        rowsTop = heroArtworkFadeEnd,
                        modifier = heroMediaModifier,
                        shelfArtworkModifier = shelfArtworkModifier,
                        onTrailerEnded = onTrailerEndedLambda,
                        onFirstFrameRendered = onFirstFrameRenderedLambda,
                        onTrailerDisposed = heroPlayback::leave,
                        onArtworkShown = onArtworkShown,
                    )
                }
              }
            }

            // Fade content rows when ANY hero media (catalog trailer or collection
            // hero video) is playing in fullscreen — not just catalog trailers.
            val trailerContentAlphaState = animateFloatAsState(
                targetValue = if (fullScreenBackdropUpdated && (shouldPlayCatalogHeroTrailerUpdated || shouldPlayCollectionHeroVideoUpdated) && heroTrailerFirstFrameRenderedUpdated) 0f else 1f,
                animationSpec = tween(durationMillis = 480),
                label = "trailerContentFade"
            )

            val shouldPlayTrailerLambda = remember { { shouldPlayCatalogHeroTrailerUpdated || shouldPlayCollectionHeroVideoUpdated } }
            val heroTrailerRenderedLambda = remember { { heroTrailerFirstFrameRenderedUpdated } }

            val noHeroBackdrop by remember(captionScene) {
                derivedStateOf { captionScene().heroBackdrop.isNullOrBlank() }
            }
            val heroMetadataModifier = remember(rowHorizontalPadding, expandedRowsViewportHeight, petrol, largeText, noHeroBackdrop) {
                val bottom = if (petrol) (expandedRowsViewportHeight - 12.dp).coerceAtLeast(0.dp)
                    else expandedRowsViewportHeight + NuvioTheme.spacing.lg
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = rowHorizontalPadding, end = NuvioTheme.spacing.xxxl, bottom = bottom)
                    .fillMaxWidth(when {
                        noHeroBackdrop -> 0.76f
                        largeText -> 0.64f
                        petrol -> 0.40f
                        else -> MODERN_HERO_TEXT_WIDTH_FRACTION
                    })
            }

            HeroTitleBlock(
                previewProvider = {
                    if (composeIntroContent.value) captionScene().preview else null
                },
                enrichmentActive = { false },
                portraitMode = !useLandscapePosters,
                showImdbRatings = uiState.homeImdbRatingsVisibility.showRatings,
                mdbListShowOnHero = uiState.mdbListShowOnHero,
                mdbListRatingOrder = uiState.mdbListRatingOrder,
                trailerPlaying = {
                    if (heroSelectionPending.value) false
                    else {
                        val state = heroSceneStateLambda()
                        state.fullScreenBackdrop && shouldPlayTrailerLambda() && heroTrailerRenderedLambda()
                    }
                },
                descriptionAutoScrollEnabled = uiState.heroDescriptionAutoScrollEnabled,
                collapseProgress = 0f,
                plainTitle = true,
                actions = {
                    if (composeIntroContent.value) {
                        val displayed = captionScene()
                        val payload = displayed.actionTarget
                        if (payload != null && displayed.preview != null) {
                            val onDetails = {
                                detailReturn?.arm(fromHero = HomeHeroAction.DETAILS)
                                when (payload) {
                                    is ModernPayload.ContinueWatching -> onNavigateToDetail(payload.item.contentId(), payload.item.contentType(), "")
                                    is ModernPayload.Catalog -> onNavigateToDetail(payload.itemId, payload.itemType, payload.addonBaseUrl)
                                    is ModernPayload.CollectionFolder -> onNavigateToFolderDetail(payload.collectionId, payload.folderId)
                                }
                            }
                            CompositionLocalProvider(LocalKinnoGlassBackdrop provides heroGlassBackdrop) {
                                val playItem = (payload as? ModernPayload.ContinueWatching)?.item?.takeUnless {
                                    it is ContinueWatchingItem.NextUp && !it.info.hasAired
                                }
                                ModernHeroActions(
                                    onResume = playItem?.let { item -> { onContinueWatchingClick(item) } },
                                    resumeLabel = androidx.compose.ui.res.stringResource(
                                        if (playItem is ContinueWatchingItem.InProgress) R.string.cw_resume else R.string.detail_btn_play),
                                    onDetails = onDetails,
                                    onEnterContent = { runCatching { contentFocusRequester.requestFocus() } },
                                    detailsFocusRequester = heroDetailsRequester,
                                    onLibrary = onNavigateToLibrary?.let { open ->
                                        { detailReturn?.arm(fromHero = HomeHeroAction.LIBRARY); open() }
                                    },
                                    libraryFocusRequester = heroLibraryRequester,
                                    onFocusChanged = { heroActionsFocused.value = it },
                                    available = if (canRetainFirstIntro) expandedIntroAvailableState else null,
                                )
                            }
                        }
                    }
                },
                // The list's transparent intro spacer overlaps the hero. Give the visible
                // controls precedence for accessibility bounds and pointer hit testing.
                modifier = heroMetadataModifier.zIndex(if (expandedSemanticsVisible) 1f else 0f).graphicsLayer {
                    // The list can start moving before an animated alpha's first
                    // frame. Retire expanded content synchronously on handoff;
                    // only reveal it again after the intro has settled at the top.
                    alpha = if (compactHero.value || verticalRowListState.isScrollInProgress ||
                        verticalRowListState.firstVisibleItemIndex != 0 ||
                        verticalRowListState.firstVisibleItemScrollOffset != 0
                    ) 0f else (1f - heroCollapseProgress.value / 0.30f).coerceIn(0f, 1f)
                    translationY = -16.dp.toPx() * heroCollapseProgress.value
                }.then(if (!expandedSemanticsVisible) Modifier.clearAndSetSemantics {} else Modifier)
            )
            CompactHeroTitleBlock(
                previewProvider = { captionScene().preview },
                modifier = Modifier.align(Alignment.TopStart)
                    .height(compactBandHeight).fillMaxWidth(if (largeText) 0.74f else 0.54f)
                    .padding(start = rowHorizontalPadding, end = NuvioTheme.spacing.md, bottom = NuvioTheme.spacing.lg)
                    .graphicsLayer {
                        alpha = ((heroCollapseProgress.value - 0.30f) / 0.70f).coerceIn(0f, 1f)
                        translationY = 12.dp.toPx() * (1f - heroCollapseProgress.value)
                    }.then(if (!compactSemanticsVisible) Modifier.clearAndSetSemantics {} else Modifier),
            )

            val latestOnFocusedRowKeyChanged by rememberUpdatedState(onFocusedRowKeyChanged)
            val onActiveRowKeyChangeLambda = remember {
                { key: String? ->
                    val sameRow = activeRowKey.value == key
                    focusHolder.activeRowKey = key
                    activeRowKey.value = key
                    if (key != null) compactHero.value = key != firstRowKey.value
                    val rowIndex = key?.let { latestRowIndexByKey.value.map[it] }
                    if (sameRow && rowIndex != null && !verticalRowListState.isScrollInProgress &&
                        (verticalRowListState.firstVisibleItemIndex != rowIndex || verticalRowListState.firstVisibleItemScrollOffset != 0)) {
                        rowAlignmentRequest.intValue++
                    }
                    // saveFocusState only runs on dispose, which a system Home press never
                    // triggers, so report the focused row as it changes instead.
                    latestOnFocusedRowKeyChanged(key)
                }
            }
            val onActiveItemIndexChangeLambda = remember { { index: Int -> focusHolder.activeItemIndex = index; activeItemIndex.intValue = index } }
            val onLastHeroNavigationAtMsChangeLambda = remember { { ms: Long -> lastHeroNavigationAtMs.longValue = ms } }
            val onHeroFocusSettleDelayChangeLambda = remember { { delay: Long -> heroFocusSettleDelayMs.longValue = delay } }
            val onLastFocusedContinueWatchingIndexChangeLambda = remember { { index: Int -> lastFocusedContinueWatchingIndex.intValue = index } }
            val onFocusedCatalogSelectionChangeLambda = remember { { selection: FocusedCatalogSelection? -> focusedCatalogSelection.value = selection } }
            val onFocusedHeroMediaNonceChangeLambda = remember { { nonce: Int -> focusedHeroMediaNonce.intValue = nonce } }
            val onExpansionInteractionNonceChangeLambda = remember { { nonce: Int -> expansionInteractionNonce.intValue = nonce } }
            val onFastScrollingChangedLambda = remember { { scrolling: Boolean ->
                val wasScrolling = isFastScrolling.value
                isFastScrolling.value = scrolling
                if (wasScrolling && !scrolling) rowAlignmentRequest.intValue++
            } }
            val onExpandedCatalogFocusKeyChangeLambda = remember { { key: String? -> expandedCatalogFocusKey.value = key } }
            val onBackdropInteractionLambda = remember { { expansionInteractionNonce.intValue++; Unit } }
            val onContinueWatchingOptionsLambda = remember { { item: ContinueWatchingItem -> optionsItem.value = item } }
            val onPendingRowFocusClearedLambda = remember {
                {
                    pendingRowFocusKey.value = null
                    pendingRowFocusIndex.value = null
                    if (detailReturn?.ready == true && detailReturn.target?.heroAction == null) detailReturn.consume()
                }
            }
            val featuredRowKey = featuredRail?.state?.rowKey
            val onRowItemFocusedInternalLambda = remember(onRowItemFocusedPassedDown, applyReleasedTap, largeText, featuredRowKey) {
                { rowKey: String, index: Int, isCw: Boolean ->
                    networkControlsFocused.value = false
                    enlargedFirstShelfPoster.value = rowKey.takeIf {
                        largeText && it == firstRowKey.value &&
                            (it == HOME_NETWORK_ROW_KEY || it == HOME_GENRE_ROW_KEY || it == featuredRowKey)
                    }
                    selectedHeroItem.value = latestCarouselRows.list.firstOrNull { it.key == rowKey }?.items?.list?.getOrNull(index)
                        ?: selectedHeroItem.value
                    if (horizontalTap.awaitingFocus) applyReleasedTap(rowKey, index)
                    onRowItemFocusedPassedDown.value.invoke(rowKey, index, isCw)
                }
            }
            val stableTrailerContentAlphaLambda = remember { { trailerContentAlphaState.value } }
            val stableExpandedTrailerPreviewUrl = remember(heroTrailerUrlsState) { { heroTrailerUrlsState.value.first } }
            val stableExpandedTrailerPreviewAudioUrl = remember(heroTrailerUrlsState) { { heroTrailerUrlsState.value.second } }
            val stableEnrichedPreviews = remember(enrichedPreviews) { derivedStateOf { enrichedPreviews.value.asStable() } }
            val stableTrailerPreviewUrls = remember(trailerPreviewUrls) { trailerPreviewUrls.asStable() }
            val stableTrailerPreviewAudioUrls = remember(trailerPreviewAudioUrls) { trailerPreviewAudioUrls.asStable() }

            val stableOnRequestLazyCatalogLoad = remember(onRequestLazyCatalogLoad) {
                { catalogKey: String -> onRequestLazyCatalogLoad(catalogKey) }
            }
            val stableOnItemFocus = remember(onItemFocus) { { item: MetaPreview -> onItemFocus(item) } }
            val stableOnPreloadAdjacentItem = remember(onPreloadAdjacentItem) { { item: MetaPreview -> onPreloadAdjacentItem(item) } }

            CompositionLocalProvider(LocalKinnoGlassBackdrop provides heroGlassBackdrop,
                LocalHomeFocusedArtwork provides focusedArtwork) {
                ModernHomeRowsList(
                    networkRail = networkRail,
                    genreRail = genreRail,
                    featuredRail = featuredRail,
                    curatedRows = curatedRows,
                    // A returning hero and the last active rail share the same resumed frame.
                    // Let the rail reclaim entry only after the viewer actually leaves the hero.
                    canRestoreContentFocus = pageActive && detailReturn?.target?.heroAction == null &&
                        (startupFocusCard != null ||
                            (!heroActionsFocused.value && (!isSidebarExpanded.value || detailReturn?.ready == true))),
                    introSpacerHeight = introSpacerHeight,
                    onNetworkControlsFocused = {
                        networkControlsFocused.value = true
                        enlargedFirstShelfPoster.value = null
                    },
                    onNavigateAboveFirstRow = {
                        expandedIntroAvailableState.value &&
                            runCatching { heroDetailsRequester.requestFocus() }.getOrDefault(false)
                    },
                    onRequestRowFocus = { rowKey, index ->
                        onActiveRowKeyChangeLambda(rowKey)
                        onActiveItemIndexChangeLambda(index)
                        pendingRowFocusKey.value = rowKey
                        pendingRowFocusIndex.value = index
                        pendingRowFocusNonce.intValue++
                    },
                    carouselRows = carouselRows,
                    verticalRowListState = verticalRowListState,
                    focusedItemByRow = stableFocusedItemByRow,
                    rowListStates = stableRowListStates,
                    loadMoreRequestedTotals = stableLoadMoreRequestedTotals,
                    focusState = focusState,
                    activeRowKey = activeRowKey,
                    activeItemIndex = activeItemIndex,
                    isFastScrolling = isFastScrolling,
                    onFastScrollingChanged = onFastScrollingChangedLambda,
                    contentFocusRequester = contentFocusRequester,
                    rowsViewportHeight = rowsViewportHeight,
                    artworkBehindRows = true,
                    catalogBottomPadding = NuvioTheme.spacing.none,
                    trailerContentAlpha = stableTrailerContentAlphaLambda,
                    verticalRowBringIntoViewSpec = verticalRowBringIntoViewSpec,
                    onRowItemFocusedInternal = onRowItemFocusedInternalLambda,
                    onNavigateToDetail = onNavigateToDetail,
                    onNavigateToFolderDetail = onNavigateToFolderDetail,
                    onLoadMoreCatalog = onLoadMoreCatalog,
                    onContinueWatchingClick = onContinueWatchingClick,
                    onContinueWatchingOptions = onContinueWatchingOptionsLambda,
                    onRequestLazyCatalogLoad = stableOnRequestLazyCatalogLoad,
                    onBackdropInteraction = onBackdropInteractionLambda,
                    onItemFocus = stableOnItemFocus,
                    onPreloadAdjacentItem = stableOnPreloadAdjacentItem,
                    onExpandedCatalogFocusKeyChange = onExpandedCatalogFocusKeyChangeLambda,
                    isCatalogItemWatched = isCatalogItemWatched,
                    onCatalogItemLongPress = onCatalogItemLongPress,
                    enrichedPreviews = stableEnrichedPreviews,
                    trailerPreviewUrls = stableTrailerPreviewUrls,
                    trailerPreviewAudioUrls = stableTrailerPreviewAudioUrls,
                    useLandscapePosters = useLandscapePosters,
                    alwaysShowLandscapeClearlogo = alwaysShowLandscapeClearlogo,
                    showLabels = uiState.posterLabelsEnabled,
                    showImdbRatings = uiState.homeImdbRatingsVisibility.showRatings,
                    posterCardCornerRadius = posterCardCornerRadius,
                    focusedPosterBackdropTrailerMuted = uiState.focusedPosterBackdropTrailerMuted,
                    effectiveExpandEnabled = effectiveExpandEnabled,
                    effectiveAutoplayEnabled = effectiveAutoplayEnabled,
                    trailerPlaybackTarget = trailerPlaybackTarget,
                    expandedCatalogFocusKey = expandedCatalogFocusKey,
                    expandedTrailerPreviewUrl = stableExpandedTrailerPreviewUrl,
                    expandedTrailerPreviewAudioUrl = stableExpandedTrailerPreviewAudioUrl,
                    portraitCatalogCardWidth = portraitCatalogCardWidth,
                    portraitCatalogCardHeight = portraitCatalogCardHeight,
                    landscapeCatalogCardWidth = landscapeCatalogCardWidth,
                    landscapeCatalogCardHeight = landscapeCatalogCardHeight,
                    continueWatchingCardWidth = continueWatchingCardWidth,
                    continueWatchingCardHeight = continueWatchingCardHeight,
                    blurUnwatchedEpisodes = uiState.blurUnwatchedEpisodes,
                    useEpisodeThumbnails = uiState.useEpisodeThumbnailsInCw,
                    continueWatchingCardStyle = continueWatchingStyle,
                    continueWatchingCornerRadius = uiState.posterCardCornerRadiusDp.dp,
                    pendingRowFocusKey = pendingRowFocusKey,
                    pendingRowFocusIndex = pendingRowFocusIndex,
                    pendingRowFocusNonce = pendingRowFocusNonce,
                    onPendingRowFocusCleared = onPendingRowFocusClearedLambda,
                    onActiveRowKeyChange = onActiveRowKeyChangeLambda,
                    onActiveItemIndexChange = onActiveItemIndexChangeLambda,
                    lastHeroNavigationAtMs = lastHeroNavigationAtMs,
                    onLastHeroNavigationAtMsChange = onLastHeroNavigationAtMsChangeLambda,
                    onHeroFocusSettleDelayChange = onHeroFocusSettleDelayChangeLambda,
                    lastFocusedContinueWatchingIndex = lastFocusedContinueWatchingIndex,
                    onLastFocusedContinueWatchingIndexChange = onLastFocusedContinueWatchingIndexChangeLambda,
                    focusedCatalogSelection = focusedCatalogSelection,
                    onFocusedCatalogSelectionChange = onFocusedCatalogSelectionChangeLambda,
                    focusedHeroMediaNonce = focusedHeroMediaNonce,
                    onFocusedHeroMediaNonceChange = onFocusedHeroMediaNonceChangeLambda,
                    onExpansionInteractionNonceChange = onExpansionInteractionNonceChangeLambda,
                    blockLeftOnFirstExpandedItem = blockLeftOnFirstExpandedItem,
                    isVerticalRowsScrollingState = isVerticalRowsScrollingState,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .then(if (pageActive) Modifier.onPreviewKeyEvent { event ->
                            if (event.key != Key.DirectionLeft && event.key != Key.DirectionRight) {
                                horizontalTap.cancel()
                                return@onPreviewKeyEvent false
                            }
                            val native = event.nativeKeyEvent
                            if (event.type == KeyEventType.KeyDown) {
                                horizontalTap.down(
                                    native.downTime, native.keyCode, native.repeatCount,
                                    activeRowKey.value, activeItemIndex.intValue, lastHeroNavigationAtMs.longValue,
                                    settled = !networkControlsFocused.value && !heroSelectionPending.value,
                                )
                                return@onPreviewKeyEvent false
                            }
                            if (event.type != KeyEventType.KeyUp) return@onPreviewKeyEvent false
                            if (native.isCanceled) horizontalTap.cancel() else {
                                horizontalTap.release(native.downTime, native.eventTime, native.keyCode)
                                if (horizontalTap.awaitingFocus) applyReleasedTap(activeRowKey.value, activeItemIndex.intValue)
                            }
                            false
                        } else Modifier)
                        .nestedScroll(heroBrowseScroll)
                        .onFocusChanged { contentHasFocus.value = it.hasFocus }
                )
            }
    }

    val selectedOptionsItem = optionsItem.value
    if (pageActive && selectedOptionsItem != null) {
        ContinueWatchingOptionsDialog(
            item = selectedOptionsItem,
            onDismiss = { optionsItem.value = null },
            onRemove = {
                val targetIndex = if (uiState.continueWatchingItems.size <= 1) null
                else (lastFocusedContinueWatchingIndex.intValue).coerceAtMost(uiState.continueWatchingItems.size - 2).coerceAtLeast(0)
                pendingRowFocusKey.value = if (targetIndex != null) "continue_watching" else null
                pendingRowFocusIndex.value = targetIndex
                pendingRowFocusNonce.intValue++
                onRemoveContinueWatching(
                    selectedOptionsItem.contentId(),
                    selectedOptionsItem.season(),
                    selectedOptionsItem.episode(),
                    selectedOptionsItem is ContinueWatchingItem.NextUp
                )
                optionsItem.value = null
            },
            onDetails = {
                onNavigateToDetail(selectedOptionsItem.contentId(), selectedOptionsItem.contentType(), "")
                optionsItem.value = null
            },
            onStartFromBeginning = {
                onContinueWatchingStartFromBeginning(selectedOptionsItem)
                optionsItem.value = null
            },
            showPlayManually = showContinueWatchingManualPlayOption,
            onPlayManually = {
                onContinueWatchingPlayManually(selectedOptionsItem)
                optionsItem.value = null
            },
            onMarkWatched = {
                val targetIndex = if (uiState.continueWatchingItems.size <= 1) null
                else lastFocusedContinueWatchingIndex.intValue.coerceAtMost(uiState.continueWatchingItems.lastIndex)
                pendingRowFocusKey.value = if (targetIndex != null) "continue_watching" else null
                pendingRowFocusIndex.value = targetIndex
                pendingRowFocusNonce.intValue++
                onMarkContinueWatchingWatched(selectedOptionsItem)
                optionsItem.value = null
            }
        )
    }
}

internal fun reconcileInitialModernHeroItem(
    selected: ModernCarouselItem?,
    rows: List<HeroCarouselRow>,
): ModernCarouselItem? = selected ?: rows.asSequence()
    .flatMap { it.items.list.asSequence() }
    .firstOrNull { item ->
        val catalog = item.payload as? ModernPayload.Catalog
        catalog == null || !catalog.itemId.startsWith("__placeholder_")
    }

private class FirstShelfMeasurement {
    var distance = 0
    var viewportSize = IntSize.Zero
    var networkHeight = 0
}

internal fun effectiveFullscreenHeroBackdrop(saved: Boolean?, petrol: Boolean): Boolean = saved ?: petrol

@Composable
private fun ModernHeroSection(
    heroSceneState: () -> ModernHeroSceneState,
    isFullScreen: () -> Boolean,
    heroMediaWidthPx: Int,
    heroMediaHeightPx: Int,
    rowsTop: () -> Dp,
    modifier: Modifier,
    shelfArtworkModifier: Modifier,
    onTrailerEnded: (String) -> Unit,
    onFirstFrameRendered: (String) -> Unit,
    onArtworkShown: (ImageRequest?) -> Unit,
    onTrailerDisposed: (String) -> Unit,
) {
    val highlighterEnabled = LocalRecompositionHighlighterEnabled.current
    val bgColor = NuvioTheme.colors.Background
    ModernHeroScene(
        state = heroSceneState,
        isFullScreen = isFullScreen,
        bgColor = bgColor,
        modifier = modifier.then(if (highlighterEnabled) Modifier.recompositionHighlighter() else Modifier),
        shelfArtworkModifier = shelfArtworkModifier,
        requestWidthPx = heroMediaWidthPx,
        requestHeightPx = heroMediaHeightPx,
        rowsTop = rowsTop,
        onTrailerEnded = onTrailerEnded,
        onFirstFrameRendered = onFirstFrameRendered,
        onTrailerDisposed = onTrailerDisposed,
        onArtworkShown = onArtworkShown,
    )
}

/**
 * Runs [content] in its own recompose scope. Snapshot state read inside it recomposes only this
 * block when it changes, instead of the composable that calls it. ModernHomeContent is large, and
 * several of its effects key on focus state that changes on every D-pad press.
 */
@Composable
internal fun IsolatedReadScope(content: @Composable () -> Unit) {
    content()
}
