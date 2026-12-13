package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest

/** A matching grid tile can draw this same loaded image, including its loading state. */
data class CatalogBackdropArtwork(val url: String, val painter: Painter?)

@Composable
internal fun MutedCatalogBackdrop(
    request: ImageRequest,
    modifier: Modifier,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
) {
    AsyncImage(model = request, contentDescription = null, modifier = modifier,
        contentScale = ContentScale.Crop, alpha = 0.14f, onSuccess = onSuccess)
}
