package com.nuvio.tv.ui.screens.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.util.TypedValue
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PlayerBitmapSubtitleClearanceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun bitmapGroupClearsControlsWithoutScalingAndRestoresWhilePaused() {
        instrumentation.runOnMainSync {
            val view = subtitleView()
            val originals = listOf(bitmapCue(Color.RED, 0.10f), bitmapCue(Color.CYAN, 0.75f), bitmapCue(Color.GREEN, 0.88f))
            view.setCues(originals)
            val hidden = render(view)
            view.renderEmbeddedCuesWithClearance(originals, 120f)
            val visible = render(view)
            assertEquals(coloredBounds(hidden, Color.RED), coloredBounds(visible, Color.RED))
            val upperBefore = coloredBounds(hidden, Color.CYAN)
            val lowerBefore = coloredBounds(hidden, Color.GREEN)
            val upperAfter = coloredBounds(visible, Color.CYAN)
            val lowerAfter = coloredBounds(visible, Color.GREEN)
            assertEquals(upperBefore.width(), upperAfter.width())
            assertEquals(upperBefore.height(), upperAfter.height())
            assertEquals(lowerBefore.width(), lowerAfter.width())
            assertEquals(lowerBefore.height(), lowerAfter.height())
            assertEquals(lowerBefore.top - upperBefore.top, lowerAfter.top - upperAfter.top)
            assertTrue("The entire lower caption group clears the controls", lowerAfter.bottom <= 280)
            // Reuse the same original cues with no renderer/clock event, as for paused playback.
            view.renderEmbeddedCuesWithClearance(originals, 120f)
            assertTrue(visible.sameAs(render(view)))
            view.renderEmbeddedCuesWithClearance(originals, 0f)
            assertTrue("Hide restores exact authored pixels", hidden.sameAs(render(view)))
            save("bitmap-caption-authored", hidden)
            save("bitmap-caption-controls-clearance", visible)
        }
    }

    @Test fun bitmapAnchorsAspectAndAlreadySafeCuesRemainIntact() {
        instrumentation.runOnMainSync {
            val bitmap = bitmap(Color.GREEN)
            val cues = listOf(
                Cue.Builder().setBitmap(bitmap).setPosition(0.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                    .setSize(0.3f).setBitmapHeight(0.1f).setLine(0.8f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build(),
                Cue.Builder().setBitmap(bitmap).setPosition(0.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                    .setSize(0.3f).setBitmapHeight(0.1f).setLine(0.85f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE).build(),
                Cue.Builder().setBitmap(bitmap).setPosition(0.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
                    .setSize(0.3f).setBitmapHeight(0.1f).setLine(0.9f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build(),
            )
            val moved = project(cues, 120f)
            cues.zip(moved).forEach { (before, after) ->
                assertSame(before.bitmap, after.bitmap)
                assertEquals(before.line - 0.2f, after.line, 0.001f)
                assertEquals(before.lineAnchor, after.lineAnchor)
                assertEquals(before.position, after.position)
                assertEquals(before.positionAnchor, after.positionAnchor)
                assertEquals(before.size, after.size)
                assertEquals(before.bitmapHeight, after.bitmapHeight)
            }
            val automatic = cues.first().buildUpon().setBitmapHeight(Cue.DIMEN_UNSET).setLine(0.9f, Cue.LINE_TYPE_FRACTION).build()
            val automaticMoved = project(listOf(automatic), 120f).single()
            assertEquals(Cue.DIMEN_UNSET, automaticMoved.bitmapHeight)
            assertSame(bitmap, automaticMoved.bitmap)
            val safe = listOf(bitmapCue(Color.RED, 0.15f), bitmapCue(Color.GREEN, 0.60f))
            assertSame(safe, project(safe, 40f))
            assertSame(cues, project(cues, 0f))
            assertSame(cues, project(cues, Float.NaN))
            assertSame(cues, clearBottomBitmapCues(cues, 0, 0, 0, 0, 0, 0, 120f))
        }
    }

    @Test fun sidecarOwnershipAndUnpositionedTextAreNotOverwrittenOrDoubleLifted() {
        instrumentation.runOnMainSync {
            val view = subtitleView()
            val sidecar = listOf(Cue.Builder().setText("Synthetic sidecar").build())
            view.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, 24f)
            view.setBottomPaddingFraction(0.3f)
            view.setCues(sidecar)
            val reference = render(view)
            view.renderEmbeddedCuesWithClearance(sidecar, 120f)
            assertTrue("Unpositioned text uses existing bottom padding exactly once", reference.sameAs(render(view)))
            view.setTag(R.id.player_view_sidecar_generation_tag, "synthetic-sidecar")
            view.renderEmbeddedCuesWithClearance(listOf(bitmapCue(Color.GREEN, 0.88f)), 120f)
            assertTrue("Embedded projection must not replace an active sidecar", reference.sameAs(render(view)))
            view.setTag(R.id.player_view_sidecar_generation_tag, null)
        }
    }

    private fun subtitleView() = SubtitleView(instrumentation.targetContext).apply {
        val width = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        measure(width, height)
        layout(0, 0, 600, 400)
    }

    private fun bitmap(color: Int) = Bitmap.createBitmap(120, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private fun bitmapCue(color: Int, line: Float) = Cue.Builder().setBitmap(bitmap(color))
        .setPosition(0.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE).setSize(0.3f)
        .setBitmapHeight(0.1f).setLine(line, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()
    private fun project(cues: List<Cue>, lift: Float) = clearBottomBitmapCues(cues, 600, 400, 0, 0, 0, 0, lift)
    private fun render(view: SubtitleView) = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }

    private fun coloredBounds(bitmap: Bitmap, color: Int): Rect {
        val result = Rect(bitmap.width, bitmap.height, 0, 0)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (bitmap.getPixel(x, y) == color) {
                result.left = minOf(result.left, x); result.top = minOf(result.top, y)
                result.right = maxOf(result.right, x + 1); result.bottom = maxOf(result.bottom, y + 1)
            }
        }
        assertTrue("Synthetic caption must be rendered", result.width() > 0 && result.height() > 0)
        return result
    }

    private fun save(name: String, bitmap: Bitmap) {
        val directory = File(instrumentation.targetContext.cacheDir, "kinno-glass-proof").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
