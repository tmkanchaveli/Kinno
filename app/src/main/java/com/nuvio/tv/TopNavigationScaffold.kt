package com.nuvio.tv

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.KinnoTvButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.NavHostController
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.ui.navigation.NuvioNavHost
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.navigation.LocalNavigationTabs
import com.nuvio.tv.ui.navigation.showsTab
import com.nuvio.tv.ui.navigation.PrimaryPreloadInput
import com.nuvio.tv.ui.navigation.LocalPrimaryPreloadInput
import com.nuvio.tv.ui.navigation.observePrimaryPreloadInput
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.brandWordmarkResource
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.LocalKinnoGlassBackdrop
import com.nuvio.tv.ui.theme.KinnoMaterialSelectionIndicator
import com.nuvio.tv.ui.theme.WaterlineBounds
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay

/** The measured content space, excluding persistent navigation. */
val LocalContentViewportHeight = compositionLocalOf<Dp?> { null }

/** Fixed chrome above the media canvas; only artwork may draw into this space. */
val LocalArtworkTopInset = compositionLocalOf { 0.dp }

/** Detail trailers temporarily reclaim the chrome area; disposal restores the header. */
val LocalDetailChromeVisibility = compositionLocalOf<(Boolean) -> Unit> { {} }

private val FloatingHeaderHeight = 72.dp

private fun petrolHeaderTabInset(fontScale: Float) = (10.5f - 7f * (fontScale - 1f)).coerceIn(2f, 10.5f).dp

@Composable
private fun headerTabStyle(petrol: Boolean) = NuvioTheme.textStyles.tab.let { base ->
    base.copy(fontSize = if (petrol) base.fontSize * (13f / 14f) else base.fontSize, fontWeight = FontWeight.Medium)
}

/** The masthead shares one quieter finish across destinations. Its shape is cached at its measured size. */
private fun Modifier.petrolHeaderSurface() = drawWithCache {
    val direction = Offset(0.391f, 0.921f)
    val halfSpan = (size.width * direction.x + size.height * direction.y) / 2f
    val middle = Offset(size.width / 2f, size.height / 2f)
    val fill = Brush.linearGradient(
        0f to KinnoPetrol.DockTop.copy(alpha = 0.95f), 0.49f to KinnoPetrol.ControlBottom.copy(alpha = 0.96f),
        0.75f to KinnoPetrol.DockBottom.copy(alpha = 0.96f), 1f to KinnoPetrol.ControlTop.copy(alpha = 0.95f),
        start = middle - direction * halfSpan, end = middle + direction * halfSpan
    )
    val edge = Brush.verticalGradient(listOf(0.54f, 0.33f, 0.39f).map { KinnoPetrol.SecondaryText.copy(alpha = it) })
    val stroke = Stroke(0.5.dp.toPx())
    val inset = stroke.width / 2f
    val edgeSize = Size((size.width - stroke.width).coerceAtLeast(0f), (size.height - stroke.width).coerceAtLeast(0f))
    onDrawBehind {
        drawRoundRect(fill, cornerRadius = CornerRadius(size.height / 2f))
        drawRoundRect(edge, topLeft = Offset(inset, inset), size = edgeSize,
            cornerRadius = CornerRadius(edgeSize.height / 2f), style = stroke)
    }
}

@Composable
internal fun TopNavigationScaffold(
    navController: NavHostController,
    startDestination: String,
    currentRoute: String?,
    rootRoutes: Set<String>,
    longPressBackHeld: MutableState<Boolean>,
    activeProfileName: String,
    onSwitchProfile: () -> Unit,
    onNavigate: (String) -> Unit,
    onExitApp: () -> Unit
) {
    val isRootRoute = currentRoute in rootRoutes && currentRoute != Screen.Library.route
    val isDetailRoute = currentRoute == Screen.Detail.route || currentRoute?.startsWith("detail/") == true
    var detailChromeSuppressed by remember(currentRoute) { mutableStateOf(false) }
    val onDetailChromeVisibilityChanged: (Boolean) -> Unit = remember(currentRoute) {
        { suppressed -> detailChromeSuppressed = suppressed }
    }
    val showNavigation = isRootRoute || (isDetailRoute && !detailChromeSuppressed)
    val destinations = remember { listOf(Screen.Home.route, Screen.LiveTv.route, Screen.Sports.route,
        Screen.Search.route, Screen.Settings.route) }
    val requesters = remember { destinations.associateWith { FocusRequester() } }
    val contentRequester = remember { FocusRequester() }
    val profileRequester = remember { FocusRequester() }
    var showProfileActions by rememberSaveable { mutableStateOf(false) }
    var restoreProfileFocus by remember { mutableStateOf(false) }
    val currentEntry by navController.currentBackStackEntryAsState()
    LaunchedEffect(currentEntry) {
        if (currentEntry?.savedStateHandle?.remove<Boolean>("returnToProfileSaved") == true) {
            showProfileActions = true
        }
    }
    LaunchedEffect(restoreProfileFocus) {
        if (restoreProfileFocus) {
            withFrameNanos { }
            profileRequester.requestFocus()
            restoreProfileFocus = false
        }
    }
    val focusManager = LocalFocusManager.current
    val headerBackdrop = remember { HazeState() }
    val preloadInput = remember { PrimaryPreloadInput() }
    var navigationFocused by remember { mutableStateOf(false) }
    val navigationTabs = LocalNavigationTabs.current
    val showHomeTab = navigationTabs.showsTab(Screen.Home.route)
    val selectedRoute = currentRoute?.takeIf { it in destinations && navigationTabs.showsTab(it) }
        ?: Screen.Home.route.takeIf { showHomeTab }
    val focusNavigation = {
        runCatching { (requesters[selectedRoute] ?: profileRequester).requestFocus() }
        Unit
    }
    LaunchedEffect(currentRoute) { longPressBackHeld.value = false }
    BackHandler(enabled = isRootRoute && showNavigation) {
        if (!longPressBackHeld.value) {
            when {
                !showHomeTab && currentRoute == Screen.Search.route -> {
                    onNavigate(Screen.Home.route)
                    navigateToDrawerRoute(navController, currentRoute, Screen.Home.route)
                }
                navigationFocused -> onExitApp()
                else -> focusNavigation()
            }
        }
    }
    Box(Modifier.fillMaxSize().observePrimaryPreloadInput(preloadInput)) {
        // Capture only the neutral ground. Pages contribute their artwork/background
        // to this shared state; the NavHost's labels and effects are never recorded.
        Box(Modifier.matchParentSize()
            .then(if (isRootRoute && currentRoute != Screen.Home.route && currentRoute != Screen.LiveTv.route && currentRoute != Screen.Sports.route) Modifier.hazeSource(headerBackdrop, zIndex = -1f) else Modifier)
            .background(NuvioTheme.colors.Background))
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(top = if (showNavigation) FloatingHeaderHeight else 0.dp).onKeyEvent { event ->
                if (showNavigation && event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                    // Let the focused child finish its own row navigation before crossing into chrome.
                    if (!focusManager.moveFocus(FocusDirection.Up)) focusNavigation()
                    true
                } else false
            }
        ) {
            CompositionLocalProvider(
                LocalContentViewportHeight provides maxHeight,
                LocalArtworkTopInset provides if (showNavigation) FloatingHeaderHeight else 0.dp,
                LocalKinnoGlassBackdrop provides if (showNavigation) headerBackdrop else null,
                LocalSidebarExpanded provides (showNavigation && navigationFocused),
                LocalContentFocusRequester provides contentRequester,
                LocalPrimaryPreloadInput provides preloadInput,
                LocalDetailChromeVisibility provides onDetailChromeVisibilityChanged
            ) {
                NuvioNavHost(navController = navController, startDestination = startDestination,
                    hideBuiltInHeaders = false)
            }
        }
        if (showNavigation) {
            TopNavigationDock(currentRoute, activeProfileName, requesters, contentRequester,
                onNavigationFocused = { navigationFocused = it },
                onSwitchProfile = { showProfileActions = true },
                profileRequester = profileRequester,
                onNavigate = { route ->
                    onNavigate(route)
                    navigateToDrawerRoute(navController, currentRoute, route)
                }, hazeState = headerBackdrop)
        }
        if (showProfileActions && showNavigation) {
            ProfileActionsDialog(
                profileName = activeProfileName,
                onDismiss = {
                    showProfileActions = false
                    restoreProfileFocus = true
                },
                onSaved = {
                    showProfileActions = false
                    navController.currentBackStackEntry?.savedStateHandle?.set("returnToProfileSaved", true)
                    navController.navigate(Screen.Library.route) { launchSingleTop = true }
                },
                onProfiles = {
                    showProfileActions = false
                    onSwitchProfile()
                }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ProfileActionsDialog(profileName: String, onDismiss: () -> Unit, onSaved: () -> Unit, onProfiles: () -> Unit) {
    val savedRequester = remember { FocusRequester() }
    NuvioDialog(onDismiss = onDismiss, title = profileName.ifBlank { stringResource(R.string.profile_title) }, width = 340.dp) {
        KinnoTvButton(onClick = onSaved, modifier = Modifier.fillMaxWidth().focusRequester(savedRequester)) {
            Text(stringResource(R.string.library_title))
        }
        KinnoTvButton(onClick = onProfiles, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_profiles))
        }
        LaunchedEffect(Unit) { savedRequester.requestFocus() }
    }
}

private data class HeaderTab(val route: String, val label: Int, val icon: ImageVector, val tag: String)

private val headerTabs = listOf(
    HeaderTab(Screen.Home.route, R.string.nav_home, Icons.Outlined.Home, "top_nav_home"),
    HeaderTab(Screen.LiveTv.route, R.string.livetv_title, Icons.Outlined.LiveTv, "top_nav_live_tv"),
    HeaderTab(Screen.Sports.route, R.string.nav_sports, Icons.Outlined.SportsSoccer, "top_nav_sports")
)

/** Balanced side regions keep the primary destinations centred in the viewport. */
@Composable
internal fun TopNavigationDock(
    currentRoute: String?,
    activeProfileName: String,
    requesters: Map<String, FocusRequester>,
    contentRequester: FocusRequester,
    onNavigationFocused: (Boolean) -> Unit,
    onSwitchProfile: () -> Unit,
    onNavigate: (String) -> Unit,
    hazeState: HazeState? = null,
    cacheHeader: Boolean = true,
    profileRequester: FocusRequester = remember { FocusRequester() },
) {
    val navigationTabs = LocalNavigationTabs.current
    val tabs = remember(navigationTabs) { headerTabs.filter { navigationTabs.showsTab(it.route) } }
    val primaryRoutes = remember(tabs) { tabs.map { it.route } }
    val labels = tabs.map { stringResource(it.label) }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val petrol = useKinnoPetrol
    val textStyle = headerTabStyle(petrol)
    val tabGap = if (petrol) 2.dp else 4.dp
    val primaryInset = if (petrol) 3.dp else 6.dp
    val primarySpacing = if (tabs.isEmpty()) 0.dp else tabGap * (tabs.size - 1) + primaryInset * 2
    val iconSize = if (petrol) 13.dp else 18.dp
    val desiredPrimaryWidth = remember(labels, textStyle, density, petrol) {
        with(density) {
            labels.sumOf { textMeasurer.measure(it, textStyle, maxLines = 1).size.width }.toDp()
        } + (iconSize + 6.dp + 24.dp) * tabs.size + primarySpacing
    }
    val focusManager = LocalFocusManager.current
    var focusedPrimaryRoute by remember { mutableStateOf<String?>(null) }
    var profileFocused by remember { mutableStateOf(false) }
    var autoNavigationRoute by remember { mutableStateOf<String?>(null) }
    var requestedPrimaryFocus by remember { mutableStateOf<String?>(null) }
    val layoutDirection = LocalLayoutDirection.current
    var pendingContentRoute by remember { mutableStateOf<String?>(null) }
    val latestNavigate by rememberUpdatedState(onNavigate)
    val visualSelectedRoute = autoNavigationRoute ?: currentRoute
    val primaryBounds = remember { mutableStateMapOf<String, WaterlineBounds>() }
    var primaryWidth by remember { mutableFloatStateOf(0f) }
    val removedFocus = remember(tabs) { focusedPrimaryRoute?.takeUnless { it in primaryRoutes } }
    LaunchedEffect(tabs) {
        if (removedFocus != null) {
            val replacement = primaryRoutes.firstOrNull()?.let(requesters::getValue) ?: profileRequester
            replacement.requestFocus()
        }
    }
    LaunchedEffect(autoNavigationRoute, currentRoute, tabs) {
        val route = autoNavigationRoute ?: return@LaunchedEffect
        if (route in primaryRoutes && route != currentRoute) {
            delay(125)
            latestNavigate(route)
        }
    }
    LaunchedEffect(pendingContentRoute, currentRoute, tabs) {
        val route = pendingContentRoute ?: return@LaunchedEffect
        if (route !in primaryRoutes || route != currentRoute) return@LaunchedEffect
        withFrameNanos { }
        // A freshly selected route may still be restoring its cached rows. Keep the
        // requested entry tied to that route, and cancel if the user moves elsewhere.
        repeat(20) {
            if (focusedPrimaryRoute != route) {
                pendingContentRoute = null
                return@LaunchedEffect
            }
            if (runCatching { contentRequester.requestFocus() }.getOrDefault(false)) {
                pendingContentRoute = null
                return@LaunchedEffect
            }
            delay(50)
        }
        pendingContentRoute = null
    }
    fun navigate(route: String) {
        onNavigationFocused(true)
        requesters.getValue(route).requestFocus()
        // Explicit Home activation keeps the existing return-to-top shortcut.
        if (currentRoute != route || route == Screen.Home.route) onNavigate(route)
    }
    Box(Modifier.fillMaxWidth().height(FloatingHeaderHeight).zIndex(2f)
        .graphicsLayer {
            // Cache the complete original dock rectangle, before every original
            // padding/clip/surface. Child focus/selection changes invalidate it normally.
            // The page artwork remains outside, visible through transparent regions.
            clip = false
            compositingStrategy = if (cacheHeader) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }
        .padding(start = 32.dp, end = 32.dp, top = if (petrol) 4.dp else 8.dp,
            bottom = if (petrol) 12.dp else 8.dp)) {
        BoxWithConstraints(Modifier.fillMaxSize().testTag("top_nav_dock")) {
            val sideWidth = if (petrol) 144.dp else 176.dp
            val compactTabs = desiredPrimaryWidth > maxWidth - sideWidth * 2
            // At unusually narrow window widths retain every action in a scrollable dock.
            val minimumDockWidth = sideWidth * 2 + 48.dp * tabs.size + primarySpacing
            val dockWidth = maxOf(maxWidth, minimumDockWidth)
            Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState(), enabled = maxWidth < minimumDockWidth)
                .testTag("top_nav_scroll")) {
                Row(Modifier.width(dockWidth).fillMaxHeight()
                    .selectableGroup().onFocusChanged {
                        onNavigationFocused(it.hasFocus)
                        if (!it.hasFocus) {
                            requestedPrimaryFocus = null
                            autoNavigationRoute = null
                        }
                    }.focusProperties {
                        // Entering from page content must not select the nearest geometric tab.
                        // Leave horizontal navigation, pointer and explicit focus requests alone.
                        onEnter = {
                            if (requestedFocusDirection == FocusDirection.Up && currentRoute in primaryRoutes) {
                                requesters[currentRoute]?.requestFocus()
                            }
                        }
                    }.focusGroup()
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                            requestedPrimaryFocus = if (event.type == KeyEventType.KeyDown) {
                                val index = primaryRoutes.indexOf(focusedPrimaryRoute)
                                val physicalStep = if (event.key == Key.DirectionRight) 1 else -1
                                val step = if (layoutDirection == LayoutDirection.Rtl) -physicalStep else physicalStep
                                when {
                                    index >= 0 -> primaryRoutes.getOrNull(index + step)
                                    profileFocused && step == -1 -> primaryRoutes.lastOrNull()
                                    else -> null
                                }
                            } else null
                        }
                        // A restored focus ring is not a tab choice. Down commits only a
                        // pending directional selection; otherwise it enters the active page.
                        val target = autoNavigationRoute
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                            target != null && target in primaryRoutes && target != currentRoute) {
                            pendingContentRoute = target
                            latestNavigate(target)
                            true
                        } else false
                    }
                    .topNavigationContentEntry(contentRequester) { focusManager.moveFocus(FocusDirection.Down) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(sideWidth)) {
                        Image(painterResource(NuvioTheme.currentTheme.brandWordmarkResource),
                            contentDescription = null, contentScale = ContentScale.Fit,
                            modifier = Modifier.width(if (petrol) 102.dp else 96.dp)
                                .height(if (petrol) 32.dp else 30.dp).testTag("top_nav_brand"))
                    }
                    if (tabs.isEmpty()) Spacer(Modifier.weight(1f))
                    else Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Box(Modifier.testTag("top_nav_primary")) {
                        Box(if (petrol) Modifier.matchParentSize()
                            .padding(vertical = petrolHeaderTabInset(density.fontScale) + 0.5.dp).petrolHeaderSurface()
                            else Modifier.matchParentSize().padding(vertical = 6.dp).kinnoControlSurface(radius = 22.dp, dock = true))
                        Box(Modifier.padding(horizontal = primaryInset, vertical = 4.dp)) {
                        if (!petrol) KinnoMaterialSelectionIndicator(primaryBounds[visualSelectedRoute], primaryWidth,
                            Modifier.matchParentSize())
                        Row(if (petrol) Modifier else Modifier.onSizeChanged { primaryWidth = with(density) { it.width.toDp().value } },
                            horizontalArrangement = Arrangement.spacedBy(tabGap)) {
                            tabs.forEachIndexed { index, spec -> key(spec.route) {
                                val route = spec.route
                                val tab = Modifier.focusRequester(requesters.getValue(route))
                                val positionedTab = if (petrol) tab else tab.onGloballyPositioned { coordinates ->
                                        val position = coordinates.positionInParent()
                                        with(density) {
                                            val bounds = WaterlineBounds(position.x.toDp().value + 3f,
                                                position.y.toDp().value + 8f,
                                                (coordinates.size.width.toDp().value - 6f).coerceAtLeast(1f),
                                                (coordinates.size.height.toDp().value - 16f).coerceAtLeast(1f))
                                            if (primaryBounds[route] != bounds) primaryBounds[route] = bounds
                                        }
                                    }
                                NavigationTab(labels[index], visualSelectedRoute == route, { navigate(route) },
                                    positionedTab, spec.icon, spec.tag,
                                    iconOnly = compactTabs, hazeState = hazeState,
                                    sharedSelection = !petrol,
                                    onFocus = { focused ->
                                        if (focused) {
                                            focusedPrimaryRoute = route
                                            autoNavigationRoute = route.takeIf { it == requestedPrimaryFocus }
                                            requestedPrimaryFocus = null
                                        } else if (focusedPrimaryRoute == route) {
                                            focusedPrimaryRoute = null
                                            autoNavigationRoute = null
                                        }
                                    })
                            }
                            }
                        }
                        }
                        }
                    }
                    Box(Modifier.width(sideWidth), contentAlignment = Alignment.CenterEnd) {
                        Row(Modifier.testTag("top_nav_utilities")
                            .padding(horizontal = if (petrol) 0.dp else 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (petrol) 0.dp else 4.dp)) {
                            val profileLabel = listOf(stringResource(R.string.profile_title), activeProfileName)
                                .filter { it.isNotBlank() }.joinToString(", ")
                            NavigationTab(profileLabel,
                                false, onSwitchProfile, Modifier.focusRequester(profileRequester), if (petrol) Icons.Outlined.PersonOutline else Icons.Default.Person, "top_nav_profile", iconOnly = true, circular = true, hazeState = hazeState,
                                onFocus = { profileFocused = it }, role = Role.Button)
                            NavigationTab(stringResource(R.string.nav_search), currentRoute == Screen.Search.route,
                                { navigate(Screen.Search.route) }, Modifier.focusRequester(requesters.getValue(Screen.Search.route)),
                                Icons.Default.Search, "top_nav_search", iconOnly = true, circular = true, hazeState = hazeState)
                            NavigationTab(stringResource(R.string.nav_settings), currentRoute == Screen.Settings.route,
                                { navigate(Screen.Settings.route) }, Modifier.focusRequester(requesters.getValue(Screen.Settings.route)),
                                if (petrol) Icons.Outlined.Settings else Icons.Default.Settings, "top_nav_settings", iconOnly = true, circular = true, hazeState = hazeState)
                        }
                    }
                }
            }
        }
    }
}

/** One direct remote step from primary navigation into the current page. */
internal fun Modifier.topNavigationContentEntry(
    contentRequester: FocusRequester,
    onFallback: () -> Unit
): Modifier = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
        val transferred = runCatching { contentRequester.requestFocus() }.getOrDefault(false)
        if (!transferred) onFallback()
        true
    } else false
}

/** The caller owns focus activation; utility buttons keep their explicit click behavior. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun NavigationTab(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tag: String,
    iconOnly: Boolean = false,
    compact: Boolean = false,
    circular: Boolean = false,
    hazeState: HazeState? = null,
    onFocus: (Boolean) -> Unit = {},
    sharedSelection: Boolean = false,
    role: Role = Role.Tab,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // Selection is conveyed by material/focus; keep small labels readable over bright captures.
    val foreground = NuvioTheme.colors.TextPrimary
    val petrol = useKinnoPetrol
    val horizontalInset = if (circular && petrol) 9.dp else if (circular) 2.dp else if (petrol) 0.dp else 3.dp
    val verticalInset = when {
        petrol && circular -> 9.dp
        petrol -> petrolHeaderTabInset(LocalDensity.current.fontScale)
        circular -> 2.dp
        else -> 8.dp
    }
    val fill = NuvioTheme.colors.TextPrimary.copy(alpha = when {
        isSelected && focused -> 0.14f
        isSelected -> 0.10f
        focused -> 0.06f
        else -> 0f
    })
    val focusColor = NuvioTheme.colors.FocusRing
    Box(
        modifier.height(48.dp).widthIn(min = 48.dp)
            .focusProperties { canFocus = true }
            .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
            .testTag(tag)
            .semantics { if (role == Role.Tab) selected = isSelected }
            .clickable(interactionSource = interactionSource, indication = null,
                role = role, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (circular || (!petrol && isSelected && !sharedSelection)) {
            val surface = Modifier.matchParentSize().padding(horizontal = horizontalInset, vertical = verticalInset)
            Box(if (petrol) surface.petrolHeaderSurface()
                else surface.kinnoControlSurface(radius = if (circular) 22.dp else 16.dp, selected = isSelected))
        }
        Box(Modifier.matchParentSize().drawWithCache {
            val inset = Offset(horizontalInset.toPx(), verticalInset.toPx())
            val area = Size(size.width - inset.x * 2, size.height - inset.y * 2)
            val radius = CornerRadius(area.height / 2f)
            onDrawBehind {
                if (petrol && isSelected) drawRoundRect(KinnoPetrol.SecondaryText.copy(alpha = 0.13f), inset, area, radius)
                else if (!isSelected && !circular) drawRoundRect(fill, inset, area, radius)
                if (pressed) drawRoundRect(focusColor.copy(alpha = 0.08f), inset, area, radius)
                if (focused) drawRoundRect(focusColor, inset, area, radius, style = Stroke(1.25.dp.toPx()))
            }
        })
        Row(Modifier.padding(horizontal = if (iconOnly) 13.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, contentDescription = if (iconOnly) label else null,
                modifier = Modifier.size(if (petrol) 13.dp else 18.dp), tint = foreground)
            if (!iconOnly) Text(label, color = foreground, style = headerTabStyle(petrol),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
