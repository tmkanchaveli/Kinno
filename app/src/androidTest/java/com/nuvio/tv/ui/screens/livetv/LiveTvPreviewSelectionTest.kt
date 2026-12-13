@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Stable action callbacks must target the current channel without a preview-wide read. */
@RunWith(AndroidJUnit4::class)
class LiveTvPreviewSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun programmeFocusAndDetailsSurviveExpiryOfAnEarlierRow() {
        val channel = LiveTvChannel("station", "Station", "https://fixture.invalid")
        val programmes = listOf(
            LiveTvProgram("First", 0, 10),
            LiveTvProgram("Reading", 10, 20, description = "Selected description"),
            LiveTvProgram("Later", 20, 30, description = "Next description"),
        )
        val now = mutableStateOf(5L)
        compose.setContent { NuvioTheme { ChannelGuide(channel, programmes, now.value, false, {}, {}) } }
        compose.onNodeWithText("Reading").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("Selected description").assertExists()
        compose.runOnIdle { now.value = 10L }
        compose.onNodeWithText("First").assertDoesNotExist()
        compose.onNode(hasText("Reading") and isFocused()).assertExists()
        compose.onNodeWithText("Selected description").assertExists()
        compose.runOnIdle { now.value = 20L }
        compose.onNodeWithText("Next description").assertExists()
    }

    @Test fun selectionUpdatesMetadataAndActionsUseLatestChannelWithoutChangingTheirBounds() {
        val first = LiveTvChannel("first", "First channel", "https://example.invalid/first")
        val second = LiveTvChannel("second", "Second channel", "https://example.invalid/second")
        val selection = mutableStateOf<LiveTvChannel?>(first)
        val favorites = mutableStateOf(emptySet<String>())
        val busy = mutableStateOf(false)
        val watched = mutableListOf<String>()
        val favorited = mutableListOf<String>()
        var guideOpens = 0
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val watchLabel = context.getString(R.string.livetv_watch)
        val addLabel = context.getString(R.string.livetv_favorite_add)
        val removeLabel = context.getString(R.string.livetv_favorite_remove)
        val guideLabel = context.getString(R.string.livetv_guide)
        val programs = mapOf(
            first.id to listOf(LiveTvProgram("First programme", 1_000L, 100_000L)),
            second.id to listOf(LiveTvProgram("Second programme", 1_000L, 100_000L)),
        )
        compose.setContent {
            NuvioTheme {
                SelectedProgrammePreview(selection, programs, favorites.value, busy.value, 20_000L,
                    modifier = Modifier.width(700.dp), onGroups = {},
                    onWatch = { watched += it.id }, onFavorite = { favorited += it.id },
                    onGuide = { guideOpens++ })
            }
        }
        compose.onNodeWithText("First programme").assertExists()
        compose.onNodeWithText(addLabel).assertExists()
        val initialBounds = listOf(watchLabel, addLabel, guideLabel).map {
            compose.onNodeWithText(it).assertWidthIsEqualTo(156.dp).assertHeightIsEqualTo(48.dp)
                .fetchSemanticsNode().boundsInRoot
        }
        // The action labels/enabled state are identical; callbacks must still use second.
        compose.runOnIdle { selection.value = second }
        compose.onNodeWithText("Second programme").assertExists()
        compose.onNodeWithText("First programme").assertDoesNotExist()
        listOf(watchLabel, addLabel, guideLabel).forEachIndexed { index, label ->
            assertEquals(initialBounds[index], compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot)
        }
        compose.onNodeWithText(watchLabel).performTouchInput { click() }
        compose.onNodeWithText(addLabel).performClick()
        compose.onNodeWithText(guideLabel).performClick()
        compose.runOnIdle {
            assertEquals(listOf(second.id), watched)
            assertEquals(listOf(second.id), favorited)
            assertEquals(1, guideOpens)
            selection.value = first
            favorites.value = setOf(first.id)
        }
        compose.onNodeWithText(removeLabel).assertExists().performClick()
        compose.runOnIdle {
            assertEquals(listOf(second.id, first.id), favorited)
            busy.value = true
        }
        compose.onNodeWithText(watchLabel).assertIsNotEnabled()
        compose.onNodeWithText(removeLabel).assertIsNotEnabled()
        compose.onNodeWithText(guideLabel).assertIsEnabled()
    }
}
