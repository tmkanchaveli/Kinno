package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.painter.Painter
import java.lang.ref.WeakReference

internal const val HOME_STILL_ZOOM = 1.10f

internal data class HomeDetailStill(val painter: Painter, val bitmap: Bitmap?)

@Composable
internal fun HomeStillImage(painter: Painter, modifier: Modifier, alpha: Float = 1f) {
    Image(painter, null, modifier.drawWithContent {
        clipRect { scale(HOME_STILL_ZOOM, Offset.Zero) { this@drawWithContent.drawContent() } }
    }, alignment = AbsoluteAlignment.TopLeft, contentScale = ContentScale.Crop, alpha = alpha)
}

/** Owned by the current navigation host. Home and Coil own the actual image. */
internal class HomeDetailArtwork {
    private var owner: ModernPayload? = null
    private var picture: WeakReference<Painter>? = null

    private var pixels: WeakReference<Bitmap>? = null

    fun shown(target: ModernPayload?, still: HomeDetailStill?) {
        owner = target
        picture = still?.painter?.let(::WeakReference)
        pixels = still?.bitmap?.let(::WeakReference)
    }

    fun forDetail(id: String?, type: String?, addon: String?): HomeDetailStill? {
        val matches = when (val target = owner) {
            is ModernPayload.Catalog -> target.itemId == id && target.itemType == type &&
                target.addonBaseUrl == addon.orEmpty()
            is ModernPayload.ContinueWatching -> target.item.contentId() == id && target.item.contentType() == type
            else -> false
        }
        return if (matches) picture?.get()?.let { HomeDetailStill(it, pixels?.get()) } else null
    }
}

internal val LocalHomeDetailArtwork = staticCompositionLocalOf<HomeDetailArtwork?> { null }
