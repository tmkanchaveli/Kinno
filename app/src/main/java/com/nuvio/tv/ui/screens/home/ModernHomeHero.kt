package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive

import androidx.compose.animation.core.LinearOutSlowInEasing

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.useKinnoPetrol

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import com.nuvio.tv.ui.screens.home.HomePageLaunchedEffect as LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.BitmapImage
import coil3.compose.asPainter
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.ui.util.LocalRecompositionHighlighterEnabled
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.recompositionHighlighter
import coil3.request.transitionFactory
import com.nuvio.tv.R
import kotlin.math.roundToInt
import com.nuvio.tv.ui.components.ImdbRatingSourceLabel
import com.nuvio.tv.ui.components.TrailerPlayer
import com.nuvio.tv.ui.components.AutoScrollingText
import androidx.compose.ui.res.stringResource

private data class ModernHeroSecondaryMeta(
    val highlightText: String?,
    val ageRating: String?,
    val status: String?,
    val details: List<String>
)

/** Keep long titles readable above the same fixed shelf. The synopsis belongs to the intro. */
@Composable
internal fun CompactHeroTitleBlock(previewProvider: () -> HeroPreview?, modifier: Modifier = Modifier) {
    val preview = previewProvider() ?: return
    Box(modifier = modifier, contentAlignment = Alignment.BottomStart) {
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
            val titleStyle = when {
                LocalDensity.current.fontScale > 1.2f -> MaterialTheme.typography.headlineSmall.copy(lineHeight = 24.sp)
                useKinnoPetrol -> MaterialTheme.typography.headlineLarge.copy(
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.45).sp)
                else -> MaterialTheme.typography.headlineSmall
            }
            Text(preview.title, style = titleStyle,
                color = NuvioTheme.colors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val metadata = listOfNotNull(
                preview.contentTypeText?.takeIf { it.isNotBlank() },
                preview.yearText?.takeIf { it.isNotBlank() },
                preview.runtimeText?.takeIf { it.isNotBlank() },
            ).joinToString(" • ")
            if (metadata.isNotBlank()) Text(metadata, style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ModernHeroScene(
    state: () -> ModernHeroSceneState,
    isFullScreen: () -> Boolean,
    bgColor: Color,
    modifier: Modifier,
    shelfArtworkModifier: Modifier,
    requestWidthPx: Int,
    requestHeightPx: Int,
    rowsTop: () -> Dp,
    onTrailerEnded: (String) -> Unit,
    onFirstFrameRendered: (String) -> Unit,
    onArtworkShown: (ImageRequest?) -> Unit,
    onTrailerDisposed: (String) -> Unit,
) {
    val isTrailerPlayingFullScreen = { state().fullScreenBackdrop && state().trailerFirstFrameRendered }
    ModernHeroMediaLayer(
        state = state,
        onArtworkShown = onArtworkShown,
        onTrailerDisposed = onTrailerDisposed,
        onTrailerEnded = onTrailerEnded,
        onFirstFrameRendered = onFirstFrameRendered,
        stillModifier = shelfArtworkModifier,
        trailerModifier = modifier.clipHeroMediaToGround(rowsTop, isTrailerPlayingFullScreen, bgColor),
        requestWidthPx = requestWidthPx,
        requestHeightPx = requestHeightPx,
        trailerShade = {
            if (!isFullScreen()) ModernHeroGradientLayer(
                bgColor = bgColor,
                isFullScreen = isFullScreen,
                petrolTitleShade = useKinnoPetrol,
                rowsTop = rowsTop,
                modifier = Modifier.fillMaxSize(),
            )
        },
    )
}

// A fractional ground edge still blends the original media and both gradients.
private fun Float.isWholePixel(): Boolean = this == toInt().toFloat()

/** Discard only pixels already covered by the matching opaque ground, without resizing media. */
internal fun Modifier.clipHeroMediaToGround(
    rowsTop: () -> Dp,
    isTrailerPlayingFullScreen: () -> Boolean,
    bgColor: Color,
): Modifier = drawWithContent {
    if (bgColor.alpha != 1f || isTrailerPlayingFullScreen()) {
        drawContent()
    } else {
        val groundStart = (rowsTop().toPx().coerceIn(0f, size.height) - 2f).coerceAtLeast(0f)
        if (groundStart.isWholePixel()) {
            clipRect(bottom = groundStart) { this@drawWithContent.drawContent() }
        } else drawContent()
    }
}

@Composable
internal fun ModernHeroMediaLayer(
    state: () -> ModernHeroSceneState,
    onArtworkShown: (ImageRequest?) -> Unit,
    onTrailerDisposed: (String) -> Unit,
    onTrailerEnded: (String) -> Unit,
    onFirstFrameRendered: (String) -> Unit,
    stillModifier: Modifier,
    trailerModifier: Modifier,
    requestWidthPx: Int,
    requestHeightPx: Int,
    trailerShade: @Composable () -> Unit,
) {
    val shouldPlay by remember(state) { derivedStateOf { state().shouldPlayTrailer } }
    val trailerRendered by remember(state) { derivedStateOf { state().trailerFirstFrameRendered } }
    val transitionProgressState = animateFloatAsState(
        targetValue = if (shouldPlay && trailerRendered) 1f else 0f,
        animationSpec = if (LocalPrimaryPageActive.current) tween(durationMillis = 480) else snap(),
        label = "heroBackdropTrailerCrossfadeProgress"
    )
    val localContext = LocalContext.current

    val sources by remember(state) { derivedStateOf { state().stillSources() } }
    val quality = remember(localContext, requestWidthPx, requestHeightPx) {
        homeHeroArtworkQuality(localContext, requestWidthPx, requestHeightPx)
    }
    val requests = remember(localContext, sources, quality) { homeHeroRequests(localContext, sources, quality) }
    Box(stillModifier.graphicsLayer {
        alpha = if (shouldPlay && state().fullScreenBackdrop && transitionProgressState.value >= 1f) 0f else 1f
    }) {
        val handoff = LocalHomeDetailArtwork.current
        SettledHomeArtwork(requests?.preferred, Modifier.fillMaxSize(), requests?.provider,
            fallbacks = requests?.fallbacks.orEmpty(), allowFetch = state().artworkFetchAllowed,
            focusKey = LocalHomeFocusedArtwork.current?.item?.key ?: when (val target = state().actionTarget) {
                is ModernPayload.ContinueWatching -> continueWatchingItemKey(target.item)
                else -> target ?: sources.firstOrNull()
            },
            onPresented = { model, still ->
                val scene = state()
                handoff?.shown(scene.actionTarget.takeIf { scene.heroBackdrop == model?.data }, still)
            },
            onShown = onArtworkShown)
        HomeShelfArtworkShade(Modifier.fillMaxSize())
    }
    if (shouldPlay) {
        val scene = state()
        val playbackKey = scene.trailerPlaybackKey ?: scene.trailerUrl
        if (playbackKey != null) key(playbackKey) {
            DisposableEffect(playbackKey) { onDispose { onTrailerDisposed(playbackKey) } }
            Box(trailerModifier.graphicsLayer { alpha = transitionProgressState.value }) {
                TrailerPlayer(
                    trailerUrl = scene.trailerUrl,
                    trailerAudioUrl = scene.trailerAudioUrl,
                    isPlaying = true,
                    onEnded = { onTrailerEnded(playbackKey) },
                    onError = { onTrailerEnded(playbackKey) },
                    onFirstFrameRendered = { onFirstFrameRendered(playbackKey) },
                    muted = scene.trailerMuted,
                    cropToFill = true,
                    overscanZoom = MODERN_TRAILER_OVERSCAN_ZOOM,
                    modifier = Modifier.fillMaxSize(),
                )
                trailerShade()
            }
        }
    }
}

internal data class HomeArtworkRequest(
    val preferred: ImageRequest, val provider: ImageRequest?, val fallbacks: List<ImageRequest>,
)

/** Only a stable selection may load a hero. Decoding, the slow-load timer and the reveal share cancellation. */
@Composable
internal fun SettledHomeArtwork(
    model: ImageRequest?,
    modifier: Modifier,
    providerModel: ImageRequest? = null,
    alternateModel: ImageRequest? = null,
    fallbacks: List<ImageRequest> = emptyList(),
    allowFetch: Boolean = true,
    focusKey: Any? = (providerModel ?: model)?.data,
    modernFraming: Boolean = true,
    publishHeroUrl: Boolean = true,
    onPresented: (ImageRequest?, HomeDetailStill?) -> Unit = { _, _ -> },
    onShown: (ImageRequest?) -> Unit = {},
) {
    val latestOnShown by rememberUpdatedState(onShown)
    val presented by rememberUpdatedState(onPresented)
    val context = LocalContext.current
    val buffers = remember { HomeBackdropBuffers() }
    val request = remember(model, providerModel, alternateModel, fallbacks) {
        model?.let { HomeArtworkRequest(it, providerModel, listOfNotNull(alternateModel) + fallbacks) }
    }
    val latestRequest by rememberUpdatedState(request)
    val pageActive = LocalPrimaryPageActive.current
    val active = allowFetch && pageActive
    var visited by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(pageActive, allowFetch) {
        if (active || !visited) return@LaunchedEffect
        val hasPicture = if (pageActive) buffers.settleVisible() else buffers.settleHidden()
        if (!hasPicture) {
            if (publishHeroUrl) HeroBackdropState.clearDisplayedArtwork()
            presented(null, null)
            latestOnShown(null)
        }
    }
    LaunchedEffect(focusKey, active) {
        if (!active) return@LaunchedEffect
        if (visited) coroutineScope {
            // If a third card interrupts a dissolve, free its future decode slot within the focus dwell.
            launch { buffers.makeRoomFor(latestRequest) }
            delay(HOME_BACKDROP_DWELL_MS)
        }
        visited = true
        fun clear() {
            if (publishHeroUrl) HeroBackdropState.clearDisplayedArtwork()
            presented(null, null)
            latestOnShown(null)
        }
        coroutineScope {
            // Changing metadata within a focus visit can replace a pending request. It must not reset
            // either the completed focus dwell or the slow-load deadline.
            var slow: Job? = null
            snapshotFlow { latestRequest }.collectLatest { loading ->
                val logical = loading?.provider ?: loading?.preferred
                suspend fun show(frame: HomeArtworkFrame, still: HomeDetailStill) {
                    slow?.cancelAndJoin()
                    slow = null
                    buffers.show(frame) {
                        presented(logical, still)
                        latestOnShown(logical)
                        if (publishHeroUrl) (frame.source as? String)?.let(HeroBackdropState::update)
                    }
                }
                val resident = buffers.slots.firstNotNullOfOrNull { slot ->
                    slot.frame?.takeIf { loading != null && it.request == loading }
                }
                if (resident != null) {
                    show(resident, HomeDetailStill(resident.painter, resident.bitmap))
                    return@collectLatest
                }
                if (slow == null) slow = launch {
                    delay(HOME_BACKDROP_SLOW_MS)
                    buffers.fadeToGround()
                    clear()
                }
                if (loading == null || logical == null) return@collectLatest
                buffers.makeRoomFor(loading)
                val attempts = (listOfNotNull(loading.preferred, loading.provider) + loading.fallbacks).distinct()
                for (attempt in attempts) {
                    val result = decodeHomeBackdrop(context.imageLoader, attempt) ?: continue
                    currentCoroutineContext().ensureActive()
                    val image = result.image as? BitmapImage ?: continue
                    val source = if (attempt == loading.preferred || attempt == loading.provider) logical.data else attempt.data
                    val still = HomeDetailStill(image.asPainter(context), image.bitmap)
                    show(HomeArtworkFrame(source, still.painter, logical.data, loading, image.bitmap), still)
                    break
                }
            }
        }
    }
    DrawHomeBackdrop(buffers, modifier, modernFraming)

}

internal data class HomeArtworkFrame(
    val source: Any?, val painter: Painter, val target: Any? = source,
    val request: HomeArtworkRequest? = null, val bitmap: Bitmap? = null,
)

@Composable
internal fun HomeStillTransition(frame: HomeArtworkFrame, modifier: Modifier) {
    val buffers = remember { HomeBackdropBuffers() }
    LaunchedEffect(frame) { buffers.show(frame) {} }
    DrawHomeBackdrop(buffers, modifier)
}

/** Same artwork from header to bottom. The shelf shade never reaches opaque ground. */
@Composable
internal fun HomeShelfArtworkShade(modifier: Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier.drawWithCache {
        // Rasterize both gradual shades once into 36 KiB. Art changes use one filtered texture draw.
        val bitmap = Bitmap.createBitmap(128, 72, Bitmap.Config.ARGB_8888)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val canvas = Canvas(bitmap)
        val paint = Paint()
        paint.shader = LinearGradient(if (rtl) w else 0f, 0f, if (rtl) 0f else w, 0f,
            intArrayOf(0xDE0B0C0F.toInt(), 0xD80B0C0F.toInt(), 0xCF0B0C0F.toInt(), 0xAB0B0C0F.toInt(),
                0xA80B0C0F.toInt(), 0x290B0C0F, 0x000B0C0F, 0x000B0C0F),
            floatArrayOf(0f, .16f, .25f, .38f, .42f, .57f, .73f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = LinearGradient(0f, 0f, 0f, h,
            intArrayOf(0x1A0B0C0F, 0x000B0C0F, 0x3D0B0C0F, 0xA00B0C0F.toInt(), 0xBB0B0C0F.toInt()),
            floatArrayOf(0f, .34f, .49f, .75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        val mask = bitmap.asImageBitmap()
        val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
        onDrawBehind { drawImage(mask, dstSize = target) }
    })
}

@Composable
internal fun ModernHeroGradientLayer(
    bgColor: Color,
    isFullScreen: () -> Boolean,
    rowsTop: () -> Dp,
    isTrailerPlayingFullScreen: () -> Boolean = { false },
    modifier: Modifier,
    petrolTitleShade: Boolean = false,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier = modifier
            .graphicsLayer {
                // This mask has only fully visible/hidden states; an offscreen
                // texture can leave a fractional-boundary seam over the media.
                compositingStrategy = CompositingStrategy.Auto
                alpha = if (isTrailerPlayingFullScreen()) 0f else 1f
            }
            .drawWithCache {
                val fullScreen = isFullScreen()
                val horizontalFadeEndX = size.width * when {
                    petrolTitleShade -> if (fullScreen) 0.68f else 0.40f
                    fullScreen -> 0.65f
                    else -> 0.45f
                }
                val colorStops = if (petrolTitleShade) {
                    // Keep neutral contrast behind long titles; leave the far side of the art clear.
                    val shade = KinnoPetrol.TitleShade
                    arrayOf(
                        0f to if (fullScreen) shade else bgColor,
                        0.35f to shade.copy(alpha = 0.92f),
                        0.60f to shade.copy(alpha = 0.76f),
                        0.85f to shade.copy(alpha = 0.25f),
                        1f to shade.copy(alpha = 0f)
                    )
                } else if (fullScreen) {
                    arrayOf(
                        0.0f to bgColor,
                        0.22f to bgColor.copy(alpha = 0.90f),
                        0.46f to bgColor.copy(alpha = 0.80f),
                        0.76f to bgColor.copy(alpha = 0.42f),
                        1.0f to Color.Transparent
                    )
                } else {
                    arrayOf(
                        0.0f to bgColor,
                        0.22f to bgColor.copy(alpha = 0.86f),
                        0.46f to bgColor.copy(alpha = 0.56f),
                        0.76f to bgColor.copy(alpha = 0.16f),
                        1.0f to Color.Transparent
                    )
                }
                val horizontalGradient = if (isRtl) {
                    Brush.horizontalGradient(
                        colorStops = colorStops,
                        startX = size.width,
                        endX = size.width - horizontalFadeEndX
                    )
                } else {
                    Brush.horizontalGradient(
                        colorStops = colorStops,
                        startX = 0f,
                        endX = horizontalFadeEndX
                    )
                }

                // The poster viewport starts before this media layer ends, and moves upward
                // when the hero compacts. Finish the fade at that boundary so the row's clip
                // never cuts directly into bright artwork. Apply this to both backdrop
                // widths; the full-screen trailer still hides this whole gradient layer.
                val bottomFadeEndY = rowsTop().toPx().coerceIn(0f, size.height)
                val opaqueGroundStartY = (bottomFadeEndY - 2f).coerceAtLeast(0f)
                val canCullCoveredPixels = bgColor.alpha == 1f && opaqueGroundStartY.isWholePixel()
                val bottomStripStartY =
                    (bottomFadeEndY - (bottomFadeEndY * 0.5f).coerceIn(72.dp.toPx(), 120.dp.toPx())).coerceAtLeast(0f)
                val verticalGradient = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.25f to bgColor.copy(alpha = 0.12f),
                        0.55f to bgColor.copy(alpha = 0.48f),
                        0.82f to bgColor.copy(alpha = 0.84f),
                        1.0f to bgColor
                    ),
                    startY = bottomStripStartY,
                    endY = opaqueGroundStartY.coerceAtLeast(bottomStripStartY + 1f)
                )

                onDrawBehind {
                    // 1. Horizontal fade (reversed in RTL)
                    val rectLeft = if (isRtl) size.width - horizontalFadeEndX else 0f
                    drawRect(
                        brush = horizontalGradient,
                        topLeft = Offset(rectLeft, 0f),
                        size = Size(horizontalFadeEndX, if (canCullCoveredPixels) opaqueGroundStartY else size.height)
                    )
                    
                    // Outside this strip the shader was transparent or fully covered
                    // by the opaque ground. Keep the same shader coordinates and crop.
                    if (!canCullCoveredPixels) {
                        // Translucent or fractional edges need the original shader
                        // coverage underneath the final ground fill.
                        drawRect(brush = verticalGradient, size = size)
                    } else if (opaqueGroundStartY > bottomStripStartY) {
                        drawRect(
                            brush = verticalGradient,
                            topLeft = Offset(0f, bottomStripStartY),
                            size = Size(size.width, bottomFadeEndY - bottomStripStartY)
                        )
                    }
                    // Overlap the shader's last pixels with an opaque ground.
                    // Fractional dp endpoints must never expose one bright media
                    // scanline before the content viewport starts.
                    drawRect(
                        color = bgColor,
                        topLeft = Offset(0f, opaqueGroundStartY),
                        size = Size(size.width, size.height - opaqueGroundStartY)
                    )
                }
            }
    )
}

@Composable
internal fun HeroTitleBlock(
    previewProvider: () -> HeroPreview?,
    enrichmentActive: () -> Boolean = { false },
    portraitMode: Boolean,
    showImdbRatings: Boolean,
    mdbListShowOnHero: Boolean = false,
    mdbListRatingOrder: List<String> = com.nuvio.tv.domain.model.MDBListSettings.DEFAULT_RATING_ORDER,
    trailerPlaying: () -> Boolean = { false },
    descriptionAutoScrollEnabled: Boolean = false,
    collapseProgress: Float = 0f,
    plainTitle: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    // The providers read hero state that is rewritten on every focus move, often with an equal
    // value. Deriving the pair recomposes this block only when what it shows actually changes.
    val latestPreviewProvider = rememberUpdatedState(previewProvider)
    val latestEnrichmentActive = rememberUpdatedState(enrichmentActive)
    val displayInputs by remember {
        derivedStateOf { latestPreviewProvider.value() to latestEnrichmentActive.value() }
    }
    val currentPreview = displayInputs.first
    val isEnriching = displayInputs.second
    
    var stablePreview by remember { mutableStateOf<HeroPreview?>(null) }

    LaunchedEffect(Unit) {
        snapshotFlow { Pair(latestPreviewProvider.value(), latestEnrichmentActive.value()) }.collect { (p, e) ->
            if (!e && p != null) {
                if (stablePreview != p) stablePreview = p
            } else if (e) {
                if (stablePreview != null) stablePreview = null
            }
        }
    }

    val displayPreview = if (!isEnriching && currentPreview != null) currentPreview else stablePreview
    if (displayPreview == null) return
    
    Box(
        modifier = modifier,
        contentAlignment = Alignment.BottomStart
    ) {
        if (useKinnoPetrol && plainTitle && actions != null) {
            PetrolHomeHeroIntro(displayPreview, showImdbRatings, mdbListShowOnHero,
                mdbListRatingOrder, trailerPlaying, descriptionAutoScrollEnabled, actions)
        } else HeroTitleContent(
            previewProvider = { displayPreview },
            portraitMode = portraitMode,
            showImdbRatings = showImdbRatings,
            mdbListShowOnHero = mdbListShowOnHero,
            mdbListRatingOrder = mdbListRatingOrder,
            trailerPlaying = trailerPlaying,
            descriptionAutoScrollEnabled = descriptionAutoScrollEnabled,
            collapseProgress = collapseProgress,
            plainTitle = plainTitle,
            actions = actions
        )
    }
}

@Composable
private fun HeroTitleContent(
    previewProvider: () -> HeroPreview?,
    portraitMode: Boolean,
    showImdbRatings: Boolean,
    mdbListShowOnHero: Boolean = false,
    mdbListRatingOrder: List<String> = com.nuvio.tv.domain.model.MDBListSettings.DEFAULT_RATING_ORDER,
    trailerPlaying: () -> Boolean = { false },
    descriptionAutoScrollEnabled: Boolean = false,
    collapseProgress: Float = 0f,
    plainTitle: Boolean = false,
    actions: (@Composable () -> Unit)? = null
) {
    val preview = previewProvider() ?: return
    val highlighterEnabled = LocalRecompositionHighlighterEnabled.current
    val compact = collapseProgress > 0f
    val descriptionMaxLines = 2
    val descriptionScale = if (portraitMode) 0.90f else 1f
    val titleScale = if (portraitMode && !plainTitle) 0.92f else 1f
    val metaScale = 1f
    val titleSpacing = NuvioTheme.spacing.sm * titleScale
    val metaSpacing = NuvioTheme.spacing.sm * metaScale
    val imdbMetaSpacing = NuvioTheme.spacing.xs * metaScale
    val context = LocalContext.current
    val density = LocalDensity.current
    val headlineLarge = if (plainTitle) MaterialTheme.typography.headlineLarge.copy(
        fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold
    ) else MaterialTheme.typography.headlineLarge
    val labelMedium = MaterialTheme.typography.labelMedium
    val bodyMedium = MaterialTheme.typography.bodyMedium
    val logoMaxWidthPx = remember(density) { with(density) { 196.dp.roundToPx() } }
    val logoHeightPx = remember(density) { with(density) { 72.dp.roundToPx() } }

    val logoModel = remember(context, preview.logo, logoMaxWidthPx, logoHeightPx) {
        preview.logo?.let {
            ImageRequest.Builder(context)
                .data(it)
                .crossfade(true)
                .size(width = logoMaxWidthPx, height = logoHeightPx)
                .build()
        }
    }
    // Same idea as in HeroTitleBlock: only a flip of the result should recompose this content.
    val latestTrailerPlaying = rememberUpdatedState(trailerPlaying)
    val trailerPlayingValue by remember { derivedStateOf { latestTrailerPlaying.value() } }
    val metaAlpha by animateFloatAsState(
        targetValue = if (trailerPlayingValue) 0f else 1f,
        animationSpec = if (LocalPrimaryPageActive.current) tween(durationMillis = 480) else snap(),
        label = "heroMetaFade"
    )
    val scaledTitleStyle = remember(headlineLarge, titleScale) {
        headlineLarge.copy(
            fontSize = headlineLarge.fontSize * titleScale,
            lineHeight = headlineLarge.lineHeight * titleScale
        )
    }
    val scaledDescriptionStyle = remember(bodyMedium, descriptionScale) {
        bodyMedium.copy(
            fontSize = bodyMedium.fontSize * descriptionScale,
            lineHeight = bodyMedium.lineHeight * descriptionScale
        )
    }

    Column(
        modifier = if (highlighterEnabled) Modifier.recompositionHighlighter() else Modifier,
        verticalArrangement = Arrangement.spacedBy(titleSpacing)
    ) {
        var logoLoadFailed by remember(preview.logo) { mutableStateOf(false) }
        val showLogo = !plainTitle && !preview.logo.isNullOrBlank() && !logoLoadFailed
        if (showLogo) {
            AsyncImage(
                model = logoModel,
                contentDescription = preview.title,
                onError = { logoLoadFailed = true },
                modifier = Modifier
                    .height(72.dp * (1f - 0.25f * collapseProgress))
                    .widthIn(min = 100.dp, max = 196.dp)
                    .fillMaxWidth(),
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart
            )
        } else if (preview.title.isNotBlank()) {
            Text(
                text = preview.title,
                style = scaledTitleStyle,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = if (compact || (plainTitle && actions != null)) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        val strStatusEnded = stringResource(if (preview.isSeries) R.string.series_status_ended else R.string.movie_status_ended)
        val strStatusContinuing = stringResource(if (preview.isSeries) R.string.series_status_continuing else R.string.movie_status_continuing)
        val strStatusCurrent = stringResource(if (preview.isSeries) R.string.series_status_current else R.string.movie_status_current)
        val strStatusCancelled = stringResource(if (preview.isSeries) R.string.series_status_cancelled else R.string.movie_status_cancelled)
        val strStatusReleased = stringResource(if (preview.isSeries) R.string.series_status_released else R.string.movie_status_released)
        val strStatusPlanned = stringResource(if (preview.isSeries) R.string.series_status_planned else R.string.movie_status_planned)
        val strStatusRumored = stringResource(if (preview.isSeries) R.string.series_status_rumored else R.string.movie_status_rumored)
        val strStatusInProduction = stringResource(if (preview.isSeries) R.string.series_status_in_production else R.string.movie_status_in_production)
        val strStatusPostProduction = stringResource(if (preview.isSeries) R.string.series_status_post_production else R.string.movie_status_post_production)
        val secondaryMeta = remember(
            preview.secondaryHighlightText,
            preview.ageRatingText,
            preview.statusText,
            preview.languageText
        ) {
            ModernHeroSecondaryMeta(
                highlightText = preview.secondaryHighlightText?.trim()?.takeIf { it.isNotBlank() },
                ageRating = preview.ageRatingText?.trim()?.takeIf { it.isNotBlank() },
                status = when (preview.statusText?.trim()?.lowercase()) {
                    "ended" -> strStatusEnded.uppercase()
                    "continuing", "returning series" -> strStatusContinuing.uppercase()
                    "current" -> strStatusCurrent.uppercase()
                    "cancelled", "canceled" -> strStatusCancelled.uppercase()
                    "released" -> strStatusReleased.uppercase()
                    "planned" -> strStatusPlanned.uppercase()
                    "rumored" -> strStatusRumored.uppercase()
                    "in production" -> strStatusInProduction.uppercase()
                    "post production" -> strStatusPostProduction.uppercase()
                    else -> preview.statusText?.trim()?.takeIf { it.isNotBlank() }?.uppercase()
                },
                details = buildList {
                    preview.languageText?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
                }
            )
        }

        // Continue Watching status belongs beside its episode code, not on a competing second line.
        val continueWatchingStatus = secondaryMeta.highlightText
        val ageRatingBadge = secondaryMeta.ageRating
        val statusBadge = secondaryMeta.status
        val secondaryDetails = secondaryMeta.details
        val hasSecondaryBadge = ageRatingBadge != null || statusBadge != null
        val hasImdbRatingForLayout = !preview.imdbText.isNullOrBlank()
        val hasMdbListRatings = mdbListShowOnHero && preview.mdbListRatings != null && !preview.mdbListRatings.isEmpty()
        // When MDBList ratings are shown, don't reserve space for standalone IMDb badge.
        val reserveImdbInPrimary = !hasMdbListRatings && !preview.isSeries && !hasSecondaryBadge && hasImdbRatingForLayout
        val reserveImdbInPrimaryWithHighlight = reserveImdbInPrimary
        val reserveImdbInSecondary = !hasMdbListRatings && hasImdbRatingForLayout &&
            (preview.isSeries || hasSecondaryBadge)
        val showImdbInPrimaryWithHighlight = showImdbRatings && reserveImdbInPrimaryWithHighlight
        val showImdbInSecondary = showImdbRatings && reserveImdbInSecondary

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = metaAlpha },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metaSpacing)
        ) {
            val leadingMetaText = remember(preview.contentTypeText, preview.genres, continueWatchingStatus, context) {
                buildList {
                    preview.contentTypeText?.takeIf { it.isNotBlank() }?.let(::add)
                    if (continueWatchingStatus != null) {
                        add(continueWatchingStatus)
                    } else {
                        preview.genres.firstOrNull()?.takeIf { it.isNotBlank() }?.let { genre ->
                            add(com.nuvio.tv.ui.util.localizedGenreLabel(context, genre))
                        }
                    }
                }.joinToString(separator = " • ")
            }
            val hasLeadingMeta = leadingMetaText.isNotBlank()

            val runtimeText = preview.runtimeText
            val yearText = preview.yearText.takeIf { continueWatchingStatus == null }
            val hasTrailingMeta = !runtimeText.isNullOrBlank() ||
                !yearText.isNullOrBlank() ||
                reserveImdbInPrimaryWithHighlight

            if (hasLeadingMeta) {
                Text(
                    text = leadingMetaText,
                    style = labelMedium,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (hasTrailingMeta) {
                        Modifier.weight(1f, fill = false)
                    } else {
                        Modifier
                    }
                )
            }

            if (hasTrailingMeta) {
                if (hasLeadingMeta) {
                    HeroMetaDivider(metaScale)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metaSpacing)
                ) {
                    if (!runtimeText.isNullOrBlank()) {
                        Text(
                            text = runtimeText,
                            style = labelMedium,
                            color = NuvioTheme.colors.TextSecondary,
                            maxLines = 1
                        )
                    }
                    if (!runtimeText.isNullOrBlank() && !yearText.isNullOrBlank()) {
                        HeroMetaDivider(metaScale)
                    }
                    if (!yearText.isNullOrBlank()) {
                        Text(
                            text = yearText,
                            style = labelMedium,
                            color = NuvioTheme.colors.TextSecondary,
                            maxLines = 1
                        )
                    }
                    if (reserveImdbInPrimaryWithHighlight) {
                        HeroImdbMeta(
                            imdbText = preview.imdbText.orEmpty(),
                            textStyle = labelMedium,
                            textColor = NuvioTheme.colors.TextSecondary,
                            logoSize = NuvioTheme.spacing.xl * metaScale,
                            spacing = imdbMetaSpacing,
                            visible = showImdbInPrimaryWithHighlight
                        )
                    }
                }
            }
        }

        if (ageRatingBadge != null || reserveImdbInSecondary || statusBadge != null || secondaryDetails.isNotEmpty() || hasMdbListRatings) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = metaAlpha },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metaSpacing)
            ) {
                if (ageRatingBadge != null && statusBadge != null) {
                    HeroCombinedMetaBadge(
                        leftText = ageRatingBadge,
                        rightText = statusBadge,
                        textStyle = labelMedium,
                        contentColor = NuvioTheme.colors.TextPrimary
                    )
                } else {
                    ageRatingBadge?.let { badge ->
                        HeroMetaBadge(
                            text = badge,
                            textStyle = labelMedium,
                            contentColor = NuvioTheme.colors.TextPrimary
                        )
                    }
                    statusBadge?.let { badge ->
                        HeroMetaBadge(
                            text = badge,
                            textStyle = labelMedium,
                            contentColor = NuvioTheme.colors.TextPrimary
                        )
                    }
                }
                if ((ageRatingBadge != null || statusBadge != null) && (reserveImdbInSecondary || secondaryDetails.isNotEmpty() || hasMdbListRatings)) {
                    HeroMetaDivider(
                        scale = metaScale,
                        visible = showImdbInSecondary || secondaryDetails.isNotEmpty() || hasMdbListRatings
                    )
                }
                if (reserveImdbInSecondary) {
                    HeroImdbMeta(
                        imdbText = preview.imdbText.orEmpty(),
                        textStyle = labelMedium,
                        textColor = NuvioTheme.colors.TextSecondary,
                        logoSize = NuvioTheme.spacing.xl * metaScale,
                        spacing = imdbMetaSpacing,
                        visible = showImdbInSecondary
                    )
                }
                if (reserveImdbInSecondary && secondaryDetails.isNotEmpty()) {
                    HeroMetaDivider(
                        scale = metaScale,
                        visible = showImdbInSecondary
                    )
                }
                secondaryDetails.forEachIndexed { index, value ->
                    Text(
                        text = value,
                        style = labelMedium,
                        color = NuvioTheme.colors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (index < secondaryDetails.lastIndex) {
                        HeroMetaDivider(metaScale)
                    }
                }
                // MDBList ratings inline after other secondary meta.
                if (showImdbRatings && hasMdbListRatings) {
                    // Divider before MDBList ratings is already handled by the
                    // badge/IMDb/details divider logic above — only add one
                    // when IMDb or details were the last visible element.
                    if (showImdbInSecondary || secondaryDetails.isNotEmpty()) {
                        HeroMetaDivider(metaScale)
                    }
                    com.nuvio.tv.ui.components.MDBListRatingsRow(
                        ratings = preview.mdbListRatings!!,
                        maxItems = 3,
                        order = mdbListRatingOrder
                    )
                }
            }
        }

        preview.description?.takeIf { it.isNotBlank() }?.let { description ->
            // Column measures this last child with the space left after the title and
            // metadata. Never squeeze a partial glyph line into a short landscape hero.
            BoxWithConstraints {
                val lineHeight = with(density) { scaledDescriptionStyle.lineHeight.toDp() }
                val availableHeight = (maxHeight - if (actions != null) 56.dp else 0.dp).coerceAtLeast(0.dp)
                val fittingLines = (availableHeight.value / lineHeight.value).toInt()
                    .coerceIn(0, descriptionMaxLines)
                if (fittingLines > 0) {
                    AutoScrollingText(
                        text = description,
                        style = scaledDescriptionStyle.copy(textDirection = description.contentTextDirection()),
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = fittingLines,
                        autoScrollEnabled = descriptionAutoScrollEnabled,
                        paused = trailerPlaying,
                        modifier = Modifier.graphicsLayer { alpha = metaAlpha }
                    )
                }
            }
        }
        actions?.invoke()
    }
}

@Composable
internal fun HeroImdbMeta(
    imdbText: String,
    textStyle: androidx.compose.ui.text.TextStyle,
    textColor: Color,
    logoSize: androidx.compose.ui.unit.Dp,
    spacing: androidx.compose.ui.unit.Dp,
    visible: Boolean = true
) {
    Row(
        modifier = Modifier
            .graphicsLayer { alpha = if (visible) 1f else 0f }
            .then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        ImdbRatingSourceLabel(
            logoModifier = Modifier.size(logoSize),
            textStyle = textStyle,
            textColor = textColor
        )
        Text(
            text = imdbText,
            style = textStyle,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeroCombinedMetaBadge(
    leftText: String,
    rightText: String,
    textStyle: androidx.compose.ui.text.TextStyle,
    contentColor: Color
) {
    val dividerColor = contentColor.copy(alpha = 0.55f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(
                border = BorderStroke(NuvioTheme.spacing.hairline, dividerColor),
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        val semiBoldStyle = remember(textStyle) { textStyle.copy(fontWeight = FontWeight.SemiBold) }
        Text(
            text = leftText,
            style = semiBoldStyle,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .width(NuvioTheme.spacing.hairline)
                .height(NuvioTheme.spacing.md)
                .background(dividerColor)
        )
        Text(
            text = rightText,
            style = semiBoldStyle,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun HeroMetaBadge(
    text: String,
    textStyle: androidx.compose.ui.text.TextStyle,
    contentColor: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(
                border = BorderStroke(NuvioTheme.spacing.hairline, contentColor.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = remember(textStyle) { textStyle.copy(fontWeight = FontWeight.SemiBold) },
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeroMetaDivider(
    scale: Float,
    visible: Boolean = true
) {
    Box(
        modifier = Modifier
            .size((NuvioTheme.spacing.xs * scale).coerceAtLeast(NuvioTheme.spacing.xxs))
            .clip(RoundedCornerShape(percent = 50))
            .graphicsLayer { alpha = if (visible) 1f else 0f }
            .background(NuvioTheme.colors.TextTertiary.copy(alpha = 0.78f))
    )
}
