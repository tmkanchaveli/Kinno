package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import androidx.core.graphics.ColorUtils
import coil3.BitmapImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.useKinnoPetrol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Use the same title identity on Home and Details, including while artwork is unavailable. */
@Composable
internal fun TvTitleArtwork(
    title: String,
    logo: String?,
    modifier: Modifier,
    artHeight: Dp,
    titleStyle: TextStyle,
    maxLines: Int
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val petrol = useKinnoPetrol
    val model = remember(context, logo, density.density, petrol) {
        logo?.takeIf(String::isNotBlank)?.let { url ->
            ImageRequest.Builder(context).data(url)
                .size(with(density) { 280.dp.roundToPx() }, with(density) { 72.dp.roundToPx() })
                .allowHardware(!petrol).crossfade(false).build()
        }
    }
    val painter = model?.let { rememberAsyncImagePainter(it, contentScale = ContentScale.Fit) }
    val loaded = painter?.state?.collectAsState()?.value as? AsyncImagePainter.State.Success
    val bitmap = if (petrol) (loaded?.result?.image as? BitmapImage)?.bitmap else null
    val needsLightInk by produceState(false, bitmap) {
        value = bitmap != null && withContext(Dispatchers.Default) { needsReadableTitleInk(bitmap) }
    }
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (loaded != null && painter != null) {
            Box(Modifier.widthIn(max = 280.dp).height(artHeight), contentAlignment = Alignment.CenterStart) {
                Image(painter, title, Modifier.fillMaxSize(), alignment = Alignment.CenterStart,
                    contentScale = ContentScale.Fit,
                    colorFilter = if (needsLightInk) ColorFilter.tint(KinnoPetrol.Ivory) else null)
            }
        } else {
            Text(title, style = titleStyle, color = NuvioTheme.colors.TextPrimary,
                maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun needsReadableTitleInk(bitmap: Bitmap): Boolean {
    if (!bitmap.hasAlpha()) return false
    var clear = 0
    var solid = 0
    var lowContrast = 0
    // Sample bounded, software-decoded artwork. Opaque pictures retain their original colours.
    val stepX = (bitmap.width / 48).coerceAtLeast(1)
    val stepY = (bitmap.height / 24).coerceAtLeast(1)
    for (y in 0 until bitmap.height step stepY) {
        for (x in 0 until bitmap.width step stepX) {
            val pixel = bitmap.getPixel(x, y)
            val alpha = pixel ushr 24
            if (alpha < 32) clear++
            if (alpha >= 192) {
                solid++
                if (ColorUtils.calculateLuminance(pixel) < 0.24) lowContrast++
            }
        }
    }
    return clear > 0 && solid > 0 && lowContrast * 2 > solid
}
