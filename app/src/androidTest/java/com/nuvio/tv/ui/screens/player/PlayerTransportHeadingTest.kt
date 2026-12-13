package com.nuvio.tv.ui.screens.player

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlayerTransportHeadingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun compactHeadingFitsTheSeriesEpisodeAndBadgesOnOneLine() {
        val code = compose.activity.getString(R.string.player_compact_season_episode, 1, 1)
        compose.setContent {
            NuvioTheme {
                PlayerTransportHeading(
                    uiState = PlayerUiState(
                        title = "The Body", currentSeason = 1, currentEpisode = 1,
                        currentEpisodeTitle = "Episode name",
                    ),
                    badges = listOf(StreamBadge("1080p"), StreamBadge("English")),
                    modifier = Modifier.width(600.dp),
                    compact = true,
                )
            }
        }
        val items = listOf("The Body", code, "1080p", "English").map {
            val node = compose.onNodeWithText(it).assertIsDisplayed()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
            bounds to bounds.top + layouts.single().firstBaseline
        }
        items.zipWithNext().forEach { (first, second) ->
            assertTrue(first.first.right <= second.first.left)
            assertEquals(first.second, second.second, 1f)
        }
        compose.onNodeWithText("Episode name", substring = true).assertDoesNotExist()
    }

    @Test fun episodeDetailAndBadgesShareARowBelowTheTitle() {
        val title = "The Last Kingdom"
        val name = "Northumbria"
        val code = compose.activity.getString(R.string.player_compact_season_episode, 1, 2)
        val labels = listOf("4K", "HDR", "Atmos", "TV-MA")
        compose.setContent {
            NuvioTheme {
                PlayerTransportHeading(PlayerUiState(title = "Source title", contentName = title, currentSeason = 1,
                    currentEpisode = 2, currentEpisodeTitle = name), labels.map { StreamBadge(it) }, Modifier.width(600.dp))
            }
        }
        val heading = compose.onNodeWithText(title).fetchSemanticsNode().boundsInRoot
        val detail = compose.onNodeWithText("$code · $name").fetchSemanticsNode().boundsInRoot
        assertTrue(heading.bottom <= detail.top)
        for (label in labels) {
            val badge = compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(badge.left >= detail.right)
            assertEquals(detail.center.y, badge.center.y, 1f)
        }
    }

    @Test fun largerTextMovesBadgesOntoAnotherLine() {
        val name = "The road to the northern kingdom"
        val code = compose.activity.getString(R.string.player_compact_season_episode, 1, 2)
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    PlayerTransportHeading(PlayerUiState(title = "The Last Kingdom", currentSeason = 1,
                        currentEpisode = 2, currentEpisodeTitle = name),
                        listOf(StreamBadge("4K"), StreamBadge("Atmos")), Modifier.width(260.dp))
                }
            }
        }
        val detail = compose.onNodeWithText("$code · $name").fetchSemanticsNode().boundsInRoot
        val badge = compose.onNodeWithText("4K").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(badge.top >= detail.bottom)
        compose.onNodeWithText("Atmos").assertIsDisplayed()
    }

    @Test fun absoluteEpisodeHasItsSeriesTitleAndEpisodeNumberWithoutASeason() {
        val code = compose.activity.getString(R.string.ratings_episode_label, 7)
        compose.setContent {
            NuvioTheme {
                PlayerTransportHeading(PlayerUiState(title = "Source stream", contentName = "The Last Kingdom",
                    contentType = "series", currentEpisode = 7, currentEpisodeTitle = "Northumbria"), emptyList())
            }
        }
        compose.onNodeWithText("The Last Kingdom").assertIsDisplayed()
        compose.onNodeWithText("$code · Northumbria").assertIsDisplayed()
    }
}
