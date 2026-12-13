package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic production Browse controls; no profile/provider writes or image requests. */
@RunWith(AndroidJUnit4::class)
class HomeBrowseEdgePolishTest {
    @get:Rule val compose = createComposeRule()

    @Test fun networkBrowseKeepsLargerLabelAndFullSmoothFocusStroke() = checkBrowse("network", "Browse Networks", 1.3f)

    @Test fun genreBrowseKeepsLargerLabelAndFullSmoothFocusStroke() = checkBrowse("genre", "Browse Genres", 1.3f)

    @Test fun maximumTextFitsTheBrowseOpticalSurface() = checkBrowse("network", "Browse Networks", 2f)

    private fun checkBrowse(prefix: String, label: String, fontScale: Float) {
        lateinit var focus: FocusManager
        lateinit var input: InputModeManager
        var physicalDensity = 1f
        compose.setContent {
            physicalDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(physicalDensity, fontScale)) {
                NuvioTheme {
                    focus = LocalFocusManager.current
                    input = LocalInputModeManager.current
                    val state = HomeNetworkRailState(phase = HomeNetworkPhase.READY)
                    val binding = HomeNetworkRailBinding(state, {}, {}, {}, { HomeNetworkPosition() }, { _, _ -> }, {}, {})
                    val row = addHomeNetworkRow(ModernHomePresentationState(), state, "Synthetic rail", false, false).rows.list.single()
                    Box(Modifier.requiredSize(720.dp, 320.dp).background(Color(0xFF0B0F14)).padding(top = 12.dp)) {
                        HomeNetworkRail(binding, row, remember { FocusRequester() }, { false }, { false }, {}, {},
                            { _, _ -> }, { _, _, _ -> }, cardWidth = 100.dp, cardHeight = 120.dp,
                            cornerRadius = 12.dp, landscape = false, showLabels = false,
                            tagPrefix = prefix, browseActionLabel = label)
                    }
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val button = compose.onNodeWithText(label).assertIsEnabled().assertHeightIsAtLeast(48.dp)
        button.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        button.assertIsFocused()
        compose.mainClock.advanceTimeBy(350)
        val bounds = button.getUnclippedBoundsInRoot()
        val text = compose.onNodeWithText(label, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Browse label is complete", layouts.isNotEmpty() && layouts.all {
            !it.hasVisualOverflow && it.lineCount == 1 && !it.isLineEllipsized(0)
        })
        val textBounds = text.getUnclippedBoundsInRoot()
        assertTrue("Browse label stays in the optical fill", textBounds.top >= bounds.top + 5.dp &&
            textBounds.bottom <= bounds.bottom - 5.dp)
        val focused = button.captureToImage().asAndroidBitmap()
        // Clearing root focus can automatically re-enter the first control,
        // which is now this left-aligned Browse button. Compare two real states.
        val otherControl = compose.onNodeWithTag("${prefix}_tab_213")
        otherControl.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        otherControl.assertIsFocused()
        compose.mainClock.advanceTimeBy(350)
        button.assertIsNotFocused()
        val normal = button.captureToImage().asAndroidBitmap()
        assertEquals("Focus never changes control bounds", bounds, button.getUnclippedBoundsInRoot())
        assertEquals(focused.width, normal.width)
        assertEquals(focused.height, normal.height)
        val d = physicalDensity
        fun delta(x: Int, y: Int): Float {
            val a = focused.getPixel(x, y); val b = normal.getPixel(x, y)
            return max(abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)),
                max(abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)),
                    abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b)))) / 255f
        }
        val ivory = KinnoPetrol.Ivory.toArgb()
        val rgb = intArrayOf(16, 8, 0)
        fun strokeCoverage(x: Int, y: Int): Double {
            val base = normal.getPixel(x, y)
            val result = focused.getPixel(x, y)
            // Recover the fraction of this pixel covered by the ivory focus stroke:
            // result = base + coverage * (ivory - base). The resting specular highlight
            // makes equal-width strokes produce different raw deltas on the top and sides.
            var projected = 0
            var full = 0
            for (shift in rgb) {
                val resting = (base ushr shift) and 255
                val change = ((result ushr shift) and 255) - resting
                val span = ((ivory ushr shift) and 255) - resting
                projected += change * span
                full += span * span
            }
            return if (full == 0) 0.0 else (projected.toDouble() / full).coerceIn(0.0, 1.0)
        }
        val capBand = 0 until ceil(6 * d).toInt()
        val topBand = 0 until ceil(15 * d).toInt()
        val left = capBand.sumOf { strokeCoverage(it, focused.height / 2) }
        val right = capBand.sumOf { strokeCoverage(focused.width - 1 - it, focused.height / 2) }
        val top = topBand.sumOf { strokeCoverage(focused.width / 2, it) }
        saveProof("$prefix-font$fontScale-focused", focused)
        saveProof("$prefix-font$fontScale-normal", normal)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("browse_pixel_diagnostic", "label=$label density=$d image=${focused.width}x${focused.height} top=$top left=$left right=$right sameBitmap=${focused === normal}")
        })
        assertTrue("Focus outline is visible", topBand.sumOf { delta(focused.width / 2, it).toDouble() } > 0.5)
        assertEquals("The top stroke has the requested physical width", 1.25 * d, top, 0.40)
        assertTrue("Left cap retains the full stroke rather than a clipped half", left / top in 0.72..1.35)
        assertTrue("Right cap retains the full stroke rather than a clipped half", right / top in 0.72..1.35)
        // The 48dp remote target extends past the plate and can include pixels of
        // the next chip. Check corners at the actual painted cap of this control.
        val plateTop = topBand.first { strokeCoverage(focused.width / 2, it) > .25 }
        for (x in listOf(0, focused.width - 1)) for (y in listOf(plateTop, focused.height - 1 - plateTop)) {
            assertEquals("The rounded focus leaves the outside corner clear", normal.getPixel(x, y), focused.getPixel(x, y))
        }
        val corner = (0 until ceil(40 * d).toInt().coerceAtMost(focused.width)).flatMap { x ->
            (0 until ceil(24 * d).toInt().coerceAtMost(focused.height)).map { y -> delta(x, y) }
        }
        assertTrue("Curved focus edges retain partial pixel coverage", corner.any { it in 0.03f..0.7f })
    }

    private fun saveProof(name: String, image: Bitmap) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.cacheDir, "kinno-browse-edge-proof").apply { mkdirs() }
        val file = File(directory, "$name.png")
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        instrumentation.sendStatus(0, Bundle().apply { putString("kinno_browse_edge_image", file.absolutePath) })
    }
}
