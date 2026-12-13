@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.CaptioningManager
import android.view.accessibility.CaptioningManager.CaptionStyle
import androidx.media3.common.text.Cue
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.core.player.TvCaptionAppearance
import com.nuvio.tv.core.player.appearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class TvCaptionAppearanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val system = TvCaptionAppearance(160, Color.YELLOW, Color.BLUE, Color.TRANSPARENT,
        CaptionStyle.EDGE_TYPE_NONE, Color.BLACK, Typeface.MONOSPACE)
    private val profile = SubtitleStyleSettings(size = 100, textColor = Color.GREEN)

    @Test fun readsPlatformCaptionPreferencesAndInteractiveTimeout() {
        val context = instrumentation.targetContext
        val captions = requireNotNull(context.getSystemService(CaptioningManager::class.java))
        val snapshot = captions.appearance()
        assertEquals((captions.fontScale * 100).roundToInt(), snapshot.sizePercent)
        val style = captions.userStyle
        if (style.hasForegroundColor()) assertEquals(style.foregroundColor, snapshot.foreground)
        if (style.hasBackgroundColor()) assertEquals(style.backgroundColor, snapshot.background)
        if (style.hasEdgeType()) assertEquals(style.edgeType, snapshot.edgeType)
        assertEquals(style.typeface, snapshot.typeface)
        val access = requireNotNull(context.getSystemService(AccessibilityManager::class.java))
        val expected = when {
            access.isTouchExplorationEnabled -> null
            Build.VERSION.SDK_INT >= 29 -> access.getRecommendedTimeoutMillis(3_000,
                AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS or
                    AccessibilityManager.FLAG_CONTENT_CONTROLS).coerceAtLeast(3_000).toLong()
            else -> 3_000L
        }
        assertEquals(expected, context.playerDockTimeoutMillis())
    }

    @Test fun exoPlainTextUsesActualDeviceColorsAndTextScaleAndKeepsManualChoice() {
        instrumentation.runOnMainSync {
            val player = PlayerView(instrumentation.targetContext)
            val view = requireNotNull(player.subtitleView)
            fun render(follow: Boolean, appearance: TvCaptionAppearance): IntArray {
                player.applySubtitleStyleIfNeeded(profile.copy(followSystemAppearance = follow), 0f, appearance)
                view.setCues(listOf(Cue.Builder().setText("Caption").build()))
                val width = 720
                val height = 360
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, width, height)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
            }
            val systemSmall = render(true, system.copy(sizePercent = 100))
            val systemLarge = render(true, system)
            val custom = render(false, system)
            val smallInk = systemSmall.count { it == Color.YELLOW }
            assertTrue(smallInk > 0)
            assertTrue(systemLarge.count { it == Color.YELLOW } > smallInk)
            assertTrue(systemLarge.any { it == Color.BLUE })
            assertTrue(custom.any { it == Color.GREEN })
            assertTrue(custom.none { it == Color.BLUE })
        }
    }

    @Test fun mpvAppliesTvColorsScaleAndFontAndRestoresTheCustomProfile() {
        instrumentation.runOnMainSync {
            val view = NuvioMpvSurfaceView(instrumentation.targetContext)
            try {
                view.ensureInitialized()
                view.tvCaptionAppearance = system
                view.applySubtitleStyle(profile)
                assertEquals(1.6, requireNotNull(view.mpv.getPropertyDouble("sub-scale")), 0.001)
                assertEquals(Color.YELLOW, Color.parseColor(view.mpv.getPropertyString("sub-color")))
                assertEquals(Color.BLUE, Color.parseColor(view.mpv.getPropertyString("sub-back-color")))
                assertEquals("monospace", view.mpv.getPropertyString("sub-font"))
                view.applySubtitleStyle(profile.copy(followSystemAppearance = false))
                assertEquals(1.0, requireNotNull(view.mpv.getPropertyDouble("sub-scale")), 0.001)
                assertEquals(Color.GREEN, Color.parseColor(view.mpv.getPropertyString("sub-color")))
                assertEquals("Roboto", view.mpv.getPropertyString("sub-font"))
            } finally {
                view.releasePlayer()
            }
        }
    }
}
