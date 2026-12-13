@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.sports

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SportsReferenceLayoutTest {
    @get:Rule val compose = createComposeRule()
    @Test fun fixtureCardsKeepStableGeometryAtNormalText() = cards(1f, LayoutDirection.Ltr)
    @Test fun fixtureCardsGrowAtMaximumTextAndRtl() = cards(2f, LayoutDirection.Rtl)
    private fun cards(scale: Float, direction: LayoutDirection) {
        val team = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Team, "team"), "Coventry City")
        val other = team.copy(key = team.key.copy(id = "other"), name = "Ipswich Town")
        val competition = team.copy(key = team.key.copy(kind = SportsEntityKind.Competition), name = "Test League")
        val fixture = SportsFixture("test", SportsKind.Soccer, "Test match", competition, null, null, false,
            SportsFixtureStatus.Scheduled, participants = listOf(SportsParticipant(team), SportsParticipant(other)))
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale), LocalLayoutDirection provides direction) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SportsHubMatchCard(fixture, {}, Modifier.testTag("match"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SportsHubEntityCard(team, {}, Modifier.width(87.dp * scale).height(64.dp * scale).testTag("team"))
                        SportsHubEntityCard(competition, {}, Modifier.width(87.dp * scale).height(64.dp * scale).testTag("league"))
                    }
                }
            }
        } }
        compose.onNodeWithTag("match").assertWidthIsEqualTo(224.dp * scale).assertHeightIsEqualTo(165.dp * scale)
            .assertHasClickAction()
        val versus = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.sports_hub_versus)
        val title = compose.onNodeWithText(fixture.hubDisplayTitle(versus), useUnmergedTree = true)
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        title.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertFalse("Both team names stay legible on the fixture card", layout.single().hasVisualOverflow)
        listOf("team", "league").forEach {
            compose.onNodeWithTag(it).assertWidthIsEqualTo(87.dp * scale).assertHeightIsEqualTo(64.dp * scale)
                .assertHasClickAction()
        }
    }
    @Test fun eachSectionKeepsOneNamedAddButtonAndShowsItsFirstLateFollow() {
        val scroll = SportsDashboardScrollState()
        val team = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Team, "team"), "North Team")
        val league = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Competition, "league"), "North League")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val addTeam = context.getString(R.string.sports_hub_add_team)
        val addLeague = context.getString(R.string.sports_hub_add_league)
        var hub by mutableStateOf(SportsHubState(day = LocalDate.of(2026, 11, 17)))
        var searches = 0
        compose.setContent { NuvioTheme {
            SportsHubDashboard(hub, SportsBrowseResult(), SportsPreferences(true, setOf(SportsKind.Soccer)), false,
                remember { FocusRequester() }, remember { SportsHubFocusState() }, scroll, null, {}, {}, { searches++ }, {}, {}, {}, {}, {}, {},
                onGuide = {}, modifier = Modifier.width(900.dp).height(440.dp))
        } }
        fun checkActions() {
            for ((tag, label) in listOf("sports_add_Team" to addTeam, "sports_add_Competition" to addLeague)) {
                compose.onAllNodes(hasContentDescription(label) and hasClickAction()).assertCountEquals(1)
                compose.onAllNodesWithText(label, useUnmergedTree = true).assertCountEquals(0)
                compose.onNodeWithTag(tag).assertIsDisplayed().assertContentDescriptionEquals(label)
                    .assertHasClickAction().performClick()
            }
        }
        checkActions()
        compose.runOnIdle {
            assertEquals(2, searches)
            hub = hub.copy(followedTeams = listOf(team), followedCompetitions = listOf(league))
        }
        for (entity in listOf(team, league)) {
            compose.onNodeWithTag("sports_entity_${entity.key.storageKey}").assertIsDisplayed()
        }
        checkActions()
        compose.runOnIdle {
            assertEquals(4, searches)
            assertEquals(0, scroll.teams.firstVisibleItemIndex)
            assertEquals(0, scroll.leagues.firstVisibleItemIndex)
        }
    }
}
