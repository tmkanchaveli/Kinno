@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.nuvioCardDepth
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardDepthSettingTest {
    @get:Rule val compose = createComposeRule()

    @Test @SdkSuppress(minSdkVersion = 26)
    fun remoteSwitchAppliesTheStandardEdgeToLightAndDarkCards() {
        val enabled = mutableStateOf(false)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            val input = LocalInputModeManager.current
            LaunchedEffect(Unit) { input.requestInputMode(InputMode.Keyboard) }
            NuvioTheme {
                Row {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        LayoutPosterCardSection(LayoutSettingsUiState(cardDepthEnabled = enabled.value)) { event ->
                            if (event is LayoutSettingsEvent.SetCardDepthEnabled) enabled.value = event.enabled
                        }
                    }
                    Column {
                        listOf(Color.DarkGray, Color.LightGray).forEachIndexed { index, color ->
                            Box(Modifier.testTag("sample-$index").size(80.dp).background(color)
                                .nuvioCardDepth(RectangleShape, enabled.value))
                        }
                    }
                }
            }
        }

        val toggle = compose.onNode(hasText(context.getString(R.string.settings_card_depth_title)) and hasClickAction())
        toggle.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        toggle.assertIsFocused().assertIsOff()
        fun sheen(index: Int): Float {
            val pixels = compose.onNodeWithTag("sample-$index").captureToImage().toPixelMap()
            val center = pixels.width / 2
            return pixels[center, pixels.height / 20].red - pixels[center, pixels.height / 2].red
        }
        for (index in 0..1) assertEquals(0f, sheen(index), 0.005f)
        toggle.performKeyInput { pressKey(Key.DirectionCenter) }
        toggle.assertIsFocused().assertIsOn()
        for (index in 0..1) assertTrue("Card $index should have a lit upper edge", sheen(index) > 0.01f)
        toggle.performKeyInput { pressKey(Key.DirectionCenter) }
        toggle.assertIsFocused().assertIsOff()
        for (index in 0..1) assertEquals(0f, sheen(index), 0.005f)
    }
}
