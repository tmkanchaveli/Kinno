package com.nuvio.tv.ui.screens.player

import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import com.nuvio.tv.R
import kotlin.math.roundToInt

/**
 * Media3's bottom padding moves unpositioned text only. Bitmap captions retain
 * authored line/height, so temporarily move their lower group as one unit above
 * controls. Geometry follows SubtitlePainter in pinned Media3 1.8.0; never scale
 * the bitmap or feed a previous projection back through this function.
 */
internal fun clearBottomBitmapCues(
    originalCues: List<Cue>,
    viewportWidth: Int,
    viewportHeight: Int,
    paddingLeft: Int,
    paddingTop: Int,
    paddingRight: Int,
    paddingBottom: Int,
    clearancePx: Float,
): List<Cue> {
    if (!clearancePx.isFinite() || clearancePx <= 0f) return originalCues
    val width = viewportWidth - paddingLeft - paddingRight
    val height = viewportHeight - paddingTop - paddingBottom
    if (width <= 0 || height <= 0) return originalCues

    data class Placement(val index: Int, val top: Float, val bottom: Float)
    val lower = originalCues.mapIndexedNotNull { index, cue ->
        val bitmap = cue.bitmap ?: return@mapIndexedNotNull null
        if (cue.verticalType != Cue.TYPE_UNSET || cue.lineType != Cue.LINE_TYPE_FRACTION ||
            !cue.line.isFinite() || cue.line == Cue.DIMEN_UNSET ||
            !cue.size.isFinite() || cue.size <= 0f || bitmap.width <= 0 || bitmap.height <= 0
        ) return@mapIndexedNotNull null
        val renderedWidth = (width * cue.size).roundToInt()
        val renderedHeight = if (cue.bitmapHeight != Cue.DIMEN_UNSET) {
            if (!cue.bitmapHeight.isFinite() || cue.bitmapHeight <= 0f) return@mapIndexedNotNull null
            (height * cue.bitmapHeight).roundToInt()
        } else {
            (renderedWidth * (bitmap.height.toFloat() / bitmap.width)).roundToInt()
        }
        if (renderedWidth <= 0 || renderedHeight <= 0) return@mapIndexedNotNull null
        val anchorY = height * cue.line
        val top = when (cue.lineAnchor) {
            Cue.ANCHOR_TYPE_END -> anchorY - renderedHeight
            Cue.ANCHOR_TYPE_MIDDLE -> anchorY - renderedHeight / 2
            else -> anchorY
        }.roundToInt().toFloat()
        // Preserve authored top/middle graphics and sign captions.
        if (top < height * 0.5f) return@mapIndexedNotNull null
        Placement(index, top, top + renderedHeight)
    }
    if (lower.isEmpty()) return originalCues
    val safeBottom = (viewportHeight - clearancePx - paddingTop).coerceAtMost(height.toFloat())
    val shift = (lower.maxOf { it.bottom } - safeBottom)
        .coerceAtLeast(0f).coerceAtMost(lower.minOf { it.top }.coerceAtLeast(0f))
    if (shift <= 0f) return originalCues
    val movedIndices = lower.mapTo(HashSet()) { it.index }
    return originalCues.mapIndexed { index, cue ->
        if (index !in movedIndices) cue
        else cue.buildUpon().setLine(cue.line - shift / height, Cue.LINE_TYPE_FRACTION).build()
    }
}

/** Uses unmodified player cues; active sidecars own this view and must not be overwritten. */
internal fun SubtitleView.renderEmbeddedCuesWithClearance(originalCues: List<Cue>, clearancePx: Float) {
    if (getTag(R.id.player_view_sidecar_generation_tag) != null) return
    setCues(clearBottomBitmapCues(originalCues, width, height,
        paddingLeft, paddingTop, paddingRight, paddingBottom, clearancePx))
}
