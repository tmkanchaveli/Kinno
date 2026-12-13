@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nuvio.tv.ui.screens.home


import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import com.nuvio.tv.ui.screens.home.HomePageLaunchedEffect as LaunchedEffect
import com.nuvio.tv.ui.screens.home.rememberHomePageCoroutineScope as rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.tv.R
import com.nuvio.tv.core.poster.withCustomPosterUrl
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.components.LocalAlwaysBackdropWithLogo
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.theme.kinnoFocusReflection
import com.nuvio.tv.ui.theme.kinnoQuietSurface
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.KinnoMaterialBackground
import com.nuvio.tv.ui.theme.KinnoMaterialSelectionIndicator
import com.nuvio.tv.ui.theme.WaterlineBounds
import com.nuvio.tv.ui.util.asStable
import com.nuvio.tv.ui.util.tvPointerActivation
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicLong


data class HomeNetworkRailBinding(
    val state: HomeNetworkRailState,
    val activate: () -> Unit,
    val select: (Int) -> Unit,
    val retry: () -> Unit,
    val position: (Int) -> HomeNetworkPosition,
    val rememberPosition: (Int, HomeNetworkPosition) -> Unit,
    val openSettings: () -> Unit,
    val viewAll: (HomeNetwork) -> Unit,
    val focusSelect: (Int) -> Unit = select,
    val deactivate: () -> Unit = {},
    val returnFocusRequest: Long = 0L,
    val onReturnFocusConsumed: (Long) -> Unit = {},
    val tabs: List<HomeNetwork> = HOME_NETWORKS,
)

internal fun addHomeNetworkRow(
    presentation: ModernHomePresentationState,
    state: HomeNetworkRailState,
    title: String,
    landscape: Boolean,
    showRatings: Boolean,
    posterPattern: String = "",
): ModernHomePresentationState {
    val row = buildHomeNetworkRow(state, title, landscape, showRatings, posterPattern)
    val rows = presentation.rows.list.toMutableList().apply {
        add((indexOfFirst { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY } + 1).coerceAtLeast(0), row)
    }
    return ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun HomeNetworkRail(
    binding: HomeNetworkRailBinding,
    row: HeroCarouselRow,
    rowFocusRequester: FocusRequester,
    isActiveRow: () -> Boolean,
    pendingFocus: () -> Boolean,
    onPendingFocusCleared: () -> Unit,
    onHeaderFocus: () -> Unit,
    onItemFocus: (Int, ModernCarouselItem) -> Unit,
    onNavigateToDetail: (String, String, String) -> Unit,
    cardWidth: Dp,
    cardHeight: Dp,
    cornerRadius: Dp,
    landscape: Boolean,
    showLabels: Boolean,
    showImdbRatings: Boolean = true,
    onNavigatePreviousRow: () -> Boolean = { false },
    canRestoreFocus: Boolean = true,
    availableHeight: Dp? = null,
    tabs: List<HomeNetwork> = HOME_NETWORKS,
    title: String = stringResource(R.string.home_networks_title),
    emptyMessage: String = stringResource(R.string.home_networks_empty),
    errorMessage: String = stringResource(R.string.home_networks_error),
    loadingMessage: String = stringResource(R.string.home_networks_loading),
    tagPrefix: String = "network",
    showBrowseAction: Boolean = true,
    activateOnComposition: Boolean = true,
    browseActionLabel: String = stringResource(R.string.home_networks_view_all),
    showSettingsAction: Boolean = true,
    onBrowseUp: (() -> Unit)? = null,
    warmLeadingCards: Boolean = false,
) {
    val state = binding.state
    val useLogoTiles = tagPrefix == "network"
    val useGenreTiles = tagPrefix == "genre"
    val useFeaturedTiles = tagPrefix == "featured" && useKinnoPetrol
    val discovery = useLogoTiles || useGenreTiles || useFeaturedTiles
    val alwaysShowLandscapeClearlogo = LocalAlwaysBackdropWithLogo.current
    val tabRequesters = remember(tabs) { tabs.associate { it.id to FocusRequester() } }
    val posterRequesters = remember(state.profileId, state.network.id) { mutableMapOf<Int, FocusRequester>() }
    val scope = rememberCoroutineScope()
    val tabsState = rememberLazyListState()
    val inheritedScrollSpec = LocalBringIntoViewSpec.current
    val tabDensity = LocalDensity.current
    // A horizontal rail needs visibility geometry, not the outer vertical row's anchor.
    val tabsBringIntoViewSpec = remember(inheritedScrollSpec, tabDensity.density) {
        val gutter = with(tabDensity) { 8.dp.toPx() }
        object : BringIntoViewSpec {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override val scrollAnimationSpec = inheritedScrollSpec.scrollAnimationSpec
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (!offset.isFinite() || !size.isFinite() || !containerSize.isFinite() || containerSize <= 0f) return 0f
                val end = offset + size
                if (size > containerSize && offset <= 0f && end >= containerSize) return 0f
                return when {
                    offset < 0f -> offset - gutter
                    end > containerSize -> end - containerSize + gutter
                    else -> 0f
                }
            }
        }
    }
    var tabRailWidth by remember { mutableIntStateOf(0) }
    // The content only needs the visibility boundary for its static selection
    // fallback. Per-pixel panning geometry belongs to the decorative layer below.
    val selectedTabFullyVisible by remember(tabsState, state.network.id, tabRailWidth) {
        derivedStateOf {
            tabsState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == state.network.id }
                ?.let { it.offset >= 0 && it.offset + it.size <= tabRailWidth } == true
        }
    }
    val saved = remember(state.profileId, state.network.id) { binding.position(state.network.id) }
    val postersState = remember(state.profileId, state.network.id) {
        LazyListState(saved.firstVisibleIndex, saved.offset)
    }
    var focusedPoster by remember(state.profileId, state.network.id) { mutableIntStateOf(saved.focusedIndex) }
    var entryRestored by remember(state.profileId) { mutableStateOf(false) }
    var activatedTabFocus by remember(state.profileId) { mutableStateOf<Int?>(null) }
    var directionalSelection by remember(state.profileId) { mutableStateOf(false) }
    var immediateFocusSelection by remember(state.profileId) { mutableStateOf(false) }
    var focusedTabId by remember(state.profileId) { mutableStateOf<Int?>(null) }
    var explicitBrowseTab by remember(state.profileId) { mutableStateOf<Int?>(null) }
    val userTraversalEpoch = remember(state.profileId) { AtomicLong(0L) }
    var pendingPosterEntry by remember(state.profileId) { mutableStateOf<Int?>(null) }
    HomePageOnExitEffect {
        // An interrupted pointer transfer is not a saved Browse-return request.
        activatedTabFocus = null
        pendingPosterEntry = null
        explicitBrowseTab = null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    var browseReturnPending by rememberSaveable(state.profileId, tagPrefix) { mutableStateOf(false) }
    var browseReturnArmed by rememberSaveable(state.profileId, tagPrefix) { mutableStateOf(false) }
    val consumedOwnerReturn = remember(state.profileId) { AtomicLong(0L) }
    val ownerReturnRequest = binding.returnFocusRequest.takeIf { it > consumedOwnerReturn.get() } ?: 0L
    val returningFromBrowse = (browseReturnPending && browseReturnArmed) || ownerReturnRequest != 0L
    val detailReturn = LocalHomeDetailReturn.current
    val detailTarget = detailReturn?.target?.takeIf { detailReturn.ready && it.rowKey == row.key && it.heroAction == null }
    DisposableEffect(lifecycle, state.profileId, tagPrefix) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && browseReturnPending) browseReturnArmed = true
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val viewAllFocusRequester = remember { FocusRequester() }
    val selectedTab = tabRequesters.getValue(state.network.id)
    val ready = state.items.isNotEmpty()
    val cacheStrips = (useLogoTiles || useGenreTiles) && useKinnoPetrol && LocalPrimaryPageActive.current
    val cachePosters = cacheStrips && ready && !postersState.isScrollInProgress
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val labelsHeight = if (showLabels) 50.dp * fontScale else 12.dp
    // Short landscape displays lose room to persistent navigation. Fit the
    // composite row as a unit; normal TV dimensions and list geometry stay fixed.
    val fittedCardHeight = if (availableHeight != null && fontScale <= 1.2f) {
        cardHeight.coerceAtMost((availableHeight - 120.dp * fontScale - labelsHeight).coerceAtLeast(64.dp))
    } else {
        // The vertical list scrolls to focused posters. Preserve the selected poster size when text grows.
        cardHeight
    }
    val fittedCardWidth = cardWidth * (fittedCardHeight / cardHeight)
    val bodyHeight = fittedCardHeight + labelsHeight
    val latestProfileId by rememberUpdatedState(state.profileId)
    val latestTabs by rememberUpdatedState(tabs)
    val focusSelectedTab: () -> Unit = {
        val targetId = explicitBrowseTab ?: state.network.id
        val targetRequester = tabRequesters[targetId] ?: selectedTab
        val targetTabs = tabs
        val targetProfile = state.profileId
        val targetEpoch = userTraversalEpoch.get()
        scope.launch {
            withFrameNanos { }
            yield() // Never force a remeasure from a subcomposition/focus callback's layout pass.
            if (lifecycle.currentState != Lifecycle.State.RESUMED || userTraversalEpoch.get() != targetEpoch ||
                latestProfileId != targetProfile || latestTabs != targetTabs) return@launch
            val visible = tabsState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == targetId }
                ?.let { it.offset >= 0 && it.offset + it.size <= tabRailWidth } == true
            if (!visible) tabsState.scrollToItem(tabs.indexOfFirst { it.id == targetId }.coerceAtLeast(0))
            withFrameNanos { }
            if (lifecycle.currentState != Lifecycle.State.RESUMED || userTraversalEpoch.get() != targetEpoch ||
                latestProfileId != targetProfile || latestTabs != targetTabs) return@launch
            targetRequester.requestFocus()
        }
    }
    val focusRememberedPoster: () -> Unit = {
        scope.launch {
            withFrameNanos { }
            yield()
            val index = focusedPoster.coerceIn(0, (row.items.list.size - 1).coerceAtLeast(0))
            val layout = postersState.layoutInfo
            val target = layout.visibleItemsInfo.firstOrNull { it.index == index }
            val fullyVisible = target != null && target.offset >= layout.viewportStartOffset &&
                target.offset + target.size <= layout.viewportEndOffset
            // Entering a mounted poster must not force another synchronous measure.
            // Offscreen remembered positions still use the existing restoration path.
            if (!fullyVisible) postersState.scrollToItem(index)
            withFrameNanos { }
            posterRequesters[index]?.requestFocus()
        }
    }

    val activateRail by rememberUpdatedState(binding.activate)
    val deactivateRail by rememberUpdatedState(binding.deactivate)
    DisposableEffect(activateOnComposition, lifecycleState == Lifecycle.State.RESUMED) {
        val ownsRequest = activateOnComposition && lifecycleState == Lifecycle.State.RESUMED
        if (ownsRequest) activateRail()
        onDispose { if (ownsRequest) deactivateRail() }
    }
    IsolatedReadScope {
        val pending = pendingPosterEntry ?: return@IsolatedReadScope
        val active = isActiveRow()
        LaunchedEffect(pending, state.network.id, ready, state.phase, active, lifecycleState, canRestoreFocus) {
            if (!active || !canRestoreFocus || lifecycleState != Lifecycle.State.RESUMED) {
                pendingPosterEntry = null
            } else if (pending != state.network.id) {
                // StateFlow collection can follow this explicit key event by a frame.
                // Never enter the old catalog while waiting for the committed filter.
                return@LaunchedEffect
            } else if (ready) {
                pendingPosterEntry = null
                focusRememberedPoster()
            } else if (state.phase in setOf(HomeNetworkPhase.EMPTY, HomeNetworkPhase.ERROR, HomeNetworkPhase.SETUP)) {
                pendingPosterEntry = null
            }
        }
    }

    LaunchedEffect(activatedTabFocus) {
        val id = activatedTabFocus ?: return@LaunchedEffect
        // Pointer activation may start while chrome owns focus. Let the parent
        // apply network ownership/remove its restorer before entering this tab.
        withFrameNanos { }
        if (tabRequesters.getValue(id).requestFocus()) activatedTabFocus = null
    }
    LaunchedEffect(postersState, state.profileId, state.network.id) {
        val rememberPosition = binding.rememberPosition
        snapshotFlow { HomeNetworkPosition(postersState.firstVisibleItemIndex, postersState.firstVisibleItemScrollOffset, focusedPoster) }
            .distinctUntilChanged().collect { rememberPosition(state.network.id, it) }
    }
    LaunchedEffect(detailTarget, state.profileId, state.network.id, lifecycleState, row.items, state.phase) {
        val target = detailTarget ?: return@LaunchedEffect
        if (lifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        val sameTab = target.tabId == null || target.tabId == state.network.id
        val index = row.items.list.indexOfFirst { it.key == target.itemKey }.takeIf { it >= 0 }
            ?: target.itemIndex.coerceIn(0, (row.items.list.size - 1).coerceAtLeast(0))
        val usePoster = sameTab && row.items.list.isNotEmpty()
        if (!usePoster && state.phase == HomeNetworkPhase.LOADING) return@LaunchedEffect
        withFrameNanos { }
        yield()
        if (lifecycle.currentState != Lifecycle.State.RESUMED || detailReturn?.target != target) return@LaunchedEffect
        if (usePoster) postersState.scrollToItem(index)
        else tabsState.scrollToItem(tabs.indexOf(state.network).coerceAtLeast(0))
        repeat(3) {
            withFrameNanos { }
            if (lifecycle.currentState != Lifecycle.State.RESUMED || detailReturn?.target != target) return@LaunchedEffect
            val focused = runCatching {
                if (usePoster) posterRequesters[index]?.requestFocus() == true else selectedTab.requestFocus()
            }.getOrDefault(false)
            if (focused) {
                entryRestored = true
                detailReturn?.consume()
                onPendingFocusCleared()
                return@LaunchedEffect
            }
        }
    }
    IsolatedReadScope {
        val active = isActiveRow()
        val pending = pendingFocus()
        LaunchedEffect(pending, active, state.profileId, state.network.id, lifecycleState, canRestoreFocus, returningFromBrowse, binding.returnFocusRequest, detailTarget) {
            if (detailTarget != null) return@LaunchedEffect
            val restoreEpoch = userTraversalEpoch.get()
            if (lifecycleState != Lifecycle.State.RESUMED || (!canRestoreFocus && !returningFromBrowse) ||
                (!active && !pending && !returningFromBrowse)) {
                entryRestored = false
                directionalSelection = false
                return@LaunchedEffect
            }
            // Spatial focus may already have landed on a mounted neighbour before
            // this effect runs. Wait for the destination's completed return transition:
            // Home can stay composed with the same active row behind View all.
            if (pending || !entryRestored || returningFromBrowse) {
                // The navigation owner can request this after the entire rail was
                // disposed. Re-establish row ownership before crossing an ancestor.
                if (returningFromBrowse) onHeaderFocus()
                // LazyRow subcomposition may start effects while its parent is measuring.
                // Wait for that frame and dispatch outside layout before a forced scroll remeasure.
                withFrameNanos { }
                yield()
                if (lifecycle.currentState != Lifecycle.State.RESUMED || userTraversalEpoch.get() != restoreEpoch) return@LaunchedEffect
                if (!selectedTabFullyVisible) tabsState.scrollToItem(tabs.indexOf(state.network).coerceAtLeast(0))
                withFrameNanos { }
                if (lifecycle.currentState != Lifecycle.State.RESUMED || userTraversalEpoch.get() != restoreEpoch) return@LaunchedEffect
                if (selectedTab.requestFocus()) {
                    entryRestored = true
                    browseReturnPending = false
                    browseReturnArmed = false
                    val previouslyConsumed = consumedOwnerReturn.get()
                    if (ownerReturnRequest > previouslyConsumed &&
                        consumedOwnerReturn.compareAndSet(previouslyConsumed, ownerReturnRequest)) {
                        // Recheck at consumption, after suspension: another effect may
                        // already have claimed this captured nonce. This holder is outside
                        // Compose snapshots, so the claim is immediately authoritative.
                        binding.onReturnFocusConsumed(ownerReturnRequest)
                    }
                    onPendingFocusCleared()
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().focusRequester(rowFocusRequester).focusGroup()
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key in listOf(
                    Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.Tab)) {
                // A delayed selected-tab restorer must yield to real traversal while
                // the data selection is deliberately held until focus settles.
                if (it.key != Key.DirectionDown) explicitBrowseTab = null
                userTraversalEpoch.incrementAndGet()
                entryRestored = true
                browseReturnPending = false
                browseReturnArmed = false
                val request = binding.returnFocusRequest
                if (request > 0L) {
                    consumedOwnerReturn.set(maxOf(consumedOwnerReturn.get(), request))
                    binding.onReturnFocusConsumed(request)
                }
                onPendingFocusCleared()
            }
            if (it.type == KeyEventType.KeyDown && it.key == Key.Tab) {
                immediateFocusSelection = true
                directionalSelection = true
                pendingPosterEntry = null
                val focusedId = focusedTabId
                // Keyboard traversal can leave the filter strip without another
                // filter receiving focus. Commit that explicit intent first.
                if (focusedId != null && focusedId != state.network.id) binding.select(focusedId)
                val leavesTabs = focusedId != null && if (it.isShiftPressed) {
                    focusedId == tabs.firstOrNull()?.id
                } else focusedId == tabs.lastOrNull()?.id
                if (leavesTabs) {
                    directionalSelection = false
                    if (it.isShiftPressed) {
                        explicitBrowseTab = focusedId
                        return@onPreviewKeyEvent if (showBrowseAction && state.phase !in setOf(HomeNetworkPhase.SETUP, HomeNetworkPhase.IDLE)) {
                            viewAllFocusRequester.requestFocus()
                        } else onNavigatePreviousRow()
                    } else if (ready && focusedId == state.network.id) {
                        focusRememberedPoster()
                        return@onPreviewKeyEvent true
                    } else if (state.phase == HomeNetworkPhase.LOADING ||
                        (focusedId != state.network.id && state.phase != HomeNetworkPhase.SETUP)) {
                        pendingPosterEntry = focusedId
                        return@onPreviewKeyEvent true
                    }
                    // A committed terminal catalog has no poster to await. Let
                    // Tab reach its retry/settings/next-row control normally.
                }
            }
            false
        }) {
        val inset = modernHomeGutter
        Row(Modifier.fillMaxWidth().padding(start = inset, end = 32.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (showBrowseAction) Box(if (discovery)
                Modifier.height(maxOf(28.dp, with(LocalDensity.current) { 18.sp.toDp() } + 8.dp))
                    .wrapContentHeight(Alignment.CenterVertically, unbounded = true) else Modifier) {
                NetworkAction(browseActionLabel,
                compactBrowse = discovery,
                leadingIcon = if (useGenreTiles) Icons.Outlined.Layers else Icons.Outlined.GridView,
                enabled = state.phase != HomeNetworkPhase.SETUP && state.phase != HomeNetworkPhase.IDLE,
                modifier = Modifier.focusRequester(viewAllFocusRequester).onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                        focusSelectedTab(); true
                    } else if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                        if (onBrowseUp != null) { onBrowseUp(); true } else onNavigatePreviousRow()
                    } else false
                }.onFocusChanged { if (it.isFocused) onHeaderFocus() },
                onClick = {
                    // Pointer activation can navigate without producing a focus
                    // event. Record the originating row before Home is covered.
                    onHeaderFocus()
                    // A newly mounted header can receive fallback focus on Back.
                    // Only this explicit route origin may override that once, after
                    // Home actually pauses; ordinary header ownership stays guarded.
                    browseReturnPending = true
                    browseReturnArmed = false
                    binding.viewAll(tabs.firstOrNull { it.id == explicitBrowseTab } ?: state.network)
                })
            }
            else Text(title, style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextPrimary, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ready && state.phase == HomeNetworkPhase.LOADING) Text(loadingMessage,
                style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
            if (ready && state.phase == HomeNetworkPhase.ERROR) NetworkAction(stringResource(R.string.home_networks_retry),
                modifier = Modifier.onFocusChanged { if (it.isFocused) onHeaderFocus() }
                    .onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) { focusSelectedTab(); true }
                        else if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) onNavigatePreviousRow()
                        else false
                    }, onClick = { onHeaderFocus(); binding.retry() })

            }
        }
        val tabVerticalPadding = if (discovery) 0.dp else 6.dp
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = inset, end = if (discovery) inset else 0.dp,
            top = tabVerticalPadding, bottom = tabVerticalPadding)) {
            val gap = if (discovery) 9.dp else 8.dp
            // Text-only folder names can use the space left by a short collection.
            val columns = if (useFeaturedTiles) tabs.size.coerceIn(4, 6) else 6
            val tabWidth = with(LocalDensity.current) {
                ((maxWidth.roundToPx() - gap.roundToPx() * (columns - 1)) / columns).toDp()
            }.coerceAtLeast((if (useFeaturedTiles) 152.dp else 126.dp) * fontScale)
            // Each service/genre owns one equally sized surface; no shared strip under its corners.
            CompositionLocalProvider(LocalBringIntoViewSpec provides tabsBringIntoViewSpec) {
            LazyRow(state = tabsState, modifier = Modifier.fillMaxWidth()
                .cacheStationaryStrip(useGenreTiles && cacheStrips && !tabsState.isScrollInProgress, outset = 0.dp)
                .onSizeChanged { tabRailWidth = it.width }.testTag("${tagPrefix}_tabs"),
                horizontalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(end = if (discovery) 0.dp else 32.dp)) {
                items(tabs, key = { it.id }) { network ->
                    val selected = state.network.id == network.id
                    NetworkAction(network.label, selected = selected, tabStyle = true,
                        network = network.takeIf { useLogoTiles },
                        genre = network.takeIf { useGenreTiles },
                        modifier = Modifier.then(if (discovery) Modifier.width(tabWidth) else Modifier)
                            .testTag("${tagPrefix}_tab_${network.id}").focusRequester(tabRequesters.getValue(network.id))
                            .semantics { this.selected = selected }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focusedTabId = network.id
                                    explicitBrowseTab = null
                                    onHeaderFocus()
                                    // Restoration may briefly land on a spatial neighbour.
                                    // Only directional navigation changes selected results.
                                    if (directionalSelection) {
                                        directionalSelection = false
                                        if (immediateFocusSelection) binding.select(network.id)
                                        else binding.focusSelect(network.id)
                                    }
                                } else if (focusedTabId == network.id) focusedTabId = null
                            }
                            .onPreviewKeyEvent {
                                if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.DirectionLeft, Key.DirectionRight)) {
                                    directionalSelection = true
                                    immediateFocusSelection = false
                                    pendingPosterEntry = null
                                    false
                                } else if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown &&
                                    (ready || state.phase == HomeNetworkPhase.LOADING || state.phase == HomeNetworkPhase.IDLE ||
                                        (network.id != state.network.id && state.phase != HomeNetworkPhase.SETUP))) {
                                    // Down explicitly enters this focused filter, bypassing
                                    // its passive preview delay before claiming a poster.
                                    if (ready && state.network.id == network.id) {
                                        focusRememberedPoster()
                                    } else {
                                        binding.select(network.id)
                                        pendingPosterEntry = network.id
                                    }
                                    true
                                } else if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                                    pendingPosterEntry = null
                                    if (network.id != state.network.id) binding.select(network.id)
                                    explicitBrowseTab = network.id
                                    if (!showBrowseAction || state.phase == HomeNetworkPhase.SETUP || state.phase == HomeNetworkPhase.IDLE) {
                                        onNavigatePreviousRow()
                                    } else viewAllFocusRequester.requestFocus()
                                } else false
                            },
                        onClick = {
                            onHeaderFocus()
                            pendingPosterEntry = null
                            directionalSelection = false
                            binding.select(network.id)
                            activatedTabFocus = network.id
                        })
                }
            }
            }
        }
        Box(Modifier.fillMaxWidth().height(bodyHeight).testTag("${tagPrefix}_poster_area"), contentAlignment = Alignment.CenterStart) {
            if (ready) {
                    // Catalog posters draw a small outline outside the card. Keep the full
                    // scroll-container allowance when there are external label glyphs.
                    HomeCarouselRail(postersState, inset, row.items.list.size, imageAt = { index ->
                        row.items.list.getOrNull(index)?.let { item ->
                            val art = modernHomeCardArtwork(item, landscape, alwaysShowLandscapeClearlogo, false, false)
                            ModernHomePrefetchImage(modernHomeCardImage(art, fittedCardWidth, fittedCardHeight,
                                landscape, false, tabDensity))
                        }
                    }, warmLeadingCards = warmLeadingCards) { railModifier ->
                    LazyRow(state = postersState, modifier = railModifier.cacheStationaryStrip(cachePosters,
                        outset = if (showLabels) 30.dp else 4.dp),
                        contentPadding = homeCarouselPadding(PaddingValues(start = inset,
                        end = if (discovery) inset else 32.dp, top = if (showLabels) 0.dp else 6.dp)),
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                        itemsIndexed(row.items.list, key = { _, item -> item.key }) { index, item ->
                            val preview = item.metaPreview ?: return@itemsIndexed
                            val click = {
                                onItemFocus(index, item)
                                onNavigateToDetail(preview.id, preview.apiType, (item.payload as? ModernPayload.Catalog)?.addonBaseUrl.orEmpty())
                            }
                            HomeCarouselCard(index) { cardModifier, showArtwork ->
                            ModernCarouselCard(item = item, useLandscapeOverlayTreatment = landscape, showArtwork = showArtwork,
                                alwaysShowLandscapeClearlogo = alwaysShowLandscapeClearlogo,
                                modifier = cardModifier.testTag("${tagPrefix}_poster_$index")
                                    .onPreviewKeyEvent {
                                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                                            focusSelectedTab(); true
                                        } else false
                                    }.tvPointerActivation(onClick = click),
                                focusRequester = posterRequesters.getOrPut(index) { FocusRequester() },
                                cardWidth = fittedCardWidth, cardHeight = fittedCardHeight, cardCornerRadius = cornerRadius,
                                showLabels = showLabels, focusedPosterBackdropExpandEnabled = false,
                                cachedByPosterStrip = cachePosters,
                                isBackdropExpanded = false, playTrailerInExpandedCard = false,
                                focusedPosterBackdropTrailerMuted = true, trailerPreviewUrl = null,
                                trailerPreviewAudioUrl = null, isWatched = false,
                                onFocused = { focusedPoster = index; onItemFocus(index, item) }, onClick = click,
                                onLongPress = null, onBackdropInteraction = {}, onTrailerEnded = {})
                            }
                        }
                    }
                    }
            } else {
                Column(Modifier.padding(start = inset, end = if (discovery) inset else 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(when (state.phase) {
                        HomeNetworkPhase.SETUP -> stringResource(R.string.home_networks_setup)
                        HomeNetworkPhase.EMPTY -> emptyMessage
                        HomeNetworkPhase.ERROR -> errorMessage
                        else -> loadingMessage
                    }, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (state.phase == HomeNetworkPhase.ERROR) NetworkAction(stringResource(R.string.home_networks_retry),
                            modifier = Modifier.onFocusChanged { if (it.isFocused) onHeaderFocus() },
                            onClick = { onHeaderFocus(); binding.retry() })
                        if (showSettingsAction && (state.phase == HomeNetworkPhase.SETUP || state.phase == HomeNetworkPhase.ERROR)) {
                            NetworkAction(stringResource(R.string.home_networks_settings),
                                modifier = Modifier.onFocusChanged { if (it.isFocused) onHeaderFocus() }
                                    .onPreviewKeyEvent {
                                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                                            focusSelectedTab(); true
                                        } else false
                                    }, onClick = { onHeaderFocus(); binding.openSettings() })
                        }
                    }
                }
            }
        }
    }
}

/** Grow the layer only, preserving every LazyRow measurement and item position. */
private fun Modifier.cacheStationaryStrip(enabled: Boolean, outset: Dp): Modifier {
    if (!enabled) return this
    if (outset == 0.dp) return graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    return layout { measurable, constraints ->
        val extra = outset.roundToPx()
        val layer = measurable.measure(constraints.offset(vertical = 2 * extra))
        layout(layer.width, layer.height - 2 * extra) { layer.place(0, -extra) }
    }.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .padding(vertical = outset)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NetworkAction(label: String, modifier: Modifier = Modifier, selected: Boolean = false,
    enabled: Boolean = true, tabStyle: Boolean = false,
    compactBrowse: Boolean = false,
    network: HomeNetwork? = null, genre: HomeNetwork? = null, leadingIcon: ImageVector? = null, onClick: () -> Unit) {
    if (tabStyle && network != null) {
        HomeNetworkLogoTile(network, selected, onClick, modifier, enabled)
        return
    }
    if (tabStyle && genre != null) {
        HomeGenreIconTile(genre, selected, onClick, modifier, enabled)
        return
    }
    if (tabStyle && useKinnoPetrol) {
        // Folder titles come from the configured collection. Leave space for a second line at large text sizes.
        val lineHeight = 14.sp
        val height = with(LocalDensity.current) { lineHeight.toDp() * 2 + 26.dp }
        HomeBrowseTileButton(selected, enabled, onClick, modifier.heightIn(min = height)) {
            Text(label, modifier = Modifier.padding(bottom = 4.dp), maxLines = 2,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, lineHeight = lineHeight,
                    letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)))
        }
        return
    }
    val minimumTargetHeight = with(LocalDensity.current) { maxOf(48.dp, 20.sp.toDp() + 10.dp) }
    val opticalInset = if (compactBrowse) with(LocalDensity.current) {
        ((minimumTargetHeight - maxOf(26.dp, 16.sp.toDp() + 6.dp)) / 2).coerceIn(0.dp, 11.dp)
    } else 5.dp
    val outline = remember(opticalInset) { NetworkActionOutline(opticalInset) }
    var focused by remember { mutableStateOf(false) }
    Button(onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = minimumTargetHeight).onFocusChanged { focused = it.isFocused }
            .tvPointerActivation(enabled = enabled, onClick = onClick),
        contentPadding = PaddingValues(0.dp),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(RoundedCornerShape(24.dp)),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = NuvioTheme.colors.TextPrimary),
        border = ButtonDefaults.border(focusedBorder = Border(
            BorderStroke(1.25.dp, NuvioTheme.colors.TextPrimary), shape = outline))) {
        // The large remote target keeps its visual plate and focus ring aligned as text scales.
        Box(contentAlignment = Alignment.Center) {
            val plate = Modifier.matchParentSize().padding(vertical = opticalInset)
            Box(if (leadingIcon != null && useKinnoPetrol) plate.kinnoQuietSurface(999.dp, enabled = enabled)
                else plate.kinnoControlSurface(radius = 999.dp, selected = selected, enabled = enabled)
                    .kinnoFocusReflection(focused && leadingIcon != null && enabled))
            Row(Modifier.heightIn(min = minimumTargetHeight).widthIn(min = if (leadingIcon != null && !compactBrowse) 176.dp else 0.dp)
                .padding(horizontal = if (compactBrowse) 10.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                leadingIcon?.let {
                    Icon(it, contentDescription = null, modifier = Modifier.size(if (compactBrowse) 12.dp else 18.dp))
                    Spacer(Modifier.width(if (compactBrowse) 5.dp else 8.dp))
                }
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = if (compactBrowse) 12.sp else 14.sp, lineHeight = if (compactBrowse) 16.sp else 20.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    fontWeight = FontWeight.Medium)
            }
        }
    }
}

private class NetworkActionOutline(private val opticalInset: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val inset = opticalInset.toPx().coerceAtMost(size.height / 2f)
        // TV Material draws a centered stroke: keep its full width inside the optical fill.
        val strokeInset = 0.625.dp.toPx()
        Outline.Rounded(RoundRect(strokeInset, inset + strokeInset, size.width - strokeInset,
            size.height - inset - strokeInset, CornerRadius(((size.height - 2f * inset) / 2f - strokeInset).coerceAtLeast(0f))))
    }
}
