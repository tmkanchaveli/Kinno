@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.components.HeroCarousel
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeFocusLegibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bannerShowsOneActionAndDownLeavesTheBannerInOnePress() {
        val items = listOf("First", "Second").map { name ->
            MetaPreview(id = name, type = ContentType.MOVIE, name = name, poster = null,
                posterShape = PosterShape.POSTER, background = null, logo = null,
                description = null, releaseInfo = null, imdbRating = null, genres = emptyList())
        }.asStable()
        val details = InstrumentationRegistry.getInstrumentation().targetContext
            .getString(R.string.cw_action_go_to_details)
        val focus = FocusRequester()
        lateinit var input: InputModeManager
        val opened = mutableListOf<String>()
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                Column {
                    HeroCarousel(items, onItemClick = { opened += it.name }, focusRequester = focus,
                        showBackdrop = false, modifier = Modifier.requiredSize(720.dp, 300.dp).testTag("hero"))
                    Box(Modifier.size(64.dp).testTag("posters").focusable())
                }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
        val hero = compose.onNodeWithTag("hero")
        val action = compose.onNodeWithText(details, useUnmergedTree = true)
        hero.assertIsFocused()
        action.assertIsDisplayed()
        hero.performKeyInput { pressKey(Key.DirectionRight) }
        hero.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf("Second"), opened) }
        hero.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("posters").assertIsFocused()
        action.assertDoesNotExist()
    }

    @Test fun compactHeroKeepsTheWholeTitleAndItsFactsInTheReservedBand() {
        val title = "Percy Jackson and the Olympians"
        val preview = HeroPreview(title, logo = null, description = null, contentTypeText = "Series",
            yearText = "2023", imdbText = null, genres = StableList(), poster = null,
            backdrop = null, imageUrl = null)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                NuvioTheme {
                    CompactHeroTitleBlock({ preview }, Modifier.requiredSize(340.dp, 115.dp))
                }
            }
        }
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertEquals(2, layout.single().lineCount)
        assertFalse(layout.single().isLineEllipsized(1))
        compose.onNodeWithText("Series • 2023").assertIsDisplayed()
    }
}
