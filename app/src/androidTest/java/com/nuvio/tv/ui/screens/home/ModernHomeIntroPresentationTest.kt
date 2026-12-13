@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic text only: no profile, account, artwork or playback side effects. */
@RunWith(AndroidJUnit4::class)
class ModernHomeIntroPresentationTest {
    @get:Rule val compose = createComposeRule()

    private val synopsis = "A deliberately long programme description preserves the factual summary while " +
        "keeping the browsing surface concise. ".repeat(12)

    private fun render() {
        val preview = HeroPreview(
            title = "A quiet programme title", logo = null, description = synopsis,
            contentTypeText = "S1 E2", isSeries = true, yearText = "2026",
            secondaryHighlightText = "57m left", imdbText = null,
            genres = listOf("Drama").asStable(), poster = null, backdrop = null, imageUrl = null,
        )
        compose.setContent {
            NuvioTheme {
                HeroTitleBlock({ preview }, portraitMode = false, showImdbRatings = false,
                    plainTitle = true,
                    actions = { ModernHeroActions({}, {}, {}) },
                    modifier = Modifier.width(360.dp).height(220.dp))
            }
        }
    }

    @Test fun expandedIntroShowsTitleMetadataAndLeavesViewingProgressOnTheCard() {
        render()
        compose.onNodeWithText("A quiet programme title").assertIsDisplayed()
        compose.onNodeWithText("2026", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Drama", substring = true).assertIsDisplayed()
        compose.onNodeWithText("S1 E2", substring = true).assertDoesNotExist()
        compose.onNodeWithText("57m left", substring = true).assertDoesNotExist()
    }

    @Test fun expandedSynopsisUsesAtMostTwoCompleteLines() {
        render()
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(synopsis).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("Synopsis must have a measurable text layout", results.isNotEmpty())
        assertTrue("Expanded synopsis must stay within two lines", results.all { it.lineCount <= 2 })
    }

    @Test fun realHeroActionsDispatchOnceAndDownReturnsToContent() {
        var resumes = 0
        var details = 0
        var enters = 0
        lateinit var inputMode: InputModeManager
        fun assertCounts(phase: String, expectedResumes: Int, expectedDetails: Int, expectedEnters: Int) {
            compose.runOnIdle {
                assertEquals("$phase: resume callbacks", expectedResumes, resumes)
                assertEquals("$phase: details callbacks", expectedDetails, details)
                assertEquals("$phase: enter-content callbacks", expectedEnters, enters)
            }
        }
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NuvioTheme { ModernHeroActions({ resumes++ }, { details++ }, { enters++ }) }
        }
        val primary = compose.onNodeWithTag("hero_primary_action").assertHeightIsAtLeast(48.dp)
        primary.performTouchInput { click() }
        assertCounts("Primary pointer activation", 1, 0, 0)
        compose.onNodeWithTag("hero_details_action").assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        assertCounts("Details pointer activation", 1, 1, 0)
        compose.runOnIdle {
            assertTrue("Remote phase must enter keyboard input mode", inputMode.requestInputMode(InputMode.Keyboard))
        }
        primary.performSemanticsAction(SemanticsActions.RequestFocus) {
            assertTrue("Primary action must accept focus before remote input", it())
        }
        primary.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        assertCounts("Primary remote activation", 2, 1, 0)
        primary.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        assertCounts("Remote Down enters content", 2, 1, 1)
    }
}
