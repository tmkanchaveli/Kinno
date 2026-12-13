package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.background
import com.nuvio.tv.LocalArtworkTopInset
import com.nuvio.tv.ui.screens.home.HomeDetailStill
import com.nuvio.tv.ui.screens.home.HomeStillImage
import com.nuvio.tv.ui.theme.kinnoArtworkInset
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import com.nuvio.tv.ui.theme.NuvioTheme
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.MetaCastMember
import com.nuvio.tv.ui.components.LoadingIndicator
import kotlinx.coroutines.delay

internal val DetailSurface = Color(0xFF20252B)
internal val DetailSelectedSurface = Color(0xFF493021)
internal val DetailAccent = Color(0xFFB94B08)
internal val DetailFocus = Color(0xFFFFB66D)

/** Border-only shape: TV Material strokes are centred, so inset by half their width. */
internal class DetailInsetShape(private val radiusDp: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val inset = with(density) { 0.625.dp.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val radius = (with(density) { radiusDp.dp.toPx() } - inset).coerceAtLeast(0f)
        return Outline.Rounded(RoundRect(inset, inset, (size.width - inset).coerceAtLeast(inset),
            (size.height - inset).coerceAtLeast(inset), CornerRadius(radius)))
    }
}

/** A ready Home still remains the backdrop for this route, including after metadata arrives. */
@Composable
internal fun DetailBackdropImage(
    opening: HomeDetailStill?, metadataRequest: ImageRequest, modifier: Modifier, alpha: Float,
    onBitmap: (android.graphics.Bitmap?) -> Unit,
) {
    if (opening == null) {
        AsyncImage(metadataRequest, null, modifier, alignment = Alignment.TopEnd, contentScale = ContentScale.Crop,
            alpha = alpha, onSuccess = { onBitmap((it.result.image as? BitmapImage)?.bitmap) },
            onLoading = { onBitmap(null) }, onError = { onBitmap(null) })
        return
    }
    val latestBitmap by rememberUpdatedState(onBitmap)
    LaunchedEffect(opening) { latestBitmap(opening.bitmap) }
    HomeStillImage(opening.painter, modifier, alpha)
}

/** The same two-pixel-high shade also supplies the focused Play button's artwork sampler. */
@Composable
internal fun rememberDetailBackdropShade(): ImageBitmap {
    val ground = NuvioTheme.colors.Background
    val width = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceAtLeast(1)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(ground, width, rtl) {
        val bitmap = android.graphics.Bitmap.createBitmap(width, 2, android.graphics.Bitmap.Config.ARGB_8888)
        val start = if (rtl) width.toFloat() else 0f
        val end = if (rtl) width * .22f else width * .78f
        // Hold contrast through the last words of the synopsis, then clear the artwork on the right.
        val alphas = floatArrayOf(1f, .95f, .84f, .76f, .69f, .61f, .40f, .10f, 0f)
        val stops = floatArrayOf(0f, .10f, .22f, .36f, .52f, .66f, .78f, .90f, 1f)
        val paint = android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(start, 0f, end, 0f,
                IntArray(alphas.size) { ground.copy(alpha = alphas[it]).toArgb() }, stops, android.graphics.Shader.TileMode.CLAMP)
        }
        android.graphics.Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), 2f, paint)
        bitmap.asImageBitmap()
    }
}

@Composable
internal fun DetailBackdropShade(bitmap: ImageBitmap, alpha: () -> Float = { 1f }) {
    Box(Modifier.fillMaxSize().drawBehind {
        val opacity = alpha()
        if (opacity > 0f) drawImage(bitmap, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            alpha = opacity, filterQuality = FilterQuality.Low)
    })
}

/** Use only the selected card's ready image. Deep links and mismatches use the neutral surface. */
@Composable
internal fun KinnoDetailLoadingSurface(openingArtwork: HomeDetailStill? = null) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0F14)).testTag("detail_loading")) {
        if (openingArtwork != null) {
            Box(Modifier.fillMaxSize().kinnoArtworkInset(LocalArtworkTopInset.current)) {
                HomeStillImage(openingArtwork.painter, Modifier.fillMaxSize())
                DetailBackdropShade(rememberDetailBackdropShade())
            }
            var showProgress by remember(openingArtwork) { mutableStateOf(false) }
            LaunchedEffect(openingArtwork) {
                delay(450)
                showProgress = true
            }
            if (showProgress) LoadingIndicator(Modifier.align(Alignment.BottomEnd).padding(32.dp).size(32.dp))
            return@Box
        }
        Column(Modifier.fillMaxWidth(0.62f).padding(start = 48.dp, top = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.fillMaxWidth(0.78f).height(64.dp)
                .background(DetailSurface, RoundedCornerShape(12.dp)))
            Box(Modifier.fillMaxWidth(0.55f).height(16.dp)
                .background(DetailSurface, RoundedCornerShape(8.dp)))
            repeat(3) { Box(Modifier.fillMaxWidth().height(12.dp)
                .background(DetailSurface, RoundedCornerShape(6.dp))) }
            Box(Modifier.width(176.dp).height(48.dp)
                .background(DetailSelectedSurface, RoundedCornerShape(24.dp)))
        }
    }
}

/** Keep every existing credit, with actors first and creator/director/writer credits after them. */
internal fun castWithActorsFirst(credits: List<MetaCastMember>): List<MetaCastMember> {
    return credits.filterNot(::isCrewCredit) + credits.filter(::isCrewCredit)
}
