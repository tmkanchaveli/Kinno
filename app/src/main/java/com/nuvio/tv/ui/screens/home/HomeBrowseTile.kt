@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import com.nuvio.tv.ui.theme.kinnoQuietSurface
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.tv.material3.*
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.util.tvPointerActivation

internal data class HomeBrowseTileSize(val width: Dp, val height: Dp)

/** One envelope for BOTH rows. Reserve the widest genre plus its icon at the native label size. */
@Composable internal fun homeBrowseTileSize(): HomeBrowseTileSize {
    val density = LocalDensity.current
    val scale = density.fontScale.coerceAtLeast(1f)
    return HomeBrowseTileSize(136.dp * scale, maxOf(48.dp, 24.dp + 24.dp * scale))
}

/** A subdued blue-grey plate keeps brand colours and the separate remote focus ring readable. */
@Composable internal fun Modifier.homeBrowseTileSurface(selected: Boolean, enabled: Boolean): Modifier {
    if (!useKinnoPetrol) {
        return kinnoControlSurface(radius = 7.5.dp, selected = selected, enabled = enabled)
    }
    val surface = petrolBrowseTilePlate(enabled)
    return if (selected && enabled) surface.homeBrowseSelectionMark() else surface
}

private fun Modifier.petrolBrowseTilePlate(enabled: Boolean): Modifier =
    kinnoQuietSurface(radius = 7.5.dp, enabled = enabled, tile = true)

private fun Modifier.homeBrowseSelectionMark(): Modifier = drawBehind {
    val y = size.height - 3.dp.toPx()
    val halfMark = 10.dp.toPx()
    drawLine(KinnoPetrol.Amber, Offset(center.x - halfMark, y), Offset(center.x + halfMark, y),
        2.dp.toPx(), StrokeCap.Round)
}

@Composable internal fun HomeGenreIconTile(
    genre: HomeNetwork, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    HomeBrowseTileButton(selected, enabled, onClick, modifier) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.5.dp, Alignment.CenterHorizontally)) {
            Icon(genreIcon(genre.id), null, Modifier.size(13.dp).testTag("genre_icon_${genre.id}"))
            Text(genre.label, Modifier.testTag("genre_label_${genre.id}"), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp, lineHeight = 16.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)))
        }
    }
}

@Composable internal fun HomeBrowseTileButton(
    selected: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    cachePlate: Boolean = false,
    content: @Composable () -> Unit,
) {
    val metrics = homeBrowseTileSize()
    Button(onClick = onClick, enabled = enabled,
        modifier = modifier.size(metrics.width, metrics.height).semantics { this.selected = selected }
            .tvPointerActivation(enabled = enabled, onClick = onClick),
        shape = ButtonDefaults.shape(RoundedCornerShape(7.5.dp)),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent, contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = NuvioTheme.colors.TextPrimary),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(1.5.dp, NuvioTheme.colors.FocusRing),
            shape = HomeBrowseFocusShape)), contentPadding = PaddingValues(0.dp)) {
        val plate = Modifier.fillMaxSize().padding(top = 4.dp, bottom = 12.dp)
        val raster = remember(cachePlate) {
            if (cachePlate) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen) else Modifier
        }
        Box(plate.then(raster).homeBrowseTileSurface(selected, enabled).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center) { content() }
    }
}

private fun genreIcon(id: Int): ImageVector = when (id) {
    28 -> Icons.Outlined.Movie
    12 -> Icons.Outlined.Landscape
    35 -> Icons.Outlined.TheaterComedy
    80 -> Icons.Outlined.Fingerprint
    18 -> Icons.Outlined.FavoriteBorder
    99 -> Icons.Outlined.Description
    10751 -> Icons.Outlined.PeopleOutline
    14 -> Icons.Outlined.AutoFixHigh
    27 -> HorrorIcon
    878 -> Icons.Outlined.RocketLaunch
    else -> Icons.Outlined.Visibility
}

// Match the supplied ghost outline using the same 24-unit icon grid, never an emoji.
private val HorrorIcon = ImageVector.Builder("Horror", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(5f, 20f); lineTo(5f, 10f); curveTo(5f, 5f, 8f, 3f, 12f, 3f)
        curveTo(16f, 3f, 19f, 5f, 19f, 10f); lineTo(19f, 20f)
        lineTo(16.5f, 18f); lineTo(14f, 21f); lineTo(12f, 18.5f)
        lineTo(10f, 21f); lineTo(7.5f, 18f); close()
        moveTo(9f, 9f); lineTo(9f, 11f); moveTo(15f, 9f); lineTo(15f, 11f)
    }
}.build()

internal object HomeBrowseFocusShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val inset = 0.75.dp.toPx()
        Outline.Rounded(RoundRect(inset, 4.dp.toPx() + inset, size.width - inset, size.height - 12.dp.toPx() - inset,
            CornerRadius((7.5.dp.toPx() - inset).coerceAtLeast(0f))))
    }
}
