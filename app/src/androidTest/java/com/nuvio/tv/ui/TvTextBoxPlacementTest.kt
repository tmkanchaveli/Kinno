package com.nuvio.tv.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.search.SearchInputField
import com.nuvio.tv.ui.screens.settings.SettingsRailButton
import com.nuvio.tv.ui.theme.NuvioTheme
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvTextBoxPlacementTest {
    @get:Rule val compose = createComposeRule()

    @Test fun discoverInkIsCenteredInsideItsVisibleButtonAtBothLargeFontScales() {
        val scale = mutableStateOf(1.5f)
        val discover = FocusRequester()
        val mic = FocusRequester()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale.value)) {
                NuvioTheme {
                    SearchInputField(query = "", canMoveToResults = false, voiceFocusRequester = mic,
                        searchFocusRequester = remember { FocusRequester() }, onQueryChanged = {}, onSubmit = {},
                        showVoiceSearch = true, isVoiceListening = false, voiceRmsLevel = 0f, onVoiceSearch = {},
                        onMoveToResults = {}, onOpenDiscover = {}, discoverFocusRequester = discover,
                        showDiscoverButton = true, keyboardController = null, clearHistoryFocusRequester = null)
                }
            }
        }
        for (fontScale in listOf(1.5f, 2f)) {
            compose.runOnIdle { scale.value = fontScale }
            for (target in listOf(mic, discover)) {
                compose.runOnIdle { check(target.requestFocus()) }
                val pixels = compose.onNodeWithText(context.getString(R.string.discover_title)).captureToImage().toPixelMap()
                var left = pixels.width
                var top = pixels.height
                var right = -1
                var bottom = -1
                // Exclude the outline and its rounded corners from the glyph measurement.
                for (y in 8 until pixels.height - 8) {
                    for (x in 12 until pixels.width - 12) {
                        val ink = pixels[x, y]
                        if (ink.red > .72f && ink.green > .72f && ink.blue > .72f) {
                            left = minOf(left, x)
                            top = minOf(top, y)
                            right = maxOf(right, x)
                            bottom = maxOf(bottom, y)
                        }
                    }
                }
                val end = pixels.width - 1 - right
                val below = pixels.height - 1 - bottom
                val details = "scale=$fontScale, size=${pixels.width}x${pixels.height}, insets=$left,$top,$end,$below"
                assertTrue(details, right > left && bottom > top)
                assertTrue(details, abs(top - below) <= 6 && abs(left - end) <= 6)
            }
        }
    }

    @Test fun longFrenchAndArabicRailLabelsStayInsideTheCardAndClearItsIcons() {
        val locale = mutableStateOf(Locale.FRENCH)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            val configuration = Configuration(context.resources.configuration).apply { setLocale(locale.value) }
            val localized = context.createConfigurationContext(configuration)
            val title = localized.getString(R.string.settings_content_discovery)
            val direction = if (locale.value.language == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f), LocalLayoutDirection provides direction) {
                NuvioTheme {
                    Column {
                        SettingsRailButton(title, true, {}, Modifier.width(272.dp).testTag("card"), icon = Icons.Default.Explore)
                    }
                }
            }
        }
        for (language in listOf(Locale.FRENCH, Locale.forLanguageTag("ar"))) {
            compose.runOnIdle { locale.value = language }
            val text = compose.onNodeWithTag("settings_rail_label", useUnmergedTree = true)
            val card = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
            val label = text.fetchSemanticsNode().boundsInRoot
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse("clipped $language", layout.hasVisualOverflow)
            assertFalse("ellipsized $language", layout.isLineEllipsized(layout.lineCount - 1))
            if (language == Locale.FRENCH) assertTrue("expected a wrapped French label", layout.lineCount == 2)
            assertTrue("vertical inset $language $card $label", label.top - card.top >= 11 && card.bottom - label.bottom >= 11)
            val icon = compose.onNodeWithTag("settings_rail_icon", true).fetchSemanticsNode().boundsInRoot
            val arrow = compose.onNodeWithTag("settings_rail_chevron", true).fetchSemanticsNode().boundsInRoot
            if (language == Locale.FRENCH) {
                assertTrue(icon.right < label.left && label.right < arrow.left)
            } else {
                assertTrue(arrow.right < label.left && label.right < icon.left)
            }
        }
    }
}
