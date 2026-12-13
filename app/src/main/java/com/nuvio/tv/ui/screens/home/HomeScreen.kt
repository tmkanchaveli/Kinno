package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import android.util.Log
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Divider
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.ui.screens.home.HomePageLaunchedEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.ui.theme.KinnoTvButton
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.LibraryListTab
import com.nuvio.tv.domain.model.localizedMembershipTitle
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.components.ErrorState
import com.nuvio.tv.ui.components.StartupLoadingStatus
import com.nuvio.tv.ui.components.LocalStartupLoadingState
import com.nuvio.tv.ui.components.LocalStartupSplashEnabled
import com.nuvio.tv.ui.components.shouldShowHomeStartupLoader
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.core.tracking.LOCAL_LIBRARY_LIST_KEY
import com.nuvio.tv.core.tracking.supportsMembershipFor
import com.nuvio.tv.data.local.StartupAuthNotice
import com.nuvio.tv.ui.components.posteroptions.TrackingRemovalConfirmationDialog
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class HomePosterOptionsTarget(
    val item: MetaPreview,
    val addonBaseUrl: String
)

private const val HOME_STABLE_GATE_TIMEOUT_MS = 5_000L

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun HomeScreenContent(
    viewModel: HomeViewModel,
    category: HomeCategory,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit = { item ->
        onNavigateToDetail(
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.contentId
                is ContinueWatchingItem.NextUp -> item.info.contentId
            },
            when (item) {
                is ContinueWatchingItem.InProgress -> item.progress.contentType
                is ContinueWatchingItem.NextUp -> item.info.contentType
            },
            ""
        )
    },
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit = onContinueWatchingClick,
    onNavigateToCatalogSeeAll: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    onNavigateToNetwork: (HomeNetwork) -> Unit = {},
    onNavigateToGenre: (HomeGenre) -> Unit = {},
    onNavigateToTmdbSettings: () -> Unit = {},
    onNavigateToLibrary: (() -> Unit)? = null,
    onOpenAddons: () -> Unit,
    onOpenLayout: () -> Unit,
) {
    val detailReturn = remember { HomeDetailReturnState() }
    CompositionLocalProvider(LocalHomeDetailReturn provides detailReturn) {
    val pageActive = LocalPrimaryPageActive.current
    DisposableEffect(viewModel, pageActive) {
        viewModel.setHomePageActive(pageActive)
        onDispose { if (pageActive) viewModel.setHomePageActive(false) }
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val visibleUiState = remember(uiState, category) { uiState.forCategory(category) }
    val curatedViewModel: HomeCuratedRowsViewModel? =
        if (uiState.homeLayout == HomeLayout.MODERN) hiltViewModel() else null
    val defaultCuratedState = remember { HomeCuratedRowsState() }
    val curatedState = curatedViewModel?.state?.collectAsStateWithLifecycle()?.value ?: defaultCuratedState
    val customization = curatedViewModel?.customization?.collectAsStateWithLifecycle()?.value
    val curatedRows = remember(curatedViewModel, curatedState, customization) {
        curatedViewModel?.let { vm -> HomeCuratedRowsBinding(curatedState, vm::activate, vm::retry,
            vm::setVisibleIds, vm::setProvidedIds, vm.presentationCache, customization) }
    }
    // Built-in public shelves exist independently of installed addon catalogs.
    val hasCuratedShelves = curatedRows != null

    // Home was the only major screen without a lifecycle observer, so nothing ever told it to
    // look at its catalogs again.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, curatedViewModel, pageActive) {
        curatedViewModel?.setPageVisible(pageActive && lifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pageActive) {
                viewModel.beginShuffleHomeVisit()
                viewModel.refreshHomeCatalogsIfStale()
                curatedViewModel?.setPageVisible(true)
                curatedViewModel?.refreshActive()
            } else if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                curatedViewModel?.setPageVisible(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            curatedViewModel?.setPageVisible(false)
        }
    }
    val modernPresentation by viewModel.modernHomePresentation.collectAsStateWithLifecycle()
    val initialCwResolved by viewModel.initialCwResolved.collectAsStateWithLifecycle()
    val initialCwCacheEmpty by viewModel.initialCwCacheEmpty.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    val effectiveAutoplayEnabled by viewModel.effectiveAutoplayEnabled.collectAsStateWithLifecycle(
        initialValue = false
    )
    val hasCatalogContent = uiState.catalogRows.any { it.items.isNotEmpty() }
    val hasCollectionContent = uiState.homeRows.any { it is HomeRow.CollectionRow }
    val hasHeroContent = uiState.heroItems.isNotEmpty()
    val modernPresentationReady =
        uiState.homeLayout != HomeLayout.MODERN ||
            hasCuratedShelves ||
            modernPresentation.rows.list.isNotEmpty() ||
            (uiState.heroSectionEnabled && hasHeroContent && !hasCatalogContent && !hasCollectionContent)
    val startupLoadingState = LocalStartupLoadingState.current
    val sharedSplashEnabled = LocalStartupSplashEnabled.current
    // Prepare the first Modern shelf at its final bounds with either loading style.
    val coldLaunch = startupLoadingState?.complete == false
    val prepareModernForStartup = coldLaunch && uiState.homeLayout == HomeLayout.MODERN &&
        uiState.layoutPreferencesReady
    val opensUnderCover = coldLaunch && sharedSplashEnabled
    var showHomeContentWithAnimation by rememberSaveable { mutableStateOf(opensUnderCover) }
    var hasShownInitialHomeContent by rememberSaveable { mutableStateOf(opensUnderCover) }
    // Once we've shown stable home content, never go back to loading gate.
    var homeStableGateReleased by rememberSaveable { mutableStateOf(false) }
    var posterOptionsTarget by remember { mutableStateOf<HomePosterOptionsTarget?>(null) }
    LaunchedEffect(hasCuratedShelves, uiState.layoutPreferencesReady, initialCwResolved, prepareModernForStartup) {
        if (!prepareModernForStartup && hasCuratedShelves && uiState.layoutPreferencesReady && initialCwResolved) {
            homeStableGateReleased = true
        }
    }

    LaunchedEffect(uiState.homeLayout) {
        if (uiState.homeLayout != HomeLayout.MODERN) {
            HeroBackdropState.update(null)
        }
    }

    // Notify ViewModel of locale changes after activity recreation
    LaunchedEffect(Unit) {
        viewModel.notifyLocaleChanged()
    }

    val movieWatchedStatus = uiState.movieWatchedStatus
    // Use a stable lambda whose identity NEVER changes. The lambda captures
    // movieWatchedStatus via rememberUpdatedState so it always reads the latest
    // value without forcing downstream recomposition from lambda identity change.
    val latestMovieWatchedStatus = androidx.compose.runtime.rememberUpdatedState(movieWatchedStatus)
    val isCatalogItemWatched: (MetaPreview) -> Boolean = remember {
        { item: MetaPreview -> latestMovieWatchedStatus.value[homeItemStatusKey(item.id, item.apiType)] == true }
    }
    val onCatalogItemLongPress: (MetaPreview, String) -> Unit = remember {
        { item, addonBaseUrl ->
            posterOptionsTarget = HomePosterOptionsTarget(item, addonBaseUrl)
            viewModel.refreshPosterLibraryStatus(item)
        }
    }

    val onNavigateToDetailStable = remember(onNavigateToDetail, detailReturn) {
        { id: String, type: String, addon: String ->
            detailReturn.arm()
            onNavigateToDetail(id, type, addon)
        }
    }
    val onContinueWatchingClickStable = remember(onContinueWatchingClick) { onContinueWatchingClick }
    val onContinueWatchingStartFromBeginningStable = remember(onContinueWatchingStartFromBeginning) { onContinueWatchingStartFromBeginning }
    val onContinueWatchingPlayManuallyStable = remember(onContinueWatchingPlayManually) { onContinueWatchingPlayManually }
    val onNavigateToCatalogSeeAllStable = remember(onNavigateToCatalogSeeAll) { onNavigateToCatalogSeeAll }
    val onNavigateToFolderDetailStable = remember(onNavigateToFolderDetail) { onNavigateToFolderDetail }
    val onRemoveContinueWatchingStable = remember(viewModel) {
        { contentId: String, season: Int?, episode: Int?, isNextUp: Boolean ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        }
    }

    if (!homeStableGateReleased && homeCatalogStartupReady(uiState, initialCwResolved)) {
        LaunchedEffect(Unit) { homeStableGateReleased = true }
    }

    LaunchedEffect(Unit) {
        // Safety timeout — if catalogs and CW haven't loaded within this
        // window, show whatever is available.  Covers edge cases like
        // clean cache (addons loading from remote sync) and users with
        // no addons at all.
        delay(HOME_STABLE_GATE_TIMEOUT_MS)
        if (!homeStableGateReleased) {
            Log.d("HomeGate", "RELEASE timeout: isLoading=${uiState.isLoading} cwResolved=$initialCwResolved catalogs=$hasCatalogContent cwItems=${uiState.continueWatchingItems.size}")
            homeStableGateReleased = true
        }
    }

    val posterCardStyle = remember(
        uiState.posterCardWidthDp,
        uiState.posterCardCornerRadiusDp
    ) {
        val computedHeightDp = (uiState.posterCardWidthDp * 1.5f).roundToInt()
        PosterCardStyle(
            width = uiState.posterCardWidthDp.dp,
            height = computedHeightDp.dp,
            cornerRadius = uiState.posterCardCornerRadiusDp.dp,
            focusedBorderWidth = PosterCardDefaults.Style.focusedBorderWidth,
            focusedScale = PosterCardDefaults.Style.focusedScale
        )
    }

    val noAddonsError = stringResource(R.string.home_empty_no_sources_title)
    val noCatalogAddonsError = stringResource(R.string.home_error_no_catalog_addons)
    val contentMode = homeContentMode(uiState, hasCuratedShelves, noAddonsError, noCatalogAddonsError)
    val showStartupLoader = when (contentMode) {
        HomeContentMode.WAITING -> true
        HomeContentMode.NO_ADDONS, HomeContentMode.NO_CATALOGS, HomeContentMode.EMPTY -> !homeStableGateReleased
        HomeContentMode.ERROR -> false
        HomeContentMode.CONTENT -> !homeStableGateReleased || !modernPresentationReady || !showHomeContentWithAnimation
    }

    // Reports the home screen as fully drawn once it leaves the loading state so startup timing is measurable and post-launch work can be deferred.
    ReportDrawnWhen { !showStartupLoader }

    val showHomeLoader = shouldShowHomeStartupLoader(
        loading = showStartupLoader,
        sharedSplashEnabled = sharedSplashEnabled,
        startupComplete = startupLoadingState?.complete != false
    )
    LaunchedEffect(showStartupLoader, startupLoadingState) {
        if (!showStartupLoader) {
            startupLoadingState?.complete = true
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        when {
            contentMode == HomeContentMode.WAITING -> {
                Unit
            }

            contentMode == HomeContentMode.NO_ADDONS || contentMode == HomeContentMode.NO_CATALOGS ||
                contentMode == HomeContentMode.EMPTY -> {
                if (homeStableGateReleased) {
                    HomeSetupPrompt(
                        message = if (contentMode == HomeContentMode.NO_ADDONS) noAddonsError
                            else stringResource(R.string.web_no_catalogs),
                        action = stringResource(R.string.web_manage_addons_title),
                        onClick = onOpenAddons
                    )
                }
            }

            contentMode == HomeContentMode.ERROR -> {
                ErrorState(
                    modifier = Modifier.focusRequester(LocalContentFocusRequester.current),
                    message = uiState.error ?: stringResource(R.string.error_generic),
                    onRetry = { viewModel.onEvent(HomeEvent.OnRetry) }
                )
            }

            category != HomeCategory.ALL && !uiState.isLoading &&
                visibleUiState.catalogRows.isEmpty() && visibleUiState.heroItems.isEmpty() &&
                visibleUiState.continueWatchingItems.isEmpty() && visibleUiState.upcomingItems.isEmpty() &&
                visibleUiState.homeRows.isEmpty() &&
                !(uiState.homeLayout == HomeLayout.MODERN && category == HomeCategory.SERIES) -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.home_category_empty),
                        color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodyLarge)
                }
            }

            else -> {
                // On first launch, wait for stable content before revealing home.
                // Once released, never go back to loading (homeStableGateReleased is rememberSaveable).
                if (!homeStableGateReleased && !prepareModernForStartup) {
                    Unit
                } else if (!modernPresentationReady) {
                    Unit
                } else {
                    // Flip showHomeContentWithAnimation on the next frame so
                    // AnimatedVisibility can run its enter transition.
                    if (!showHomeContentWithAnimation) {
                        LaunchedEffect(Unit) {
                            kotlinx.coroutines.yield()
                            showHomeContentWithAnimation = true
                        }
                    }
                    if (!hasShownInitialHomeContent) LaunchedEffect(showHomeContentWithAnimation) {
                        if (showHomeContentWithAnimation) {
                            hasShownInitialHomeContent = true
                        }
                    }
                    AnimatedVisibility(
                        visible = showHomeContentWithAnimation,
                        enter = if (hasShownInitialHomeContent || prepareModernForStartup) {
                            EnterTransition.None
                        } else {
                            fadeIn(animationSpec = tween(320)) +
                                slideInVertically(
                                    initialOffsetY = { it / 24 },
                                    animationSpec = tween(320)
                                )
                        }
                    ) {
                        when (uiState.homeLayout) {
                            HomeLayout.CLASSIC -> ClassicHomeRoute(
                                viewModel = viewModel,
                                uiState = visibleUiState,
                                posterCardStyle = posterCardStyle,
                                onNavigateToDetail = onNavigateToDetailStable,
                                onContinueWatchingClick = onContinueWatchingClickStable,
                                onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                isCatalogItemWatched = isCatalogItemWatched,
                                onCatalogItemLongPress = onCatalogItemLongPress
                            )

                            HomeLayout.GRID -> GridHomeRoute(
                                viewModel = viewModel,
                                uiState = visibleUiState,
                                posterCardStyle = posterCardStyle,
                                onNavigateToDetail = onNavigateToDetailStable,
                                onContinueWatchingClick = onContinueWatchingClickStable,
                                onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAllStable,
                                onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                isCatalogItemWatched = isCatalogItemWatched,
                                onCatalogItemLongPress = onCatalogItemLongPress
                            )

                            HomeLayout.MODERN -> ModernHomeRoute(
                                viewModel = viewModel,
                                category = category,
                                uiState = visibleUiState,
                                curatedRows = curatedRows,
                                onOpenLayout = onOpenLayout,
                                onStartupShelfReady = if (prepareModernForStartup && !homeStableGateReleased &&
                                    (initialCwResolved || initialCwCacheEmpty || !uiState.continueWatchingEnabled)) {
                                    { homeStableGateReleased = true }
                                } else null,
                                onNavigateToLibrary = onNavigateToLibrary,
                                onNavigateToGenre = onNavigateToGenre,
                                onNavigateToNetwork = onNavigateToNetwork,
                                onNavigateToTmdbSettings = onNavigateToTmdbSettings,
                                onNavigateToDetail = onNavigateToDetailStable,
                                onContinueWatchingClick = onContinueWatchingClickStable,
                                onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginningStable,
                                onContinueWatchingPlayManually = onContinueWatchingPlayManuallyStable,
                                showContinueWatchingManualPlayOption = effectiveAutoplayEnabled,
                                onNavigateToFolderDetail = onNavigateToFolderDetailStable,
                                isCatalogItemWatched = isCatalogItemWatched,
                                onCatalogItemLongPress = onCatalogItemLongPress
                            )
                        }
                    }
                }
            }
        }

        if (showHomeLoader) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                StartupLoadingStatus()
            }
        }

        val startupAuthNotice = uiState.startupAuthNotice
        if (startupAuthNotice != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = NuvioTheme.spacing.xl)
                    .background(
                        color = Color(0xFF5A1C1C),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    text = when (startupAuthNotice) {
                        StartupAuthNotice.NUVIO -> stringResource(R.string.auth_notice_nuvio_logged_out)
                        is StartupAuthNotice.Trakt -> stringResource(R.string.auth_notice_trakt_logged_out)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextPrimary
                )
            }
        }
    }

    val selectedPoster = posterOptionsTarget
    if (pageActive && selectedPoster != null) {
        val item = selectedPoster.item
        val statusKey = homeItemStatusKey(item.id, item.apiType)
        val isMovie = item.apiType.equals("movie", ignoreCase = true)
        val isSeries = item.apiType.equals("series", ignoreCase = true) ||
            item.apiType.equals("tv", ignoreCase = true) ||
            item.apiType.equals("anime", ignoreCase = true)
        HomePosterOptionsDialog(
            title = item.name,
            isInLibrary = uiState.posterLibraryMembership[statusKey] == true,
            isLibraryPending = statusKey in uiState.posterLibraryPending,
            showManageLists = uiState.librarySourceMode != LibrarySourceMode.LOCAL,
            isMovie = isMovie,
            isSeries = isSeries,
            isWatched = movieWatchedStatus[statusKey] == true,
            isWatchedPending = statusKey in uiState.movieWatchedPending,
            onDismiss = { posterOptionsTarget = null },
            onDetails = {
                onNavigateToDetailStable(item.id, item.apiType, selectedPoster.addonBaseUrl)
                posterOptionsTarget = null
            },
            onToggleLibrary = {
                if (uiState.librarySourceMode != LibrarySourceMode.LOCAL) {
                    viewModel.openPosterListPicker(item, selectedPoster.addonBaseUrl)
                } else {
                    viewModel.togglePosterLibrary(item, selectedPoster.addonBaseUrl)
                }
                posterOptionsTarget = null
            },
            onToggleWatched = {
                if (isMovie) {
                    viewModel.togglePosterMovieWatched(item)
                } else {
                    viewModel.togglePosterSeriesWatched(item)
                }
                posterOptionsTarget = null
            }
        )
    }

    if (pageActive && uiState.showPosterListPicker) {
        val localTab = LibraryListTab(
            key = LOCAL_LIBRARY_LIST_KEY,
            title = stringResource(R.string.trakt_library_source_nuvio),
            type = LibraryListTab.Type.WATCHLIST
        )
        val contentType = uiState.posterListPickerContentType.orEmpty()
        val destinationTabs = uiState.libraryListTabs.filter { tab ->
            tab.supportsMembershipFor(contentType)
        }
        HomeLibraryListPickerDialog(
            title = uiState.posterListPickerTitle ?: stringResource(R.string.detail_lists_fallback),
            tabs = listOf(localTab) + destinationTabs,
            membership = uiState.posterListPickerMembership,
            isPending = uiState.posterListPickerPending,
            error = uiState.posterListPickerError,
            onToggle = { key -> viewModel.togglePosterListPickerMembership(key) },
            onSave = { viewModel.savePosterListPickerMembership() },
            onDismiss = { viewModel.dismissPosterListPicker() }
        )
    }

    if (pageActive && uiState.posterListPickerRemovalConfirmations.isNotEmpty()) {
        TrackingRemovalConfirmationDialog(
            itemTitle = uiState.posterListPickerTitle.orEmpty(),
            confirmations = uiState.posterListPickerRemovalConfirmations,
            isPending = uiState.posterListPickerPending,
            onConfirm = viewModel::confirmPosterListPickerRemoval,
            onDismiss = viewModel::cancelPosterListPickerRemoval
        )
    }
    }
}

@Composable
private fun ClassicHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    posterCardStyle: PosterCardStyle,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToCatalogSeeAll: (String, String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit
) {
    val focusState by viewModel.focusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    ClassicHomeContent(
        uiState = uiState,
        posterCardStyle = posterCardStyle,
        focusState = focusState,
        scrollToTopTrigger = scrollToTopTrigger,
        trailerPreviewUrls = viewModel.trailerPreviewUrls,
        trailerPreviewAudioUrls = viewModel.trailerPreviewAudioUrls,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onMarkContinueWatchingWatched = remember(viewModel) {
            { item -> viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item)) }
        },
        onRemoveContinueWatching = { contentId, season, episode, isNextUp ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        },
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onRequestTrailerPreview = { item ->
            viewModel.requestTrailerPreview(item)
        },
        onItemFocus = { item ->
            viewModel.onItemFocus(item)
        },
        onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
            viewModel.saveFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            // Authoritative: this is the row that actually held focus when Home went away.
            viewModel.setLiveFocusedRowKey(rk)
        },
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        onRequestLazyCatalogLoad = remember(viewModel) {
            { catalogKey: String -> viewModel.requestLazyCatalogLoad(catalogKey) }
        }
    )
}

@Composable
private fun GridHomeRoute(
    viewModel: HomeViewModel,
    uiState: HomeUiState,
    posterCardStyle: PosterCardStyle,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToCatalogSeeAll: (String, String, String, String) -> Unit,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit
) {
    val gridFocusState by viewModel.gridFocusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    GridHomeContent(
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        uiState = uiState,
        posterCardStyle = posterCardStyle,
        gridFocusState = gridFocusState,
        scrollToTopTrigger = scrollToTopTrigger,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onNavigateToCatalogSeeAll = onNavigateToCatalogSeeAll,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onMarkContinueWatchingWatched = remember(viewModel) {
            { item -> viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item)) }
        },
        onRemoveContinueWatching = remember(viewModel) {
            { contentId, season, episode, isNextUp ->
                viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
            }
        },
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onItemFocus = remember(viewModel) {
            { item ->
                viewModel.onItemFocus(item)
            }
        },
        onSaveGridFocusState = remember(viewModel) {
            { vi, vo, key ->
                viewModel.saveGridFocusState(vi, vo, focusedItemKey = key)
            }
        }
    )
}

@Composable
internal fun HomeSetupPrompt(message: String, action: String, onClick: () -> Unit) {
    val button = remember { FocusRequester() }
    val headerFocused = LocalSidebarExpanded.current
    // Request once on entry or return. Up and Back belong to the navigation shell.
    LaunchedEffect(Unit) {
        if (!headerFocused) button.requestFocus()
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
    ) {
        Text(
            text = message,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center
        )
        KinnoTvButton(
            primary = true,
            onClick = onClick,
            modifier = Modifier.heightIn(min = 48.dp)
                .focusRequester(LocalContentFocusRequester.current)
                .focusRequester(button)
        ) {
            Text(action, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ModernHomeRoute(
    viewModel: HomeViewModel,
    category: HomeCategory,
    uiState: HomeUiState,
    curatedRows: HomeCuratedRowsBinding?,
    onOpenLayout: () -> Unit,
    onStartupShelfReady: (() -> Unit)?,
    onNavigateToNetwork: (HomeNetwork) -> Unit,
    onNavigateToGenre: (HomeGenre) -> Unit,
    onNavigateToTmdbSettings: () -> Unit,
    onNavigateToLibrary: (() -> Unit)?,
    onNavigateToDetail: (String, String, String) -> Unit,
    onContinueWatchingClick: (ContinueWatchingItem) -> Unit,
    onContinueWatchingStartFromBeginning: (ContinueWatchingItem) -> Unit,
    onContinueWatchingPlayManually: (ContinueWatchingItem) -> Unit,
    showContinueWatchingManualPlayOption: Boolean,
    onNavigateToFolderDetail: (String, String) -> Unit = { _, _ -> },
    isCatalogItemWatched: (MetaPreview) -> Boolean,
    onCatalogItemLongPress: (MetaPreview, String) -> Unit
) {
    val hasSavedTitles by remember(viewModel) {
        viewModel.libraryRepository.libraryItems.map { it.isNotEmpty() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val preferences = curatedRows?.customization?.takeIf { it.profileId == curatedRows?.state?.profileId }?.preferences
    val networkTabs = remember(preferences) { preferences?.enabledNetworks().orEmpty() }
    val genreTabs = remember(preferences) { preferences?.enabledGenres().orEmpty() }
    val networkViewModel: HomeNetworkRailViewModel = hiltViewModel()
    val keyStatus by networkViewModel.keyStatus.collectAsStateWithLifecycle()
    val networkState by networkViewModel.state.collectAsStateWithLifecycle()
    val networkRail = remember(networkState, networkViewModel, networkTabs, onNavigateToNetwork, onNavigateToTmdbSettings) {
        HomeNetworkRailBinding(networkState, networkViewModel::activate, networkViewModel::select,
            networkViewModel::retry, networkViewModel::position,
            { id, position -> networkViewModel.rememberPosition(networkState.profileId, id, position) },
            onNavigateToTmdbSettings, onNavigateToNetwork, networkViewModel::focusSelect,
            deactivate = networkViewModel::deactivate, tabs = networkTabs)
    }
    val genreViewModel: HomeGenreRailViewModel = hiltViewModel()
    val genreState by genreViewModel.state.collectAsStateWithLifecycle()
    val genreRail = remember(genreState, genreViewModel, genreTabs, onNavigateToTmdbSettings, onNavigateToGenre) {
        HomeGenreRailBinding(genreState, genreViewModel::setVisible, genreViewModel::select,
            genreViewModel::retry, genreViewModel::position,
            { id, position -> genreViewModel.rememberPosition(genreState.profileId, id, position) },
            onNavigateToTmdbSettings, viewAll = onNavigateToGenre, focusSelect = genreViewModel::focusSelect,
            onReturnFocusConsumed = genreViewModel::consumeReturnFocus, genres = genreTabs)
    }
    val featuredViewModel: HomeFeaturedRailViewModel = hiltViewModel()
    val featuredState by featuredViewModel.state.collectAsStateWithLifecycle()
    val featuredRail = remember(featuredState, featuredViewModel, onNavigateToFolderDetail) {
        HomeFeaturedRailBinding(featuredState, featuredViewModel::setVisible, featuredViewModel::select,
            featuredViewModel::focusSelect, featuredViewModel::retry, featuredViewModel::position,
            { id, position -> featuredViewModel.rememberPosition(featuredState.profileId, id, position) },
            browse = { id ->
                val choice = featuredViewModel.prepareBrowse(id)
                val collectionId = featuredViewModel.state.value.collection?.id
                if (choice != null && collectionId != null) onNavigateToFolderDetail(collectionId, choice.folder.id)
            }, consumeReturnFocus = featuredViewModel::consumeReturnFocus)
    }
    val featuredLifecycle = LocalLifecycleOwner.current.lifecycle
    val featuredPageActive = LocalPrimaryPageActive.current && category == HomeCategory.ALL
    DisposableEffect(featuredViewModel, featuredLifecycle, featuredPageActive) {
        fun update() = featuredViewModel.setPageActive(featuredPageActive && featuredLifecycle.currentState == Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, _ -> update() }
        featuredLifecycle.addObserver(observer); update()
        onDispose { featuredLifecycle.removeObserver(observer); featuredViewModel.setPageActive(false) }
    }
    val focusState by viewModel.focusState.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()
    val fullPresentation by viewModel.modernHomePresentation.collectAsStateWithLifecycle()
    val fallbackCuratedCache = remember { HomeCuratedPresentationCache() }
    val curatedCache = curatedRows?.presentationCache ?: fallbackCuratedCache
    val enabledCatalogRows = remember(uiState.homeRows, uiState.catalogRows, fullPresentation) {
        val rows = uiState.homeRows.filterIsInstance<HomeRow.Catalog>().map { it.row }
            .ifEmpty { uiState.catalogRows }
        rows.filter { catalog -> fullPresentation.rows.list.any { row ->
            row.addonId == catalog.addonId && row.catalogId == catalog.catalogId && row.apiType == catalog.apiType
        } }
    }
    val providedCuratedIds = remember(enabledCatalogRows, uiState.hideUnreleasedContent) {
        matchedHomeCatalogSources(enabledCatalogRows, uiState.hideUnreleasedContent).keys
    }
    LaunchedEffect(curatedRows?.state?.profileId, providedCuratedIds) {
        curatedRows?.setProvidedIds?.invoke(providedCuratedIds)
    }
    val homePosterPattern = com.nuvio.tv.core.poster.patternForScreen(uiState.customPosterUrlPattern,
        com.nuvio.tv.core.poster.CustomPosterScreen.HOME, uiState.customPosterEnabledScreens)
    val allowPublicArtwork = uiState.cinemetaArtworkEnabled && keyStatus.isReady && !keyStatus.isConfigured
    val modernPresentation = remember(fullPresentation, category, curatedRows?.state, curatedCache, preferences, enabledCatalogRows,
        uiState.modernLandscapePostersEnabled, uiState.homeImdbRatingsVisibility, uiState.hideUnreleasedContent, homePosterPattern, allowPublicArtwork) {
        val filtered = fullPresentation.forCategory(category)
        curatedRows?.takeIf { preferences != null }?.let { addHomeCuratedRows(filtered, it.state, enabledCatalogRows,
            true, uiState.homeImdbRatingsVisibility.showRatings, curatedCache,
            hideUnreleased = uiState.hideUnreleasedContent, enabledIds = preferences!!.enabledCuratedIds().toSet(),
            posterPattern = homePosterPattern, allowPublicArtwork = allowPublicArtwork) } ?: filtered
    }
    // Passed down as State, not values: enrichment changes on most focus moves, and reading it
    // here recomposed all of the home content for each one.
    val enrichingItemId = viewModel.enrichingItemId.collectAsStateWithLifecycle()
    val enrichedPreviews = viewModel.enrichedPreviews.collectAsStateWithLifecycle()
    val failedEnrichmentIds = viewModel.failedEnrichmentIds.collectAsStateWithLifecycle()
    val requestTrailerPreview = remember(viewModel) {
        { itemId: String, title: String, releaseInfo: String?, apiType: String ->
            viewModel.requestTrailerPreview(itemId, title, releaseInfo, apiType)
        }
    }
    val loadMoreCatalog = remember(viewModel) {
        { catalogId: String, addonId: String, type: String, catalogKey: String ->
            viewModel.onEvent(HomeEvent.OnLoadMoreCatalog(catalogId, addonId, type, catalogKey))
        }
    }
    val removeContinueWatching = remember(viewModel) {
        { contentId: String, season: Int?, episode: Int?, isNextUp: Boolean ->
            viewModel.onEvent(HomeEvent.OnRemoveContinueWatching(contentId, season, episode, isNextUp))
        }
    }
    val saveModernFocusState = remember(viewModel) {
        { vi: Int, vo: Int, rk: String?, ikm: Map<String, String>, m: Map<String, Int>, ma: Map<String, String>, ri: Int, ii: Int ->
            viewModel.saveFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            // Authoritative: this is the row that actually held focus when Home went away.
            viewModel.setLiveFocusedRowKey(rk)
        }
    }
    val preloadAdjacentItem = remember(viewModel) {
        { item: MetaPreview ->
            viewModel.preloadAdjacentItem(item)
        }
    }
    ModernHomeContent(
        uiState = uiState,
        onOpenLayout = onOpenLayout,
        onStartupShelfReady = onStartupShelfReady.takeIf { preferences != null && keyStatus.isReady },
        onNavigateToLibrary = onNavigateToLibrary.takeIf { hasSavedTitles },
        homeCategoryKey = category.name,
        networkRail = networkRail.takeIf { keyStatus.isReady && (keyStatus.isConfigured || networkState.phase == HomeNetworkPhase.SETUP) &&
            networkState.profileId == curatedRows?.state?.profileId && preferences != null && networkTabs.any { it.id == networkState.network.id } &&
            HOME_NETWORK_ROW_KEY !in preferences.hiddenSections && category != HomeCategory.MOVIES },
        genreRail = genreRail.takeIf { keyStatus.isReady && (keyStatus.isConfigured || genreState.phase == HomeGenrePhase.SETUP) &&
            genreState.profileId == curatedRows?.state?.profileId && preferences != null && genreTabs.any { it.id == genreState.genre.id } && HOME_GENRE_ROW_KEY !in preferences.hiddenSections },
        featuredRail = featuredRail.takeIf { category == HomeCategory.ALL && featuredState.profileId == curatedRows?.state?.profileId &&
            featuredState.collection != null && uiState.homeRows.filterIsInstance<HomeRow.CollectionRow>().any { it.collection == featuredState.collection } },
        customization = preferences,
        curatedRows = curatedRows,
        modernPresentation = modernPresentation,
        focusState = focusState,
        scrollToTopTrigger = scrollToTopTrigger,
        enrichingItemId = enrichingItemId,
        enrichedPreviews = enrichedPreviews,
        failedEnrichmentIds = failedEnrichmentIds,
        trailerPreviewUrls = viewModel.trailerPreviewUrls,
        trailerPreviewAudioUrls = viewModel.trailerPreviewAudioUrls,
        onNavigateToDetail = onNavigateToDetail,
        onContinueWatchingClick = onContinueWatchingClick,
        onContinueWatchingStartFromBeginning = onContinueWatchingStartFromBeginning,
        onContinueWatchingPlayManually = onContinueWatchingPlayManually,
        showContinueWatchingManualPlayOption = showContinueWatchingManualPlayOption,
        onRequestTrailerPreview = requestTrailerPreview,
        onLoadMoreCatalog = loadMoreCatalog,
        onMarkContinueWatchingWatched = remember(viewModel) {
            { item -> viewModel.onEvent(HomeEvent.OnMarkContinueWatchingWatched(item)) }
        },
        onRemoveContinueWatching = removeContinueWatching,
        isCatalogItemWatched = isCatalogItemWatched,
        onCatalogItemLongPress = onCatalogItemLongPress,
        onNavigateToFolderDetail = onNavigateToFolderDetail,
        onItemFocus = remember(viewModel) {
            { item -> viewModel.onItemFocus(item) }
        },
        onPreloadAdjacentItem = preloadAdjacentItem,
        onSaveFocusState = saveModernFocusState,
        onFocusedRowKeyChanged = remember(viewModel) {
            { key: String? -> viewModel.setLiveFocusedRowKey(key) }
        },
        onRequestLazyCatalogLoad = remember(viewModel) {
            { catalogKey: String -> viewModel.requestLazyCatalogLoad(catalogKey) }
        }
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomePosterOptionsDialog(
    title: String,
    isInLibrary: Boolean,
    isLibraryPending: Boolean,
    showManageLists: Boolean,
    isMovie: Boolean,
    isSeries: Boolean = false,
    isWatched: Boolean,
    isWatchedPending: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.home_poster_dialog_subtitle)
    ) {
        KinnoTvButton(
            onClick = onDetails,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(primaryFocusRequester),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(stringResource(R.string.cw_action_go_to_details))
        }

        KinnoTvButton(
            onClick = onToggleLibrary,
            enabled = !isLibraryPending,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(
                if (showManageLists) {
                    stringResource(R.string.library_manage_lists)
                } else {
                    if (isInLibrary) {
                        stringResource(R.string.hero_remove_from_library)
                    } else {
                        stringResource(R.string.hero_add_to_library)
                    }
                }
            )
        }

        if (isMovie || isSeries) {
            KinnoTvButton(
                onClick = onToggleWatched,
                enabled = !isWatchedPending,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(
                    if (isWatched) {
                        stringResource(R.string.hero_mark_unwatched)
                    } else {
                        stringResource(R.string.hero_mark_watched)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomeLibraryListPickerDialog(
    title: String,
    tabs: List<LibraryListTab>,
    membership: Map<String, Boolean>,
    isPending: Boolean,
    error: String?,
    onToggle: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.detail_lists_subtitle),
        width = 500.dp
    ) {
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFFB6B6)
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(tabs, key = { it.key }) { tab ->
                val selected = membership[tab.key] == true
                val titleText = if (selected) "\u2713 ${tab.localizedMembershipTitle()}" else tab.localizedMembershipTitle()
                KinnoTvButton(
                    onClick = { onToggle(tab.key) },
                    selected = selected,
                    enabled = !isPending,
                    modifier = if (tab.key == tabs.firstOrNull()?.key) {
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(primaryFocusRequester)
                    } else {
                        Modifier.fillMaxWidth()
                    },
                    colors = ButtonDefaults.colors(
                        containerColor = if (selected) NuvioTheme.colors.FocusBackground else NuvioTheme.colors.BackgroundCard,
                        contentColor = NuvioTheme.colors.TextPrimary
                    )
                ) {
                    Text(
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Divider(color = NuvioTheme.colors.Border, thickness = NuvioTheme.spacing.hairline)

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            KinnoTvButton(
                onClick = onSave,
                primary = true,
                enabled = !isPending,
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(if (isPending) stringResource(R.string.action_saving) else stringResource(R.string.action_save))
            }
        }
    }
}
