package com.nuvio.tv.core.player

import android.graphics.Color
import android.graphics.Typeface
import android.view.accessibility.CaptioningManager
import android.view.accessibility.CaptioningManager.CaptionStyle
import com.nuvio.tv.data.local.SubtitleStyleSettings
import kotlin.math.roundToInt

internal data class TvCaptionAppearance(
    val sizePercent: Int,
    val foreground: Int,
    val background: Int,
    val window: Int,
    val edgeType: Int,
    val edgeColor: Int,
    val typeface: Typeface?
) {
    fun forEditor(profile: SubtitleStyleSettings) = profile.copy(
        size = sizePercent,
        textColor = foreground,
        backgroundColor = background,
        bold = typeface?.isBold == true,
        outlineEnabled = edgeType != CaptionStyle.EDGE_TYPE_NONE,
        outlineColor = edgeColor
    )

    val mpvFont: String get() {
        val face = typeface ?: return "Roboto"
        for ((family, name) in listOf("monospace" to "monospace", "serif" to "serif", "cursive" to "cursive",
            "sans-serif-condensed" to "Roboto Condensed", "sans-serif" to "Roboto")) {
            if (face == Typeface.create(family, face.style)) return name
        }
        return "Roboto"
    }
}

internal fun CaptioningManager.appearance(): TvCaptionAppearance {
    val style = userStyle
    return TvCaptionAppearance(
        sizePercent = (fontScale.takeIf { it.isFinite() && it > 0f }?.times(100f)?.roundToInt() ?: 100),
        foreground = if (style.hasForegroundColor()) style.foregroundColor else Color.WHITE,
        background = if (style.hasBackgroundColor()) style.backgroundColor else Color.BLACK,
        window = if (style.hasWindowColor()) style.windowColor else Color.TRANSPARENT,
        edgeType = if (style.hasEdgeType()) style.edgeType else CaptionStyle.EDGE_TYPE_NONE,
        edgeColor = if (style.hasEdgeColor()) style.edgeColor else Color.BLACK,
        typeface = style.typeface
    )
}
