@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.sports

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.core.sports.SportsKind
import com.nuvio.tv.core.sports.SportsPreferences
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SportsPreferencesEditorTest {
    @get:Rule val compose = createComposeRule()

    @Test fun browseAllOpensWithoutSelectingOrSavingInterests() {
        var browsed = 0
        var saved = 0
        compose.setContent { NuvioTheme {
            SportsPreferencesEditor(SportsPreferences(), false, false, onSave = { saved++ }, onBrowseAll = { browsed++ })
        } }
        compose.onNodeWithTag("sports_save").assertDoesNotExist()
        compose.onNodeWithTag("sports_browse_all").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, browsed); assertEquals(0, saved) }
    }

    @Test fun downAlwaysReachesTheAvailableActionEvenAfterRemovingTheLastSport() {
        var browsed = 0
        var saved: SportsPreferences? = null
        lateinit var input: InputModeManager
        compose.setContent { NuvioTheme {
            input = LocalInputModeManager.current
            SportsPreferencesEditor(SportsPreferences(), false, false, onSave = { saved = it }, onBrowseAll = { browsed++ })
        } }
        compose.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        val soccer = compose.onNodeWithTag("sports_choice_Soccer")
        val browse = compose.onNodeWithTag("sports_browse_all")
        val next = compose.onNodeWithTag("sports_save")
        fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
        soccer.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        press(Key.DirectionDown)
        browse.assertIsFocused().assertIsEnabled()
        press(Key.DirectionUp)
        soccer.assertIsFocused()
        press(Key.DirectionCenter)
        soccer.assertIsSelected()
        press(Key.DirectionDown)
        next.assertIsFocused().assertIsEnabled()
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(setOf(SportsKind.Soccer), saved?.sports) }
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        soccer.assertIsNotSelected()
        press(Key.DirectionDown)
        browse.assertIsFocused()
        press(Key.DirectionCenter)
        compose.runOnIdle { assertEquals(1, browsed) }
    }

    @Test fun sportLabelsAndSelectedCheckFitAtDoubleTextSize() {
        compose.setContent { NuvioTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SportsPreferencesEditor(SportsPreferences(sports = setOf(SportsKind.F1)), false, false, {}, onBrowseAll = {})
            }
        } }
        for (label in listOf("Soccer", "Formula 1", "UFC")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertFalse("$label should fit at 2×", layouts.single().hasVisualOverflow)
            assertFalse("$label should be complete at 2×", layouts.single().isLineEllipsized(0))
        }
        compose.onNodeWithTag("sports_choice_F1").assertIsSelected().assertHeightIsAtLeast(48.dp)
    }

    @Test fun sportChoicesAndFooterKeepCenteredContentCompleteTextAndFullTargets() {
        var saving by mutableStateOf(false)
        var saves = 0
        var density = 1f
        compose.setContent {
            density = LocalDensity.current.density
            NuvioTheme {
                SportsPreferencesEditor(SportsPreferences(sports = setOf(SportsKind.F1)), saving, false,
                    onSave = { saves++ }, onCancel = {})
            }
        }
        val tags = SportsKind.entries.map { "sports_choice_${it.name}" } + listOf("sports_save", "sports_cancel")
        fun assertCentered(tag: String) {
            val button = compose.onNodeWithTag(tag).assertWidthIsEqualTo(156.dp).assertHeightIsEqualTo(48.dp)
                .fetchSemanticsNode().boundsInRoot
            val content = compose.onNode(hasTestTag("sports_action_content") and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals("$tag horizontal content center", button.center.x, content.center.x, density * 0.5f)
            assertEquals("$tag vertical content center", button.center.y, content.center.y, density * 0.5f)
            val text = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            val bounds = text.fetchSemanticsNode().boundsInRoot
            assertTrue("$tag text fits the38dp optical surface",
                bounds.top >= button.top + 5 * density && bounds.bottom <= button.bottom - 5 * density)
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("$tag text must remain complete", layouts.isNotEmpty() && layouts.all {
                it.lineCount == 1 && !it.hasVisualOverflow && !it.isLineEllipsized(0)
            })
        }
        tags.forEach(::assertCentered)
        compose.onNodeWithTag("sports_choice_UFC").performTouchInput { click() }
        compose.onNodeWithTag("sports_choice_UFC").assertIsSelected()
        assertCentered("sports_choice_UFC")
        compose.onNodeWithTag("sports_save").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, saves); saving = true }
        tags.forEach { tag -> compose.onNodeWithTag(tag).assertIsNotEnabled(); assertCentered(tag) }
        compose.onNodeWithTag("sports_save").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, saves) }
    }

    @Test fun firstRunHasNoGuessedInterestsAndFirstTouchSavesOnlyExplicitChoices() {
        var saved: SportsPreferences? = null
        compose.setContent {
            NuvioTheme { SportsPreferencesEditor(SportsPreferences(), false, false, { saved = it }) }
        }
        SportsKind.entries.forEach { compose.onNodeWithTag("sports_choice_${it.name}").assertIsNotSelected() }
        compose.onNodeWithTag("sports_save").assertIsNotEnabled()
        compose.onNodeWithTag("sports_choice_F1").performTouchInput { click() }
        compose.onNodeWithTag("sports_choice_F1").assertIsSelected()
        compose.onNodeWithTag("sports_choice_UFC").performTouchInput { click() }
        compose.onNodeWithTag("sports_save").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(setOf(SportsKind.F1, SportsKind.UFC), saved?.sports)
            assertTrue(saved!!.soccerLeagueIds.isEmpty())
            assertTrue(saved!!.soccerTeamIds.isEmpty())
            assertTrue(saved!!.completed)
        }
    }

    @Test fun replacingProfilePreferencesDropsOldDraftAndEditingCanRemoveAChoice() {
        var initial by mutableStateOf(SportsPreferences(true, setOf(SportsKind.F1)))
        var saved: SportsPreferences? = null
        compose.setContent {
            NuvioTheme { SportsPreferencesEditor(initial, false, false, { saved = it }, onCancel = {}) }
        }
        compose.onNodeWithTag("sports_choice_F1").assertIsSelected()
        compose.onNodeWithTag("sports_choice_UFC").performTouchInput { click() }
        compose.runOnIdle { initial = SportsPreferences(true, setOf(SportsKind.UFC)) }
        compose.onNodeWithTag("sports_choice_F1").assertIsNotSelected()
        compose.onNodeWithTag("sports_choice_UFC").assertIsSelected()
        compose.onNodeWithTag("sports_choice_UFC").performClick()
        compose.onNodeWithTag("sports_save").assertIsNotEnabled()
        compose.onNodeWithTag("sports_choice_F1").performClick()
        compose.onNodeWithTag("sports_save").performClick()
        compose.runOnIdle { assertEquals(setOf(SportsKind.F1), saved?.sports) }
    }
}
