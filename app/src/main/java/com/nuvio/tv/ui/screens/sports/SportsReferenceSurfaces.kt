package com.nuvio.tv.ui.screens.sports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R
import com.nuvio.tv.LocalArtworkTopInset
import com.nuvio.tv.core.sports.SportsKind
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.theme.kinnoArtworkInset

/** One bundled still, decoded by Coil off the UI thread; absent on inactive retained pages. */
@Composable internal fun SportsReferenceStadium(modifier: Modifier = Modifier) {
    if (!LocalPrimaryPageActive.current) return
    val context = LocalContext.current
    val request = remember(context) { ImageRequest.Builder(context)
        .data(R.drawable.kinno_sports_stadium).size(1672, 941).crossfade(false).build() }
    AsyncImage(request, null, modifier.kinnoArtworkInset(LocalArtworkTopInset.current), contentScale = ContentScale.Crop)
}

/** Decorative category palette, never inferred scores, fictional artwork or focus-time downloads. */
internal fun Modifier.sportsReferenceTileTone(sport: SportsKind): Modifier = drawWithCache {
    val tone = when (sport) { SportsKind.Soccer -> Color(0xFF153C74)
        SportsKind.F1 -> Color(0xFF582539); SportsKind.UFC -> Color(0xFF472459) }
    val fill = Brush.linearGradient(listOf(tone, Color(0xFF111B29)), Offset.Zero, Offset(size.width, size.height))
    onDrawBehind { drawRect(fill) }
}
