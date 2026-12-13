package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.useKinnoPetrol

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import com.nuvio.tv.ui.screens.home.HomePageLaunchedEffect as LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.compose.ui.ExperimentalComposeUiApi
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.StableMap
import com.nuvio.tv.ui.util.StableRef
import com.nuvio.tv.ui.util.dpadVerticalFastScroll
import com.nuvio.tv.ui.util.recompositionHighlighter
import com.nuvio.tv.ui.components.rememberPlaceholderShimmerOffsetState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalComposeUiApi::class)
@Suppress("DEPRECATION")
internal fun Modifier.modernHomeFocusRestorer(
    networkOwnsFocus: Boolean,
    fallback: () -> FocusRequester,
): Modifier = if (networkOwnsFocus) this else focusRestorer(fallback)

@Composable
private fun rememberRowFocusMatch(rowKey: String, focusKey: State<String?>): () -> Boolean {
    val matches = remember(rowKey, focusKey) {
        derivedStateOf(structuralEqualityPolicy()) { focusKey.value == rowKey }
    }
    return remember(matches) { { matches.value } }
}

/** Feather the moving shelf while the stationary artwork remains visible through every gutter. */
internal fun Modifier.shelfViewportEdge(
    artworkBehindRows: Boolean,
    ground: Color,
    scrollingOrOffset: () -> Boolean,
): Modifier = drawWithCache {
    val height = minOf(size.height, (if (artworkBehindRows) 18.dp else 12.dp).roundToPx().toFloat())
    val band = Rect(0f, 0f, size.width, height)
    val brush = if (artworkBehindRows) {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = height.coerceAtLeast(1f))
    } else {
        Brush.verticalGradient(listOf(ground, Color.Transparent), endY = height.coerceAtLeast(1f))
    }
    val paint = Paint()
    onDrawWithContent {
        if (!scrollingOrOffset() || height == 0f) {
            drawContent()
        } else if (artworkBehindRows) {
            // The child graphicsLayer retains the rows' display list. Only the narrow band
            // needs transparent compositing, while the main viewport goes directly to screen.
            clipRect(top = height) { this@onDrawWithContent.drawContent() }
            clipRect(bottom = height) {
                drawContext.canvas.saveLayer(band, paint)
                try {
                    this@onDrawWithContent.drawContent()
                    drawRect(brush, size = band.size, blendMode = BlendMode.DstIn)
                } finally {
                    drawContext.canvas.restore()
                }
            }
        } else {
            drawContent()
            drawRect(brush, size = band.size)
        }
    }
}

@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalTvMaterial3Api::class,
    ExperimentalComposeUiApi::class,
    kotlinx.coroutines.FlowPreview::class
)
@Composable
internal fun ModernHomeRowsList(
    networkRail: HomeNetworkRailBinding? = null,
    genreRail: HomeGenreRailBinding? = null,
    curatedRows: HomeCuratedRowsBinding? = null,
    canRestoreContentFocus: Boolean = true,
    introSpacerHeight: Dp = 0.dp,
    onNetworkControlsFocused: () -> Unit = {},
    onRequestRowFocus: (String, Int) -> Unit = { _, _ -> },
    onNavigateAboveFirstRow: () -> Boolean,
    isVerticalRowsScrollingState: State<Boolean>,
    carouselRows: StableList<HeroCarouselRow>,
    verticalRowListState: LazyListState,
    focusedItemByRow: StableRef<MutableMap<String, Int>>,
    rowListStates: StableRef<MutableMap<String, LazyListState>>,
    loadMoreRequestedTotals: StableRef<MutableMap<String, Int>>,
    focusState: HomeScreenFocusState,
    activeRowKey: State<String?>,
    activeItemIndex: State<Int>,
    isFastScrolling: State<Boolean>,
    onFastScrollingChanged: (Boolean) -> Unit,
    contentFocusRequester: FocusRequester,
    rowsViewportHeight: Dp,
    artworkBehindRows: Boolean,
    catalogBottomPadding: Dp,
    trailerContentAlpha: () -> Float,
    verticalRowBringIntoViewSpec: BringIntoViewSpec,
    onRowItemFocusedInternal: (String, Int, Boolean) -> Unit,
    onNavigateToDetail: (String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit,
    onLoadMoreCatalog: (String, String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingOptions: (ContinueWatchingItem) -> Unit,
    onRequestLazyCatalogLoad: (String) -> Unit,
    onBackdropInteraction: () -> Unit,
    onExpandedCatalogFocusKeyChange: (String?) -> Unit,
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit,
    onItemFocus: (MetaPreview) -> Unit,
    onPreloadAdjacentItem: (MetaPreview) -> Unit,
    enrichedPreviews: State<StableMap<String, MetaPreview>>,
    trailerPreviewUrls: StableMap<String, String>,
    trailerPreviewAudioUrls: StableMap<String, String>,
    useLandscapePosters: Boolean,
    alwaysShowLandscapeClearlogo: Boolean = false,
    showLabels: Boolean,
    showImdbRatings: Boolean = true,
    posterCardCornerRadius: Dp,
    focusedPosterBackdropTrailerMuted: Boolean,
    effectiveExpandEnabled: Boolean,
    effectiveAutoplayEnabled: Boolean,
    trailerPlaybackTarget: FocusedPosterTrailerPlaybackTarget,
    expandedCatalogFocusKey: State<String?>,
    expandedTrailerPreviewUrl: () -> String?,
    expandedTrailerPreviewAudioUrl: () -> String?,
    portraitCatalogCardWidth: Dp,
    portraitCatalogCardHeight: Dp,
    landscapeCatalogCardWidth: Dp,
    landscapeCatalogCardHeight: Dp,
    continueWatchingCardWidth: Dp,
    continueWatchingCardHeight: Dp,
    blurUnwatchedEpisodes: Boolean,
    useEpisodeThumbnails: Boolean,
    continueWatchingCardStyle: ContinueWatchingCardStyle,
    continueWatchingCornerRadius: Dp,
    pendingRowFocusKey: State<String?>,
    pendingRowFocusIndex: State<Int?>,
    pendingRowFocusNonce: State<Int>,
    onPendingRowFocusCleared: () -> Unit,
    onActiveRowKeyChange: (String?) -> Unit,
    onActiveItemIndexChange: (Int) -> Unit,
    lastHeroNavigationAtMs: State<Long>,
    onLastHeroNavigationAtMsChange: (Long) -> Unit,
    onHeroFocusSettleDelayChange: (Long) -> Unit,
    lastFocusedContinueWatchingIndex: State<Int>,
    onLastFocusedContinueWatchingIndexChange: (Int) -> Unit,
    focusedCatalogSelection: State<FocusedCatalogSelection?>,
    onFocusedCatalogSelectionChange: (FocusedCatalogSelection?) -> Unit,
    focusedHeroMediaNonce: State<Int>,
    onFocusedHeroMediaNonceChange: (Int) -> Unit,
    onExpansionInteractionNonceChange: (Int) -> Unit,
    blockLeftOnFirstExpandedItem: Boolean = false,
    modifier: Modifier = Modifier,
    featuredRail: HomeFeaturedRailBinding? = null,
) {
    val pageActive = LocalPrimaryPageActive.current
    val detailReturn = LocalHomeDetailReturn.current
    // Unwrap StableRef wrappers for internal use (not passed to child composables)
    val focusedItemByRowMap = focusedItemByRow.value
    val rowListStatesMap = rowListStates.value
    val loadMoreRequestedTotalsMap = loadMoreRequestedTotals.value

    val latestOnActiveRowKeyChange = rememberUpdatedState(onActiveRowKeyChange)
    val latestOnActiveItemIndexChange = rememberUpdatedState(onActiveItemIndexChange)
    val latestOnRowItemFocused = rememberUpdatedState(onRowItemFocusedInternal)

    val rowFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val mountedCwFocus = remember { MountedCwFocusTransfer() }
    val stableItemFocusRequestersByRow = remember { mutableMapOf<String, StableRef<MutableMap<Int, FocusRequester>>>() }

    val layoutDirection = LocalLayoutDirection.current
    val petrolContinueWatching = useKinnoPetrol && continueWatchingCardStyle == ContinueWatchingCardStyle.CARD
    val petrolCardWidth = petrolContinueWatchingWidth(LocalConfiguration.current.screenWidthDp.dp)
    val petrolCardHeight = petrolCardWidth * (9f / 16f)

    val latestOnRequestLazyCatalogLoad = rememberUpdatedState(onRequestLazyCatalogLoad)
    val latestCarouselRowsForLazy = rememberUpdatedState(carouselRows)
    val latestGenreRail = rememberUpdatedState(genreRail)
    ObserveHomeFeaturedVisibility(carouselRows, verticalRowListState, featuredRail, pageActive)
    val latestCuratedRows = rememberUpdatedState(curatedRows)
    DisposableEffect(genreRail?.state?.profileId, curatedRows?.state?.profileId, pageActive) {
        onDispose {
            latestGenreRail.value?.setVisible?.invoke(false)
            latestCuratedRows.value?.setVisibleIds?.invoke(emptySet())
        }
    }
    LaunchedEffect(verticalRowListState, genreRail?.state?.profileId, curatedRows?.state?.profileId) {
        val prefetchAheadForLazy = 2
        snapshotFlow {
            val info = verticalRowListState.layoutInfo
            val firstVisible = info.visibleItemsInfo.firstOrNull()?.index ?: -1
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            firstVisible to lastVisible
        }.collectLatest { (firstVisible, lastVisible) ->
            if (lastVisible < 0) return@collectLatest
            val visibleRows = latestCarouselRowsForLazy.value.list
            latestGenreRail.value?.setVisible?.invoke(
                (firstVisible.coerceAtLeast(0)..lastVisible).any { visibleRows.getOrNull(it)?.key == HOME_GENRE_ROW_KEY })
            // Debounce: restarts on every new emission during rapid scroll.
            // Only fires when visible indices stabilize for 240ms.
            delay(240)
            val rows = latestCarouselRowsForLazy.value
            val visibleCuratedIds = (firstVisible.coerceAtLeast(0)..(lastVisible + prefetchAheadForLazy))
                .mapNotNull { idx -> rows.list.getOrNull(idx)?.key?.takeIf { it.startsWith(HOME_CURATED_PREFIX) }
                    ?.removePrefix(HOME_CURATED_PREFIX) }.toSet()
            latestCuratedRows.value?.setVisibleIds?.invoke(visibleCuratedIds)
            for (idx in firstVisible.coerceAtLeast(0)..(lastVisible + prefetchAheadForLazy)) {
                val row = rows.list.getOrNull(idx) ?: continue
                if (row.key.startsWith(HOME_CURATED_PREFIX)) {
                    continue
                }
                if (row.isLoading && row.items.list.firstOrNull()?.imageUrl.isPlaceholder()) {
                    latestOnRequestLazyCatalogLoad.value(row.key)
                }
            }
        }
    }

    val focusRestorerRequester = remember(activeRowKey) {
        {
            activeRowKey.value?.let { rowFocusRequesters[it] } ?: FocusRequester.Default
        }
    }

    val featuredRowKey = featuredRail?.state?.rowKey
    val networkOwnsFocus = remember(activeRowKey, pendingRowFocusKey, detailReturn, featuredRowKey) {
        fun isRail(key: String?) = key != null &&
            (key == HOME_NETWORK_ROW_KEY || key == HOME_GENRE_ROW_KEY || key == featuredRowKey)
        derivedStateOf {
            detailReturn?.ready == true || isRail(activeRowKey.value) || isRail(pendingRowFocusKey.value)
        }
    }
    // Materialize the same restorer at the same point in the focus chain. A change
    // of row ownership only changes that modifier, without rebuilding the LazyColumn.
    val homeFocusRestorer = remember(networkOwnsFocus, focusRestorerRequester) {
        Modifier.composed { modernHomeFocusRestorer(networkOwnsFocus.value, focusRestorerRequester) }
    }

    val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
    val pageBackground = NuvioTheme.colors.Background

    // Only run the shared shimmer while a row on screen actually draws it: rememberInfiniteTransition
    // keeps waking the Compose frame clock on every frame for as long as it is composed, even when
    // nothing reads its value. Rows below the fold stay placeholders until they are scrolled to, so
    // the check has to be on the visible rows, not on the whole list. Keyed on the list state for
    // the same reason isVerticalRowsScrollingState is in ModernHomeContent: rememberLazyListState
    // is saveable-backed and can hand back a new instance, and a derived state still holding the
    // old one would read a layout that has stopped updating.
    val needsPlaceholderShimmer by remember(verticalRowListState) {
        derivedStateOf {
            val rows = latestCarouselRowsForLazy.value.list
            verticalRowListState.layoutInfo.visibleItemsInfo.any { visibleRow ->
                rows.getOrNull(visibleRow.index)?.showsPlaceholderShimmer() == true
            }
        }
    }
    val sharedPlaceholderShimmerOffsetState = if (needsPlaceholderShimmer) {
        rememberPlaceholderShimmerOffsetState(label = "sharedRowShimmer")
    } else {
        null
    }

    CompositionLocalProvider(
        LocalBringIntoViewSpec provides verticalRowBringIntoViewSpec,
        LocalFastScrollActive provides isFastScrolling,
        LocalVerticalRowsScrolling provides isVerticalRowsScrollingState
    ) {
        LazyColumn(
            state = verticalRowListState,
            modifier = modifier
                .fillMaxWidth()
                .recompositionHighlighter()
                .height(rowsViewportHeight)
                .padding(top = NuvioTheme.spacing.sm, bottom = catalogBottomPadding)
                .clipToBounds()
                .shelfViewportEdge(artworkBehindRows, pageBackground) {
                    verticalRowListState.isScrollInProgress || verticalRowListState.firstVisibleItemScrollOffset != 0
                }
                .graphicsLayer { alpha = trailerContentAlpha() }
                .focusRequester(contentFocusRequester)
                // Network entry explicitly composes/scrolls its selected tab before
                // focus. An ancestor restorer can redirect that successful request
                // to a stale tab, so only ordinary rows use generic restoration.
                .then(homeFocusRestorer)
                .onPreviewKeyEvent { event ->
                    val lastRowKey = carouselRows.list.lastOrNull()?.key
                    if (event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionDown &&
                        effectiveExpandEnabled &&
                        expandedCatalogFocusKey.value != null &&
                        activeRowKey.value == lastRowKey
                    ) return@onPreviewKeyEvent true
                    val blockKey = if (layoutDirection == LayoutDirection.Rtl)
                        Key.DirectionRight else Key.DirectionLeft
                    if (blockLeftOnFirstExpandedItem &&
                        event.type == KeyEventType.KeyDown &&
                        event.key == blockKey &&
                        effectiveExpandEnabled &&
                        expandedCatalogFocusKey.value != null &&
                        activeItemIndex.value == 0
                    ) return@onPreviewKeyEvent true
                    false
                }
                .dpadVerticalFastScroll(
                    scrollableState = verticalRowListState,
                    throttleHorizontalRepeats = false,
                    onFastScrollingChanged = onFastScrollingChanged,
                    shouldHaltForward = {
                        val info = verticalRowListState.layoutInfo
                        val lastIdx = carouselRows.list.size - 1
                        val lastVisible = info.visibleItemsInfo.lastOrNull { it.index == lastIdx }
                        lastIdx >= 0 && lastVisible != null &&
                            lastVisible.offset + lastVisible.size <= info.viewportEndOffset
                    },
                    resolveVerticalLanding = { sign ->
                        val layoutInfo = verticalRowListState.layoutInfo
                        val visibleItems = layoutInfo.visibleItemsInfo
                        val lastIdx = carouselRows.list.size - 1
                        val viewportEnd = layoutInfo.viewportEndOffset
                        val lastRowAtBottom = lastIdx >= 0 &&
                            visibleItems.lastOrNull { it.index == lastIdx }?.let {
                                it.offset + it.size <= viewportEnd
                            } == true
                        val upwardTopRow: LazyListItemInfo? = if (sign < 0) {
                            visibleItems.firstOrNull()?.takeIf {
                                it.offset > -it.size / 2
                            }
                        } else null
                        val targetRowIndex = when {
                            lastRowAtBottom -> lastIdx
                            upwardTopRow != null -> upwardTopRow.index
                            else ->
                                visibleItems.firstOrNull { it.offset >= 0 }?.index
                                    ?: visibleItems.firstOrNull()?.index
                                    ?: verticalRowListState.firstVisibleItemIndex
                        }
                        val targetRow = carouselRows.list.getOrNull(targetRowIndex)
                        if (targetRow == null) null
                        else {
                            val savedIdx = (focusedItemByRowMap[targetRow.key] ?: 0)
                                .coerceIn(0, (targetRow.items.list.size - 1).coerceAtLeast(0))
                            latestOnActiveRowKeyChange.value(targetRow.key)
                            latestOnActiveItemIndexChange.value(savedIdx)

                            val targetItemKey = targetRow.items.list.getOrNull(savedIdx)?.key
                                ?: "${targetRow.key}_$savedIdx"
                            targetItemKey
                        }
                    },
                ),
            contentPadding = PaddingValues(bottom = rowsViewportHeight)
        ) {
            itemsIndexed(
                items = carouselRows.list,
                key = { _, row -> row.key },
                contentType = { _, row -> row.apiType ?: "modern_home_row" }
            ) { rowIndex, row ->
                val warmLeadingCards = rowIndex <= 1 && !focusState.hasSavedFocus
                if (row.key == MODERN_CONTINUE_WATCHING_ROW_KEY) {
                    val cwVisible = remember(verticalRowListState) {
                        derivedStateOf {
                            verticalRowListState.layoutInfo.visibleItemsInfo.any {
                                it.key == MODERN_CONTINUE_WATCHING_ROW_KEY
                            }
                        }
                    }
                    // Retain only through nearby rails; lower shelves must not
                    // see an offscreen CW row as their upward focus candidate.
                    RetainHomeContinueWatchingRow(pageActive,
                        curatedRows?.state?.profileId ?: networkRail?.state?.profileId ?: genreRail?.state?.profileId,
                        activeRowKey, cwVisible)
                }
                val nextKey = carouselRows.list.getOrNull(rowIndex + 1)?.key
                val followingGap = when {
                    nextKey == null -> 0.dp
                    row.key == MODERN_CONTINUE_WATCHING_ROW_KEY && nextKey == HOME_NETWORK_ROW_KEY -> 11.dp
                    row.key == HOME_NETWORK_ROW_KEY && nextKey == HOME_GENRE_ROW_KEY -> 12.dp
                    else -> NuvioTheme.spacing.xl
                }
                Column(Modifier.padding(bottom = followingGap)) {
                if (rowIndex == 0) Spacer(Modifier.height(introSpacerHeight))
                val stableOnContinueWatchingOptions = remember(onContinueWatchingOptions) {
                    { item: ContinueWatchingItem -> onContinueWatchingOptions(item) }
                }
                val stableOnRowItemFocused = remember {
                    { rowKey: String, index: Int, isContinueWatchingRow: Boolean ->
                        val rowBecameActive = activeRowKey.value != rowKey
                        val itemChanged = activeItemIndex.value != index
                        
                        if (rowBecameActive || itemChanged) {
                            val now = android.os.SystemClock.uptimeMillis()
                            onHeroFocusSettleDelayChange(homeHeroFocusDwell(lastHeroNavigationAtMs.value, now))
                            onLastHeroNavigationAtMsChange(now)
                            onActiveRowKeyChange(rowKey)
                            onActiveItemIndexChange(index)
                        }

                        // Always keep the focusedItemByRow map in sync for ALL rows
                        if (focusedItemByRowMap[rowKey] != index) {
                            focusedItemByRowMap[rowKey] = index
                        }

                        if (isContinueWatchingRow) {
                            if (lastFocusedContinueWatchingIndex.value != index) {
                                onLastFocusedContinueWatchingIndexChange(index)
                            }
                            if (focusedCatalogSelection.value != null) {
                                onFocusedCatalogSelectionChange(null)
                            }
                        }
                        latestOnRowItemFocused.value(rowKey, index, isContinueWatchingRow)
                    }
                }
                val isActiveRowLambda = rememberRowFocusMatch(row.key, activeRowKey)
                val stableOnCatalogSelectionFocused = remember {
                    { selection: FocusedCatalogSelection ->
                        val isCollectionFolder = selection.payload is ModernPayload.CollectionFolder
                        if (focusedCatalogSelection.value != selection || isCollectionFolder) {
                            onFocusedCatalogSelectionChange(selection)
                            if (isCollectionFolder) {
                                onFocusedHeroMediaNonceChange(focusedHeroMediaNonce.value + 1)
                            }
                        }
                    }
                }
                val navigatePreviousRow = {
                    val previous = carouselRows.list.getOrNull(rowIndex - 1)
                    if (previous == null) onNavigateAboveFirstRow() else {
                        onRequestRowFocus(previous.key, focusedItemByRowMap[previous.key] ?: 0)
                        true
                    }
                }
                val isGenreRow = row.key == HOME_GENRE_ROW_KEY
                val usePetrolCards = petrolContinueWatching && row.key == MODERN_CONTINUE_WATCHING_ROW_KEY
                val isFeaturedRow = row.key == featuredRail?.state?.rowKey
                val tabBinding = when {
                    isFeaturedRow -> remember(featuredRail) { featuredRail?.asTabRailBinding() }
                    isGenreRow -> remember(genreRail) { genreRail?.asTabRailBinding() }
                    else -> networkRail
                }
                val curatedId = row.key.takeIf { it.startsWith(HOME_CURATED_PREFIX) }?.removePrefix(HOME_CURATED_PREFIX)
                val curatedState = curatedId?.let { curatedRows?.state?.shelves?.get(it) }
                if ((row.key == HOME_NETWORK_ROW_KEY || isGenreRow || isFeaturedRow) && tabBinding != null) {
                    // The parent column owns vertical row alignment. These two
                    // nested rows still need normal horizontal focus scrolling.
                    CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                    HomeNetworkRail(
                        binding = tabBinding,
                        tabs = tabBinding.tabs,
                        title = row.title,
                        emptyMessage = stringResource(if (isFeaturedRow) R.string.home_featured_empty else if (isGenreRow) R.string.home_genres_empty else R.string.home_networks_empty),
                        errorMessage = stringResource(if (isFeaturedRow) R.string.home_featured_error else if (isGenreRow) R.string.home_genres_error else R.string.home_networks_error),
                        loadingMessage = stringResource(if (isFeaturedRow) R.string.home_featured_loading else if (isGenreRow) R.string.home_genres_loading else R.string.home_networks_loading),
                        tagPrefix = if (isFeaturedRow) "featured" else if (isGenreRow) "genre" else "network",
                        showBrowseAction = true,
                        browseActionLabel = if (isFeaturedRow) stringResource(R.string.home_featured_browse,
                            featuredRail?.state?.selected?.folder?.title.orEmpty()) else stringResource(if (isGenreRow) R.string.home_genres_browse else R.string.home_networks_view_all),
                        activateOnComposition = !isGenreRow && !isFeaturedRow,
                        warmLeadingCards = warmLeadingCards,
                        showSettingsAction = !isFeaturedRow,
                        row = row,
                        rowFocusRequester = rowFocusRequesters.getOrPut(row.key) { FocusRequester() },
                        isActiveRow = isActiveRowLambda,
                        pendingFocus = rememberRowFocusMatch(row.key, pendingRowFocusKey),
                        canRestoreFocus = canRestoreContentFocus,
                        availableHeight = rowsViewportHeight - NuvioTheme.spacing.sm - catalogBottomPadding,
                        onPendingFocusCleared = onPendingRowFocusCleared,
                        onHeaderFocus = {
                            onNetworkControlsFocused()
                            onActiveRowKeyChange(row.key)
                            onFocusedCatalogSelectionChange(null)
                            onExpandedCatalogFocusKeyChange(null)
                        },
                        onItemFocus = { index, item ->
                            stableOnRowItemFocused(row.key, index, false)
                            // Network posters keep a fixed size. Update the shared hero but
                            // do not arm the expanding-card trailer timer for this rail.
                            onFocusedCatalogSelectionChange(null)
                            item.metaPreview?.let(onItemFocus)
                        },
                        onNavigateToDetail = onNavigateToDetail,
                        cardWidth = if (useLandscapePosters) landscapeCatalogCardWidth else portraitCatalogCardWidth,
                        cardHeight = if (useLandscapePosters) landscapeCatalogCardHeight else portraitCatalogCardHeight,
                        cornerRadius = posterCardCornerRadius,
                        landscape = useLandscapePosters,
                        showLabels = showLabels,
                        showImdbRatings = showImdbRatings,
                        onNavigatePreviousRow = navigatePreviousRow,
                        onBrowseUp = if (petrolContinueWatching && rowIndex == 1 && row.key == HOME_NETWORK_ROW_KEY &&
                            carouselRows.list.first().key == MODERN_CONTINUE_WATCHING_ROW_KEY) {
                            {
                                val previous = carouselRows.list.first()
                                val index = focusedItemByRowMap[previous.key] ?: 0
                                val card = previous.items.list.getOrNull(index)
                                val strip = rowListStatesMap[previous.key]
                                val requester = stableItemFocusRequestersByRow[previous.key]?.value?.get(index)
                                val report = if (pageActive && canRestoreContentFocus && detailReturn?.ready != true &&
                                    activeRowKey.value == row.key && pendingRowFocusKey.value == null &&
                                    !isFastScrolling.value && !verticalRowListState.isScrollInProgress &&
                                    card != null && requester != null && strip != null && !strip.isScrollInProgress &&
                                    strip.layoutInfo.let { info -> info.visibleItemsInfo.any {
                                        it.index == index && it.key == card.key && it.offset >= info.viewportStartOffset &&
                                            it.offset + it.size <= info.viewportEndOffset
                                    } }) mountedCwFocus.capture(requester, card.key) else null
                                android.os.Trace.beginSection(if (report != null) "Home.CWUp.sync" else "Home.CWUp.fallback")
                                try {
                                    if (report != null) report() else onRequestRowFocus(previous.key, index)
                                } finally {
                                    android.os.Trace.endSection()
                                }
                            }
                        } else null,
                    )
                    }
                } else if (curatedState != null && curatedState.items.isEmpty() && row.items.list.isEmpty() &&
                    curatedState.phase in setOf(HomeCuratedPhase.ERROR, HomeCuratedPhase.EMPTY)) {
                    HomeCuratedStatusRow(
                        title = row.title, failed = curatedState.phase == HomeCuratedPhase.ERROR,
                        cardHeight = landscapeCatalogCardHeight,
                        showLabels = true,
                        focusRequester = rowFocusRequesters.getOrPut(row.key) { FocusRequester() },
                        requestFocus = canRestoreContentFocus && pendingRowFocusKey.value == row.key,
                        onFocus = { stableOnRowItemFocused(row.key, 0, false); onFocusedCatalogSelectionChange(null) },
                        onPendingFocusCleared = onPendingRowFocusCleared,
                        onRetry = { curatedRows?.retry?.invoke(curatedId!!) },
                        onNavigatePreviousRow = navigatePreviousRow,
                        onNavigateNextRow = {
                            carouselRows.list.getOrNull(rowIndex + 1)?.let { next -> onRequestRowFocus(next.key, 0) }
                        },
                    )
                } else ModernRowSection(
                    allowFocusRequests = canRestoreContentFocus,
                    warmLeadingCards = warmLeadingCards,
                    row = row,
                    isActiveRow = isActiveRowLambda,
                    rowFocusRequester = rowFocusRequesters.getOrPut(row.key) { FocusRequester() },
                    rowTitleBottom = 14.dp, // rowTitleBottom
                    focusStateCatalogRowScrollIndex = focusState.catalogRowScrollStates[row.key] ?: 0,
                    focusStateCatalogRowScrollAnchor = focusState.catalogRowScrollAnchors[row.key],
                    focusedItemByRow = focusedItemByRow,
                    rowListStates = rowListStates,
                    loadMoreRequestedTotals = loadMoreRequestedTotals,
                    pendingRowFocusKey = pendingRowFocusKey,
                    pendingRowFocusIndex = pendingRowFocusIndex,
                    pendingRowFocusNonce = pendingRowFocusNonce,
                    onPendingRowFocusCleared = onPendingRowFocusCleared,
                    onRowItemFocused = stableOnRowItemFocused,
                    useLandscapePosters = if (curatedId != null) true else useLandscapePosters,
                    alwaysShowLandscapeClearlogo = alwaysShowLandscapeClearlogo,
                    showLabels = if (curatedId != null) true else showLabels,
                    posterCardCornerRadius = posterCardCornerRadius,
                    focusedPosterBackdropTrailerMuted = focusedPosterBackdropTrailerMuted,
                    effectiveExpandEnabled = if (curatedId != null) false else effectiveExpandEnabled,
                    effectiveAutoplayEnabled = effectiveAutoplayEnabled,
                    trailerPlaybackTarget = trailerPlaybackTarget,
                    expandedCatalogFocusKey = expandedCatalogFocusKey,
                    expandedTrailerPreviewUrl = expandedTrailerPreviewUrl,
                    expandedTrailerPreviewAudioUrl = expandedTrailerPreviewAudioUrl,
                    portraitCatalogCardWidth = portraitCatalogCardWidth,
                    portraitCatalogCardHeight = portraitCatalogCardHeight,
                    landscapeCatalogCardWidth = landscapeCatalogCardWidth,
                    landscapeCatalogCardHeight = landscapeCatalogCardHeight,
                    continueWatchingCardWidth = if (usePetrolCards) petrolCardWidth else continueWatchingCardWidth,
                    continueWatchingCardHeight = if (usePetrolCards) petrolCardHeight else continueWatchingCardHeight,
                    petrolContinueWatching = usePetrolCards,
                    blurUnwatchedEpisodes = blurUnwatchedEpisodes,
                    useEpisodeThumbnails = useEpisodeThumbnails,
                    continueWatchingCardStyle = continueWatchingCardStyle,
                    continueWatchingCornerRadius = continueWatchingCornerRadius,
                    onContinueWatchingClick = onContinueWatchingClick,
                    onContinueWatchingOptions = stableOnContinueWatchingOptions,
                    isCatalogItemWatched = isCatalogItemWatched,
                    onCatalogItemLongPress = onCatalogItemLongPress,
                    onItemFocus = onItemFocus,
                    onPreloadAdjacentItem = onPreloadAdjacentItem,
                    enrichedPreviews = enrichedPreviews,
                    onCatalogSelectionFocused = stableOnCatalogSelectionFocused,
                    onNavigateToDetail = onNavigateToDetail,
                    onNavigateToFolderDetail = onNavigateToFolderDetail,
                    onLoadMoreCatalog = onLoadMoreCatalog,
                    onBackdropInteraction = onBackdropInteraction,
                    onExpandedCatalogFocusKeyChange = onExpandedCatalogFocusKeyChange,
                    sharedPlaceholderShimmerOffsetState = sharedPlaceholderShimmerOffsetState,
                    isVerticalRowsScrollingState = isVerticalRowsScrollingState,
                    mountedCwFocus = if (rowIndex == 0 && row.key == MODERN_CONTINUE_WATCHING_ROW_KEY &&
                        nextKey == HOME_NETWORK_ROW_KEY && petrolContinueWatching) mountedCwFocus else null,
                    itemFocusRequesters = stableItemFocusRequestersByRow.getOrPut(row.key) {
                        StableRef(mutableMapOf())
                    }
                )
                }
            }
        }
    }
}
