package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.components.TvTitleArtwork
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.ui.components.AutoScrollingText
import com.nuvio.tv.ui.components.MDBListRatingsRow
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.localizedGenreLabel

internal val PetrolHomeMetadataInk = Color(0xFFE5EAE5)

@Composable
internal fun PetrolHomeHeroIntro(
    preview: HeroPreview,
    showRatings: Boolean,
    showMdbList: Boolean,
    ratingOrder: List<String>,
    trailerPlaying: () -> Boolean,
    autoScrollDescription: Boolean,
    actions: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val colors = NuvioTheme.colors
    val metadata = remember(context, preview.yearText, preview.genres, preview.runtimeText) {
        val genre = preview.genres.firstOrNull()?.takeIf(String::isNotBlank)?.let { localizedGenreLabel(context, it) }
        listOfNotNull(preview.yearText?.takeIf(String::isNotBlank), genre ?: preview.runtimeText?.takeIf(String::isNotBlank))
            .joinToString(" · ")
    }
    val age = preview.ageRatingText?.takeIf(String::isNotBlank)
    val mdb = preview.mdbListRatings?.takeIf { showRatings && showMdbList && !it.isEmpty() }
    val imdb = preview.imdbText?.takeIf { showRatings && mdb == null && it.isNotBlank() }
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 17.sp)
    val metaStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp, lineHeight = 13.sp)
    val gap = 3.dp
    val trailerMetadata = Modifier.graphicsLayer { alpha = if (trailerPlaying()) 0f else 1f }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bodyLine = with(density) { style.lineHeight.toDp() }
        val metadataHeight = with(density) { maxOf(14.dp, metaStyle.lineHeight.toDp() + 1.dp) }
        val actionHeight = with(density) { maxOf(48.dp, 24.sp.toDp() + 20.dp) }
        val ratingsHeight = if (mdb != null) maxOf(21.dp, metadataHeight) + gap else 0.dp
        val remaining = (maxHeight - actionHeight - metadataHeight - ratingsHeight - gap * 3).coerceAtLeast(0.dp)
        val titleLine = with(density) { MaterialTheme.typography.headlineLarge.lineHeight.toDp() }
        val lines = ((remaining - titleLine).value / bodyLine.value).toInt().coerceIn(0, 2)
        val titleHeight = (remaining - bodyLine * lines).coerceIn(0.dp, maxOf(70.dp, titleLine))
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Box(Modifier.fillMaxWidth().height(titleHeight), contentAlignment = Alignment.CenterStart) {
                key(preview.title, preview.logo, preview.frozenLogoUrl) {
                    val logo = firstNonBlank(preview.logo, preview.frozenLogoUrl)?.takeUnless { it.isPlaceholder() }
                    TvTitleArtwork(
                        title = preview.title, logo = logo, modifier = Modifier.fillMaxWidth(),
                        artHeight = titleHeight, titleStyle = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1
                    )
                }
            }
            Row(Modifier.fillMaxWidth().height(metadataHeight).then(trailerMetadata),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (metadata.isNotEmpty()) Text(metadata, modifier = Modifier.weight(1f, fill = false),
                    style = metaStyle, color = PetrolHomeMetadataInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (age != null) Text(age, modifier = Modifier.border(.75.dp, Color(0xFF829395), RoundedCornerShape(2.5.dp))
                    .padding(horizontal = 3.dp), style = metaStyle.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = PetrolHomeMetadataInk)
                if (imdb != null) HeroImdbMeta(imdb, metaStyle, PetrolHomeMetadataInk, 21.dp, 3.dp)
            }
            if (mdb != null) MDBListRatingsRow(ratings = mdb, maxItems = 3, order = ratingOrder, modifier = trailerMetadata)
            if (lines > 0) Box(Modifier.fillMaxWidth().height(bodyLine * lines).then(trailerMetadata)) {
                preview.description?.takeIf(String::isNotBlank)?.let { text ->
                    AutoScrollingText(text = text, style = style.copy(textDirection = text.contentTextDirection()),
                        color = colors.TextPrimary, maxLines = lines, autoScrollEnabled = autoScrollDescription,
                        paused = trailerPlaying)
                }
            }
            actions()
        }
    }
}
