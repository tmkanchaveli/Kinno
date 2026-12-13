package com.nuvio.tv.ui.components

import android.graphics.drawable.AnimatedVectorDrawable
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import com.nuvio.tv.R

/** The wordmark stays centred as Android's starting window gives way to the profile's artwork. */
@Suppress("UNUSED_PARAMETER") // Source compatibility: avatar colour no longer washes the screen.
@Composable
fun StartupSplashScreen(
    profileColorHex: String?,
    profileBackgroundUrl: String?,
    backgroundCacheKey: String? = null,
    brandWordmarkRes: Int? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageData = remember(profileBackgroundUrl) {
        profileBackgroundUrl?.takeIf { it.isNotBlank() }?.let { url ->
            if (url.startsWith("file:")) runCatching { java.io.File(java.net.URI(url)) }.getOrNull()
            else url
        }
    }
    val imageRequest = remember(context, imageData, backgroundCacheKey) {
        imageData?.let { data ->
            ImageRequest.Builder(context).data(data).crossfade(false).apply {
                size(1280, 1280)
                scale(Scale.FIT)
                precision(Precision.EXACT)
                if (backgroundCacheKey != null) {
                    memoryCacheKey(backgroundCacheKey)
                    diskCacheKey(backgroundCacheKey)
                    placeholderMemoryCacheKey(backgroundCacheKey)
                }
            }.build()
        }
    }
    Box(modifier.fillMaxSize().background(colorResource(R.color.splash_background)).testTag("startup_material_ground")) {
        imageRequest?.let { request ->
            AsyncImage(model = request, contentDescription = null,
                modifier = Modifier.fillMaxSize().drawWithCache {
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    val radius = minOf(196.dp.toPx(), size.minDimension * 0.48f).coerceAtLeast(1f)
                    val shade = Brush.radialGradient(
                        0f to Color.Black.copy(alpha = 0.70f),
                        0.45f to Color.Black.copy(alpha = 0.60f),
                        1f to Color.Transparent,
                        center = centre,
                        radius = radius,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawCircle(shade, radius, centre)
                    }
                }, contentScale = ContentScale.Crop)
        }
        BrandWordmark(
            modifier = Modifier.align(Alignment.Center)
                .size(dimensionResource(R.dimen.kinno_startup_wordmark_width),
                    dimensionResource(R.dimen.kinno_startup_wordmark_height)),
            contentDescription = stringResource(R.string.kinno_profile_brand),
            drawableOverride = brandWordmarkRes ?: R.drawable.kinno_wordmark_vector,
        )
        StartupLoadingStatus(Modifier.align(BiasAlignment(0f, .243f)))
    }
}

/** Indeterminate; readiness controls dismissal independently of the moving highlight. */
@Composable
internal fun StartupLoadingStatus(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.account_loading)
    val durationScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val lifecycleState = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    val animate = durationScale > 0f && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    // The tiny vector runs on RenderThread on API 25+, including while Home's first
    // composition occupies the UI thread. Its unanimated pose is the same 63% line.
    AndroidView(
        modifier = modifier.fillMaxWidth(.22f).aspectRatio(304f / 14f)
            .testTag("startup_loading_indicator").progressSemantics().semantics { contentDescription = loading },
        factory = { context ->
            ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scaleType = ImageView.ScaleType.FIT_XY
                setImageResource(R.drawable.kinno_startup_progress)
            }
        },
        update = { view ->
            val vector = view.drawable as AnimatedVectorDrawable
            if (animate) {
                if (!vector.isRunning) vector.start()
            } else if (vector.isRunning) {
                vector.reset()
            }
        },
        onRelease = { (it.drawable as AnimatedVectorDrawable).stop() },
    )
}
