@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R

@Composable
internal fun PlayerSeekPreview(
    artwork: PlayerSeekArtworkSession?,
    positionMs: Long,
    chapters: List<PlayerChapter>
) {
    val frame = rememberPlayerSeekThumbnail(artwork, positionMs)
    // Keep the timeline steady as the next image loads. Sources without images stay text-only.
    var hasShownFrame by remember(artwork) { mutableStateOf(false) }
    if (frame != null && !hasShownFrame) SideEffect { hasShownFrame = true }
    val chapter = playerChapterTitleAt(chapters, positionMs)
    PlayerSeekPreviewCard(frame, frame != null || hasShownFrame, formatTime(positionMs), chapter)
}

@Composable
internal fun PlayerSeekPreviewCard(frame: ImageBitmap?, reserveFrameSpace: Boolean, time: String, chapter: String?) {
    Column(
        modifier = Modifier.testTag("player_seek_preview").widthIn(max = 216.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (reserveFrameSpace) {
            Box(Modifier.padding(bottom = 4.dp).size(width = 144.dp, height = 81.dp)) {
                if (frame != null) {
                    val shape = RoundedCornerShape(8.dp)
                    Image(
                        bitmap = frame,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.matchParentSize().testTag("player_seek_thumbnail")
                            .clip(shape).background(Color.Black)
                            .border(1.dp, Color.White.copy(alpha = 0.36f), shape)
                    )
                }
            }
        }
        Column(
            Modifier.background(Color(0xF0161B20), RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                time, Modifier.testTag("player_seek_position"),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp,
                    fontFeatureSettings = "tnum", textDirection = TextDirection.Ltr
                ),
                maxLines = 1, softWrap = false
            )
            if (chapter != null) Text(
                chapter, color = Color(0xFFD6DADC), style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun PlayerSeekHints() {
    Row(
        Modifier.fillMaxWidth().testTag("player_seek_hints"),
        horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SeekKeyHint(stringResource(android.R.string.ok), stringResource(R.string.profile_confirm))
        SeekKeyHint(stringResource(R.string.action_back), stringResource(R.string.action_cancel))
    }
}

@Composable
private fun SeekKeyHint(key: String, action: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = key,
            modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White, maxLines = 1
        )
        Text(action, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}
