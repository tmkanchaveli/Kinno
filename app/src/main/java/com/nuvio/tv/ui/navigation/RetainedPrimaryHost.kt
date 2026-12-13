package com.nuvio.tv.ui.navigation

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded

/** Page-owned effects must stop while a visited primary page is retained but hidden. */
val LocalPrimaryPageActive = compositionLocalOf { true }

/**
 * Keeps visited primary compositions plus at most one idle-precomposed Live page.
 * An unvisited preload is measured on first navigation. Previously visited pages retain
 * their offscreen layers while input and page-owned effects are suspended.
 * The live Home entry remains the ViewModel/saved-state anchor used by existing destinations.
 * Do not use NavBackStackEntry.LocalOwnersProvider here: NavHost already owns its holder.
 */
@Composable
internal fun RetainedPrimaryHost(
    anchor: NavBackStackEntry,
    currentEntry: NavBackStackEntry?,
    routes: Set<String>,
    modifier: Modifier = Modifier,
    preloadRoute: String? = null,
    preloadRequest: PrimaryPagePreloadRequest? = null,
    content: @Composable (String) -> Unit,
) {
    val parentLifecycle = LocalLifecycleOwner.current.lifecycle
    val parentState by parentLifecycle.currentStateFlow.collectAsState()
    val selectedState = currentEntry?.let { it.lifecycle.currentStateFlow.collectAsState().value }
    val activeRoute = currentEntry?.destination?.route?.takeIf { it in routes }
    val fallbackInput = remember { PrimaryPreloadInput() }
    val preloadInput = LocalPrimaryPreloadInput.current ?: fallbackInput
    val validPreload = preloadRequest?.takeIf { it.route == preloadRoute && it.route in routes && it.isCurrent() }
    key(anchor.id) {
        val saveable = rememberSaveableStateHolder()
        var visited by rememberSaveable { mutableStateOf(emptyList<String>()) }
        // Include the destination in this frame. Publishing the small visited set afterwards
        // avoids an empty first frame without eagerly composing unvisited destinations.
        val visitedPages = (visited + listOfNotNull(activeRoute)).distinct().filter { it in routes }
        val pages = (visitedPages + listOfNotNull(validPreload?.route)).distinct()
        SideEffect {
            (visited - visitedPages.toSet()).forEach(saveable::removeState)
            if (visited != visitedPages) visited = visitedPages
        }
        // Restored entries can reuse an ID with a new owner object. Rebind all owner locals;
        // the separate saveable holder still restores state for that ID/session.
        key(PrimaryOwnerIdentity(anchor)) {
            Layout(modifier = modifier.fillMaxSize(), content = {
                pages.forEach { route ->
                    key(route) {
                        // Keep a visited page’s state through later guide updates. An unvisited
                        // preload can still be replaced when its snapshot changes.
                        var visibleIdentity by remember { mutableStateOf<Any?>(null) }
                        val unpreparedIdentity = remember { Any() }
                        val contentIdentity = visibleIdentity ?: validPreload?.takeIf { it.route == route }?.key
                            ?: unpreparedIdentity
                        SideEffect { if (route == activeRoute && visibleIdentity == null) visibleIdentity = contentIdentity }
                        RetainedPrimaryPage(
                            route = route, active = route == activeRoute,
                            anchor = anchor, selectedLifecycle = currentEntry?.lifecycle,
                            parentLifecycle = parentLifecycle,
                            modifier = Modifier.layoutId(route),
                        ) {
                            if (route == preloadRoute) {
                                // Keep one state registry through precomposition and first navigation.
                                saveable.SaveableStateProvider(route) {
                                    key(PrimaryPreparationIdentity(route, contentIdentity)) {
                                        PreparedPrimaryContent(
                                            active = route == activeRoute,
                                            prepare = activeRoute == Screen.Home.route && route !in visitedPages &&
                                                parentState == Lifecycle.State.RESUMED && selectedState == Lifecycle.State.RESUMED,
                                            request = validPreload, input = preloadInput,
                                            preparationAllowed = {
                                                parentLifecycle.currentState == Lifecycle.State.RESUMED &&
                                                    currentEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED
                                            },
                                        ) { content(route) }
                                    }
                                }
                            } else saveable.SaveableStateProvider(route) { content(route) }
                        }
                    }
                }
            }) { measurables, constraints ->
                // Previously visited pages stay placed in transparent layers. Compose
                // releases every coordinator layer on unplacement; retaining only their
                // composition therefore rebuilt native drawing resources on each switch.
                val placed = measurables.filter { it.layoutId in visitedPages }
                    .map { it.layoutId to it.measure(constraints) }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placed.forEach { (route, page) ->
                        // Alpha alone does not exclude pointer hit testing. Park hidden
                        // bounds outside the viewport while retaining their placed layers.
                        page.placeRelative(if (route == activeRoute) 0
                            else -constraints.maxWidth * 2, 0)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RetainedPrimaryPage(
    route: String,
    active: Boolean,
    anchor: NavBackStackEntry,
    selectedLifecycle: Lifecycle?,
    parentLifecycle: Lifecycle,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val owner = remember(anchor, route) { PrimaryPageLifecycleOwner() }
    val hiddenEntryRequester = remember { FocusRequester() }
    val entryRequester = LocalContentFocusRequester.current
    val chromeFocused = LocalSidebarExpanded.current
    val focusManager = LocalFocusManager.current
    var ownsFocus by remember { mutableStateOf(false) }
    DisposableEffect(owner, parentLifecycle, selectedLifecycle, active) {
        fun update() {
            val parent = parentLifecycle.currentState
            // A saved destination entry may be destroyed before currentEntry is rebound.
            // That ends its visible activation, not this retained page's owner lifetime.
            val selected = selectedLifecycle?.currentState
                ?.takeIf { it.isAtLeast(Lifecycle.State.CREATED) } ?: Lifecycle.State.CREATED
            owner.registry.currentState = when {
                parent == Lifecycle.State.DESTROYED -> Lifecycle.State.DESTROYED
                !active -> Lifecycle.State.CREATED
                else -> minOf(parent.coerceAtLeast(Lifecycle.State.CREATED), selected)
            }
        }
        val observer = LifecycleEventObserver { _, _ -> update() }
        parentLifecycle.addObserver(observer)
        selectedLifecycle?.addObserver(observer)
        update()
        onDispose {
            parentLifecycle.removeObserver(observer)
            selectedLifecycle?.removeObserver(observer)
        }
    }
    DisposableEffect(owner) { onDispose { owner.registry.currentState = Lifecycle.State.DESTROYED } }
    SideEffect { if (!active && ownsFocus) focusManager.clearFocus(force = true) }
    CompositionLocalProvider(
        LocalPrimaryPageActive provides active,
        LocalLifecycleOwner provides owner,
        LocalViewModelStoreOwner provides anchor,
        LocalSavedStateRegistryOwner provides anchor,
        LocalContentFocusRequester provides if (active) entryRequester else hiddenEntryRequester,
        LocalSidebarExpanded provides (!active || chromeFocused),
    ) {
        Box(modifier.fillMaxSize()
            .graphicsLayer { alpha = if (active) 1f else 0f }
            .drawWithContent { if (active) drawContent() }
            .then(if (active) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() })
            .onPreviewKeyEvent { !active }
            .onFocusChanged { ownsFocus = it.hasFocus }
            .focusProperties { onEnter = { if (!active) cancelFocusChange() } }
            .focusGroup(), propagateMinConstraints = true) {
            content()
        }
    }
}

private class PrimaryPageLifecycleOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
    override val lifecycle: Lifecycle get() = registry
}

/** A restored entry can carry the same saved ID while being a different live owner. */
private class PrimaryOwnerIdentity(private val owner: NavBackStackEntry) {
    override fun equals(other: Any?): Boolean = other is PrimaryOwnerIdentity && other.owner === owner
    // Identity equality still rebinds replaced owners; the positional saveable namespace
    // must remain stable when Navigation recreates the same saved entry ID.
    override fun hashCode(): Int = owner.id.hashCode()
}

/** One slot per route registry: reset runtime content without changing saved field positions. */
private class PrimaryPreparationIdentity(private val route: String, private val identity: Any) {
    override fun equals(other: Any?): Boolean = other is PrimaryPreparationIdentity &&
        other.route == route && other.identity == identity
    override fun hashCode(): Int = route.hashCode()
}
