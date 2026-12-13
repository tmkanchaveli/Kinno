package com.nuvio.tv.ui.screens.home

import android.view.KeyEvent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.imageLoader
import coil3.memory.MemoryCache
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import java.util.WeakHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal val homeCarouselEasing = CubicBezierEasing(.22f, 1f, .36f, 1f)
internal const val HOME_CAROUSEL_SCALE_MS = 180
internal const val HOME_CAROUSEL_SCROLL_MS = 260

internal class HomeHorizontalRepeatGate {
    private var key = 0
    private var lastAccepted = 0L

    fun consume(code: Int, eventTime: Long, repeatCount: Int): Boolean {
        if (repeatCount > 0 && code == key && eventTime - lastAccepted < 120L) return true
        key = code
        lastAccepted = eventTime
        return false
    }
}

internal data class HomeCarouselWindow(
    val focus: Int?,
    private val viewport: IntRange,
    val count: Int,
    private val warmLeadingCards: Boolean = false,
) {
    val visible = viewport.first.coerceAtLeast(0)..viewport.last.coerceAtMost(count - 1)
    private fun range(before: Int, after: Int): IntRange {
        val index = focus?.takeIf { it in 0 until count } ?: return IntRange.EMPTY
        return (index - before).coerceAtLeast(0)..(index + after).coerceAtMost(count - 1)
    }
    val prefetch = if (warmLeadingCards && focus == null && visible.isEmpty()) {
        0..minOf(1, count - 1)
    } else range(1, 2)
    private val retain = range(3, 4)
    fun keeps(index: Int) = index in visible || index in retain || index in prefetch
}

private class HomeRailState(val list: LazyListState, val extra: Dp, val extraPx: Int, val rowVisible: State<() -> Boolean>) {
    var focused by mutableStateOf<Int?>(null)
    var inWindow by mutableStateOf(false)
    var residual by mutableFloatStateOf(0f)
    var moving by mutableStateOf(false)
    val visible by derivedStateOf {
        if (!inWindow || !rowVisible.value()) return@derivedStateOf IntRange.EMPTY
        val layout = list.layoutInfo
        val items = layout.visibleItemsInfo
        val start = layout.viewportStartOffset + extraPx - residual
        val end = layout.viewportEndOffset - extraPx - residual
        val first = items.firstOrNull { it.offset + it.size > start && it.offset < end }
            ?: return@derivedStateOf IntRange.EMPTY
        val last = items.last { it.offset + it.size > start && it.offset < end }
        first.index..last.index
    }
}

private val LocalHomeRail = staticCompositionLocalOf<HomeRailState?> { null }

@Composable
internal fun homeCarouselIsScrolling(): Boolean = LocalHomeRail.current?.let { it.moving || it.list.isScrollInProgress } == true

@Composable
internal fun homeCarouselPadding(base: PaddingValues): PaddingValues {
    val extra = LocalHomeRail.current?.extra ?: return base
    val direction = LocalLayoutDirection.current
    return remember(base, extra, direction) {
        PaddingValues(start = base.calculateStartPadding(direction) + extra, end = base.calculateEndPadding(direction) + extra,
            top = base.calculateTopPadding(), bottom = base.calculateBottomPadding())
    }
}

// Several rows can legitimately display the same decoded poster. Drop its memory-cache entry only
// after its last Home row lets go. Coil's disk cache stays warm for a subsequent visit.
private val homePosterOwners = WeakHashMap<MemoryCache, MutableMap<MemoryCache.Key, Int>>()
private fun retainPoster(cache: MemoryCache?, key: MemoryCache.Key) {
    if (cache == null) return
    val counts = homePosterOwners.getOrPut(cache) { mutableMapOf() }
    counts[key] = counts.getOrDefault(key, 0) + 1
}
private fun releasePoster(cache: MemoryCache?, key: MemoryCache.Key) {
    val counts = homePosterOwners[cache] ?: return
    val count = counts[key] ?: return
    if (count > 1) counts[key] = count - 1 else {
        counts.remove(key)
        cache?.remove(key)
    }
}

// Focus changes own the duration below. Running Compose's automatic relocation spring in parallel
// would make two scroll operations race and rewind the rail on a quick direction change.
@OptIn(ExperimentalFoundationApi::class)
private object HomeRailRelocation : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeCarouselRail(
    state: LazyListState,
    startPadding: Dp,
    itemCount: Int,
    imageAt: (Int) -> ModernHomePrefetchImage? = { null },
    rowVisible: () -> Boolean = { true },
    warmLeadingCards: Boolean = false,
    content: @Composable (Modifier) -> Unit
) {
    // The strip has one card of overscan on either side during translation. Its extra start/end
    // padding cancels the extra viewport width, preserving the list's real first and last positions.
    val extra = (LocalConfiguration.current.screenWidthDp.dp / 3).coerceAtMost(360.dp)
    val extraPx = with(LocalDensity.current) { extra.roundToPx() }
    val currentRowVisible = rememberUpdatedState(rowVisible)
    val rail = remember(state, extra, extraPx) { HomeRailState(state, extra, extraPx, currentRowVisible) }
    val gate = remember { HomeHorizontalRepeatGate() }
    val currentImageAt by rememberUpdatedState(imageAt)
    val currentCount by rememberUpdatedState(itemCount)
    val currentWarmLeadingCards by rememberUpdatedState(warmLeadingCards)
    val context = LocalContext.current
    val loader = context.imageLoader
    HomePageLaunchedEffect(rail, loader) {
        val held = mutableMapOf<Int, MemoryCache.Key>()
        val jobs = mutableMapOf<Int, Job>()
        var hasAppeared by mutableStateOf(false)
        try {
            // Let visible cards start first and use the same requests for the small window below.
            androidx.compose.runtime.withFrameNanos { }
            snapshotFlow {
                val shown = rail.inWindow && currentRowVisible.value()
                val window = HomeCarouselWindow(
                    rail.focused.takeIf { shown },
                    if (shown) rail.visible else IntRange.EMPTY,
                    currentCount,
                    warmLeadingCards = currentWarmLeadingCards && !hasAppeared && state.firstVisibleItemIndex == 0,
                )
                window to currentImageAt
            }.collect { (window, imageFor) ->
                if (!window.visible.isEmpty()) hasAppeared = true
                jobs.keys.toList().filterNot { it in window.prefetch && it !in window.visible }.forEach { jobs.remove(it)?.cancel() }
                for (index in held.keys.toList()) if (!window.keeps(index)) releasePoster(loader.memoryCache, held.remove(index)!!)
                for (index in (window.visible + window.prefetch).distinct()) {
                    val spec = imageFor(index)
                    val key = spec?.let { MemoryCache.Key(it.memoryCacheKey, it.image.cacheKeyExtras) }
                    if (key != held[index]) {
                        held.remove(index)?.let { releasePoster(loader.memoryCache, it) }
                        jobs.remove(index)?.cancel()
                        if (key != null) {
                            retainPoster(loader.memoryCache, key)
                            held[index] = key
                        }
                    }
                    if (spec != null && index in window.prefetch && index !in window.visible && index !in jobs) {
                        jobs[index] = launch { prefetchModernHomeImage(loader, context, spec) }
                    }
                }
            }
        } finally {
            jobs.values.forEach { it.cancel() }
            held.values.forEach { releasePoster(loader.memoryCache, it) }
        }
    }
    val anchorPx = with(LocalDensity.current) { startPadding.roundToPx() }
    DisposableEffect(rail, LocalPrimaryPageActive.current) {
        onDispose {
            rail.residual = 0f
            rail.moving = false
        }
    }
    HomePageLaunchedEffect(rail, rail.focused, anchorPx) {
        val index = rail.focused
        if (index == null) {
            rail.residual = 0f
            rail.moving = false
            return@HomePageLaunchedEffect
        }
        val layout = state.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (item == null) {
            // Programmatic restores can name a distant item. Let LazyRow materialize it directly.
            rail.residual = 0f
            if (index in 0 until layout.totalItemsCount) state.scrollToItem(index)
        } else {
            // LazyListItemInfo offsets increase from logical start, also in RTL.
            val start = layout.viewportStartOffset + extraPx
            val end = layout.viewportEndOffset - extraPx
            val scroll = modernHomeRowScrollDistance((item.offset - start).toFloat(), item.size.toFloat(),
                (end - start).toFloat(), anchorPx.toFloat(), isRtl = false)
            val distance = state.dispatchRawDelta(scroll)
            // Commit one virtual placement, then move only the strip layer. A second key inherits
            // the remaining translation from the first, so quick reversals have no position jump.
            val from = (rail.residual + distance).coerceIn(-extraPx.toFloat(), extraPx.toFloat())
            rail.residual = from
            if (from != 0f) {
                rail.moving = true
                try {
                    animate(from, 0f, animationSpec = tween(HOME_CAROUSEL_SCROLL_MS, easing = homeCarouselEasing)) { value, _ ->
                        rail.residual = value
                    }
                } finally {
                    rail.moving = false
                }
            }
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val railModifier = Modifier.onGloballyPositioned { rail.inWindow = !it.boundsInWindow().isEmpty }
        .onFocusChanged { if (!it.hasFocus) rail.focused = null }
        .focusGroup()
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            key.action == KeyEvent.ACTION_DOWN && (key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) && gate.consume(key.keyCode, key.eventTime, key.repeatCount)
        }
        .drawWithContent {
            val overflow = 48.dp.toPx()
            clipRect(top = -overflow, bottom = size.height + overflow) { this@drawWithContent.drawContent() }
        }
        .layout { measurable, constraints ->
            val child = measurable.measure(constraints.copy(minWidth = constraints.minWidth + 2 * extraPx,
                maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * extraPx else constraints.maxWidth))
            layout((child.width - 2 * extraPx).coerceAtLeast(0), child.height) {
                child.placeWithLayer(-extraPx, 0) { translationX = if (rtl) -rail.residual else rail.residual }
            }
        }
    CompositionLocalProvider(LocalHomeRail provides rail, LocalBringIntoViewSpec provides HomeRailRelocation) {
        content(railModifier)
    }
}

@Composable
internal fun HomeCarouselCard(index: Int, content: @Composable (Modifier, Boolean) -> Unit) {
    val rail = LocalHomeRail.current
    if (rail == null) {
        content(Modifier, true)
        return
    }
    var focused by remember(rail, index) { mutableStateOf(false) }
    val focusProgress = animateFloatAsState(if (focused) 1f else 0f,
        tween(HOME_CAROUSEL_SCALE_MS, easing = homeCarouselEasing), label = "homePosterScale")
    val origin = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else 0f
    val visible by remember(rail, index) { derivedStateOf { index in rail.visible } }
    val modifier = Modifier.onFocusChanged {
        focused = it.hasFocus
        // A child loses focus before its neighbor gains it. Only the rail focus group can
        // distinguish that handoff from actually leaving the row and releasing its posters.
        if (it.hasFocus) rail.focused = index
    }.graphicsLayer {
        transformOrigin = TransformOrigin(origin, .5f)
        // Scaling is anchored at the leading edge, so the entire growth consumes the
        // trailing gutter. Keep room for the focus stroke even on a wide backdrop.
        val growth = minOf(0.07f, 6.dp.toPx() / size.width.coerceAtLeast(1f))
        scaleX = 1f + focusProgress.value * growth
        scaleY = scaleX
    }
    content(modifier, LocalPrimaryPageActive.current && (visible || (focused && rail.inWindow && rail.rowVisible.value())))
}
