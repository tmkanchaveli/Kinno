package com.nuvio.tv.ui.screens.sports

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.core.livetv.LiveTvSettings
import com.nuvio.tv.core.livetv.LiveTvSource
import com.nuvio.tv.core.livetv.LiveTvSourceType
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.sports.*
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Sports presentation/navigation with synthetic public metadata and inert playback callbacks. */
@RunWith(AndroidJUnit4::class)
class SportsHubNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun separateGuideOpensTimedFixtureAndReturnsToSameKickoffThenGuideButton() {
        val fixture = launch()
        val noon = DAY.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        compose.runOnIdle {
            fixture.updateHub { it.copy(fixtures = listOf(
                MATCH_ONE.copy(startMillis = noon, timeConfirmed = true, participants = emptyList()),
                MATCH_TWO.copy(startMillis = noon, timeConfirmed = true, participants = emptyList()))) }
        }
        val opener = compose.onNodeWithTag("sports_hub_guide")
        focus(fixture, opener)
        opener.performKeyInput { pressKey(Key.DirectionCenter) }
        val grid = compose.onNodeWithTag("timeline_grid")
        waitFocused(grid)
        grid.performKeyInput { pressKey(Key.DirectionDown) }
        grid.assertContentDescriptionContains(MATCH_TWO.title, substring = true)
        val screen = compose.onNodeWithTag("sports_timeline_guide").captureToImage().asAndroidBitmap()
        compose.activity.cacheDir.resolve("kinno-sports-guide-proof.png").outputStream().use {
            assertTrue(screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        grid.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_fixture_back"))
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(grid)
        grid.assertContentDescriptionContains(MATCH_TWO.title, substring = true)
        assertTrue(fixture.plays.isEmpty())
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(opener)
    }

    @Test fun unconfirmedFixturesStayOnDashboardWithAnExplanationInGuide() {
        val fixture = launch()
        val opener = compose.onNodeWithTag("sports_hub_guide")
        focus(fixture, opener)
        opener.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText(compose.activity.getString(R.string.sports_hub_time_tbc), substring = true).assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(opener)
        compose.onNodeWithTag("sports_fixture_${MATCH_ONE.id}").assertExists()
    }

    @Test fun dashboardTargetsStayFullSizeAndBackReturnsToTheSameSecondCardOnlyOnce() {
        val fixture = launch()
        listOf("sports_hub_search", "sports_hub_manage", "sports_day_previous", "sports_day_next").forEach {
            compose.onNodeWithTag(it).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertHasClickAction()
        }
        val first = compose.onNodeWithTag("sports_fixture_${MATCH_ONE.id}")
        val second = compose.onNodeWithTag("sports_fixture_${MATCH_TWO.id}")
        first.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        second.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val secondBounds = second.fetchSemanticsNode().boundsInRoot
        focus(fixture, first)
        first.performKeyInput { pressKey(Key.DirectionRight) }
        waitFocused(second)
        val focusedSecondBounds = second.fetchSemanticsNode().boundsInRoot
        assertEquals("Focus must not scale the card", secondBounds.size, focusedSecondBounds.size)
        assertTrue(fixture.plays.isEmpty())
        assertTrue(fixture.entities.isEmpty())
        second.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_fixture_back"))
        assertTrue(fixture.plays.isEmpty())
        // A fallback header focus must not replace the explicit origin owned by this Back.
        headerFocus(fixture)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(compose.onNodeWithTag("sports_fixture_${MATCH_TWO.id}"))
        compose.onAllNodesWithTag("sports_fixture_back").assertCountEquals(0)
        assertEquals(focusedSecondBounds, compose.onNodeWithTag("sports_fixture_${MATCH_TWO.id}").fetchSemanticsNode().boundsInRoot)

        headerFocus(fixture)
        compose.runOnIdle { fixture.active.value = false }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { fixture.active.value = true }
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        assertTrue("Ordinary primary-tab return must not activate content", fixture.plays.isEmpty())
    }

    @Test fun groupedSearchFocusAndHoverOnlyHighlightThenExplicitSelectionReturnsToItsStableRow() {
        val fixture = launch()
        val search = compose.onNodeWithTag("sports_hub_search")
        focus(fixture, search)
        search.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_search_input"))
        compose.runOnIdle { assertEquals(listOf("synthetic"), fixture.queries) }
        val country = compose.onNodeWithTag("sports_search_${COUNTRY.key.storageKey}")
        focus(fixture, country)
        country.assertIsFocused()
        assertTrue(fixture.entities.isEmpty())
        val teamTag = "sports_search_${TEAM_TWO.key.storageKey}"
        compose.onNodeWithTag("sports_search_results").performScrollToNode(hasTestTag(teamTag))
        val team = compose.onNodeWithTag(teamTag)
        headerFocus(fixture)
        team.performMouseInput { moveTo(center) }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf("synthetic"), fixture.queries)
            assertTrue(fixture.entities.isEmpty())
            assertTrue(fixture.plays.isEmpty())
        }
        focus(fixture, team)
        // The same actual name appears in its result row and the wide-screen preview.
        compose.onAllNodesWithText(TEAM_TWO.name).assertCountEquals(2)
        compose.runOnIdle {
            assertEquals(listOf("synthetic"), fixture.queries)
            assertTrue(fixture.entities.isEmpty())
        }
        team.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_detail_back"))
        assertEquals(listOf(TEAM_TWO.key), fixture.entities)
        headerFocus(fixture)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(compose.onNodeWithTag(teamTag))
        assertEquals(1, fixture.closedDetails)
        assertTrue(fixture.plays.isEmpty())
        headerFocus(fixture)
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(HEADER).assertIsFocused()
    }

    @Test fun detailMonthAndFollowRequireActivationAndSavingRejectsAnotherFollow() {
        val providerScheduledDate = "11/22 - 11:30AM EST"
        val scheduled = MATCH_ONE.copy(statusText = providerScheduledDate)
        val fixture = launch(initialDetail = SportsEntityDetailState(TEAM_ONE, MONTH, fixtures = listOf(scheduled)))
        compose.onNodeWithText(compose.activity.getString(R.string.sports_hub_scheduled), useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onAllNodes(
            hasText(providerScheduledDate, substring = true) or hasContentDescription(providerScheduledDate, substring = true),
            useUnmergedTree = true,
        ).assertCountEquals(0)
        val previous = compose.onNodeWithTag("sports_month_previous")
        val next = compose.onNodeWithTag("sports_month_next")
        val follow = compose.onNodeWithTag("sports_detail_follow")
        listOf(previous, next, follow).forEach { it.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp) }
        focus(fixture, previous)
        assertTrue(fixture.months.isEmpty())
        previous.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(MONTH.minusMonths(1)), fixture.months) }
        focus(fixture, next)
        assertEquals(1, fixture.months.size)
        next.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(MONTH.minusMonths(1), MONTH), fixture.months) }
        headerFocus(fixture)
        follow.performMouseInput { moveTo(center) }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        assertTrue(fixture.follows.isEmpty())
        focus(fixture, follow)
        assertTrue(fixture.follows.isEmpty())
        follow.performKeyInput { pressKey(Key.DirectionCenter) }
        follow.assertIsSelected()
        assertEquals(listOf(TEAM_ONE.key), fixture.follows)
        compose.runOnIdle { fixture.saving.value = true }
        follow.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf(TEAM_ONE.key), fixture.follows)
            assertTrue(fixture.plays.isEmpty())
        }
    }

    @Test fun missingSourceOffersSetupAndReturningToTheSameMatchUsesTheLoadedGuide() {
        val fixture = launch()
        compose.runOnIdle { fixture.state.value = fixture.state.value.copy(live = LiveTvState(ready = true)) }
        val match = compose.onNodeWithTag("sports_fixture_${MATCH_ONE.id}")
        focus(fixture, match)
        match.performKeyInput { pressKey(Key.DirectionCenter) }
        val back = compose.onNodeWithTag("sports_fixture_back")
        waitFocused(back)
        val noMatch = compose.onNodeWithText(compose.activity.getString(R.string.sports_hub_no_watch_match))
        noMatch.assertDoesNotExist()
        val connect = compose.onNodeWithTag("sports_fixture_sources")
        back.performKeyInput { pressKey(Key.DirectionDown) }
        waitFocused(connect)
        connect.assertTextEquals(compose.activity.getString(R.string.sports_connect_live_tv))
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, fixture.sourcesOpened)
            fixture.active.value = false
        }
        headerFocus(fixture)
        compose.runOnIdle {
            val source = LiveTvSource("source", "Fixture", LiveTvSourceType.M3U_URL, "https://example.invalid/playlist")
            fixture.state.value = fixture.state.value.copy(guideTimeMillis = PROGRAM.startMillis + 60_000, live = LiveTvState(ready = true,
                settings = LiveTvSettings(sources = listOf(source)), channels = listOf(CHANNEL),
                programs = mapOf(CHANNEL.id to listOf(PROGRAM))))
            fixture.active.value = true
        }
        waitFocused(back)
        connect.assertDoesNotExist()
        noMatch.assertIsDisplayed()
        val guide = compose.onNodeWithTag("sports_fixture_guide")
        back.performKeyInput { pressKey(Key.DirectionDown) }
        waitFocused(guide)
        guide.performKeyInput { pressKey(Key.DirectionCenter) }
        val grid = compose.onNodeWithTag("timeline_grid")
        waitFocused(grid)
        grid.assertContentDescriptionContains(PROGRAM.title, substring = true)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(guide)
        noMatch.assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(match)
        assertTrue(fixture.plays.isEmpty())
    }

    @Test fun unmatchedFixtureOpensAtCoveredKickoffWithoutTreatingTheFutureAsLive() {
        val fixture = launch()
        val kickoff = DAY.atTime(18, 15).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val source = LiveTvSource("source", "Fixture", LiveTvSourceType.M3U_URL, "https://example.invalid/playlist")
        val other = CHANNEL.copy(id = "second", name = "Second channel")
        val current = LiveTvProgram("Afternoon show", kickoff - 4 * 3_600_000L, kickoff)
        val future = LiveTvProgram("Evening update", kickoff - 5 * 60_000L, kickoff + 55 * 60_000L)
        compose.runOnIdle {
            fixture.updateHub { it.copy(fixtures = listOf(MATCH_ONE.copy(startMillis = kickoff, timeConfirmed = true))) }
            fixture.state.value = fixture.state.value.copy(guideTimeMillis = kickoff - 3 * 3_600_000L,
                live = LiveTvState(ready = true, settings = LiveTvSettings(sources = listOf(source)),
                    channels = listOf(CHANNEL, other), programs = mapOf(CHANNEL.id to listOf(current))))
        }
        val match = compose.onNodeWithTag("sports_fixture_${MATCH_ONE.id}")
        focus(fixture, match)
        match.performKeyInput { pressKey(Key.DirectionCenter) }
        val back = compose.onNodeWithTag("sports_fixture_back")
        waitFocused(back)
        back.performKeyInput { pressKey(Key.DirectionDown) }
        val guide = compose.onNodeWithTag("sports_fixture_guide")
        val grid = compose.onNodeWithTag("timeline_grid")
        waitFocused(guide)
        guide.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(grid)
        // The first channel's coverage ends exactly at kickoff. Stay at the real clock until data arrives.
        grid.assertContentDescriptionContains(current.title, substring = true)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(guide)
        compose.runOnIdle {
            val live = fixture.state.value.live
            fixture.state.value = fixture.state.value.copy(live = live.copy(programs = live.programs + (other.id to listOf(future))))
        }
        guide.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(grid)
        grid.assertContentDescriptionContains(future.title, substring = true)
        grid.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithTag("livetv_programme_dialog").assertIsDisplayed()
        assertTrue(fixture.plays.isEmpty())
    }

    @Test fun competitionOnlyOptionIsLabelledAndOpensOnlyItsLoadedChannel() {
        val fixture = launch()
        compose.runOnIdle { fixture.updateHub { hub ->
            hub.copy(fixtures = listOf(MATCH_TWO.copy(watchOptions = MATCH_TWO.watchOptions.map {
                it.copy(fixtureConfirmed = false)
            })))
        } }
        val match = compose.onNodeWithTag("sports_fixture_${MATCH_TWO.id}")
        focus(fixture, match)
        match.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_fixture_back"))
        compose.onNodeWithText(compose.activity.getString(R.string.sports_hub_possible_channel))
            .performScrollTo().assertIsDisplayed()
        assertTrue(fixture.plays.isEmpty())
        val watch = compose.onNode(hasClickAction() and hasText(compose.activity.getString(R.string.sports_hub_open_channel)))
        focus(fixture, watch)
        watch.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(CHANNEL.id), fixture.plays) }
    }

    @Test fun fixtureWatchNeedsExplicitActivationAndBusyStateBlocksDuplicatePlayback() {
        val fixture = launch()
        val match = compose.onNodeWithTag("sports_fixture_${MATCH_TWO.id}")
        headerFocus(fixture)
        match.performMouseInput { moveTo(center) }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.onAllNodesWithTag("sports_fixture_back").assertCountEquals(0)
        assertTrue(fixture.plays.isEmpty())
        focus(fixture, match)
        match.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_fixture_back"))
        val watchLabel = compose.activity.getString(R.string.sports_hub_open_channel)
        val watch = compose.onNode(hasClickAction() and hasText(watchLabel))
        watch.performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        headerFocus(fixture)
        watch.performMouseInput { moveTo(center) }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        assertTrue(fixture.plays.isEmpty())
        focus(fixture, watch)
        assertTrue(fixture.plays.isEmpty())
        watch.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(CHANNEL.id), fixture.plays); fixture.busy.value = true }
        watch.assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(CHANNEL.id), fixture.plays) }
    }

    @Test fun lateFollowedLeaguesStartAtTheFirstCardAndHeadingAddReturnsToItsOwnButton() {
        val fixture = launch()
        // Match a settled day with no fixture cards: the initially empty following rails
        // must already be composed before the public favorite metadata arrives.
        compose.runOnIdle { fixture.updateHub { it.copy(fixtures = emptyList()) } }
        val teamAdd = compose.onNodeWithTag("sports_add_Team")
        val leagueAdd = compose.onNodeWithTag("sports_add_Competition")
        listOf(teamAdd, leagueAdd).forEach {
            it.assertIsDisplayed().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        fun moveBetweenAddButtons() {
            focus(fixture, teamAdd)
            teamAdd.performKeyInput { pressKey(Key.DirectionRight) }
            waitFocused(leagueAdd)
            leagueAdd.performKeyInput { pressKey(Key.DirectionLeft) }
            waitFocused(teamAdd)
        }
        moveBetweenAddButtons()
        headerFocus(fixture)
        val leagues = (1..4).map { index ->
            COMPETITION.copy(key = COMPETITION.key.copy(id = "late-league-$index"), name = "Synthetic League $index")
        }
        compose.runOnIdle {
            fixture.updateHub { it.copy(followedTeams = listOf(TEAM_ONE), followedCompetitions = leagues) }
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        val rail = compose.onNodeWithTag("sports_follow_Competition").fetchSemanticsNode().boundsInRoot
        val first = compose.onNodeWithTag("sports_entity_${leagues.first().key.storageKey}")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        // The fixture explicitly uses density 1. These are actual clipped display bounds:
        // a remembered trailing Add-card anchor would hide or crop the first league.
        assertEquals("The entire first league must remain visible", 87f, first.width, 0.5f)
        assertEquals("The entire first league must remain visible", 64f, first.height, 0.5f)
        assertTrue("The first league must stay at the row's leading edge", first.left >= rail.left && first.left - rail.left < 6f)
        assertTrue(first.right <= rail.right + 0.5f && first.top >= rail.top - 0.5f && first.bottom <= rail.bottom + 0.5f)
        assertTrue(fixture.queries.isEmpty())
        assertTrue(fixture.entities.isEmpty())
        moveBetweenAddButtons()

        listOf("sports_add_Team", "sports_add_Competition").forEachIndexed { index, tag ->
            val add = compose.onNodeWithTag(tag)
            headerFocus(fixture)
            add.performMouseInput { moveTo(center) }
            compose.onNodeWithTag(HEADER).assertIsFocused()
            compose.onAllNodesWithTag("sports_search_input").assertCountEquals(0)
            assertEquals(index, fixture.queries.size)
            focus(fixture, add)
            add.performKeyInput { pressKey(Key.DirectionCenter) }
            waitFocused(compose.onNodeWithTag("sports_search_input"))
            assertEquals(index + 1, fixture.queries.size)
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            waitFocused(compose.onNodeWithTag(tag))
            compose.onAllNodesWithTag("sports_search_input").assertCountEquals(0)
        }
        headerFocus(fixture)
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        assertTrue(fixture.plays.isEmpty())
        assertTrue(fixture.entities.isEmpty())
    }

    @Test fun typingKeepsTheVisibleDraftAcrossLateQueryAcknowledgementsAndDetailReturn() {
        val fixture = launch(initialQuery = "")
        compose.runOnIdle { fixture.deferQueries = true }
        val search = compose.onNodeWithTag("sports_hub_search")
        focus(fixture, search)
        search.performKeyInput { pressKey(Key.DirectionCenter) }
        val inputSurface = compose.onNodeWithTag("sports_search_input")
        waitFocused(inputSurface)
        // InputField tags its TV focus surface; editable semantics belong to the child editor.
        val input = compose.onNode(
            hasAnyAncestor(hasTestTag("sports_search_input")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText),
            useUnmergedTree = true,
        )
        fun assertDraft(expected: String) {
            // The real editor may attach composition/style annotations; the contract is its exact text.
            val displayed = input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
            assertEquals("Actual editable draft", expected, displayed)
        }
        assertDraft("")
        inputSurface.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(input)
        val word = "Liverpool"
        word.forEachIndexed { index, character ->
            input.performTextInput(character.toString())
            val expected = word.take(index + 1)
            assertDraft(expected)
            compose.runOnIdle { assertEquals(expected, fixture.queries.last()) }
            if (index == 3) {
                // A previously issued request is acknowledged after a newer local edit.
                compose.runOnIdle { fixture.updateHub { it.copy(search = it.search.copy(query = "Li")) } }
                assertDraft(expected)
            }
        }
        compose.runOnIdle { fixture.updateHub { it.copy(search = it.search.copy(query = "Liver")) } }
        assertDraft(word)
        assertEquals(word, fixture.queries.last())

        val teamTag = "sports_search_${TEAM_ONE.key.storageKey}"
        compose.onNodeWithTag("sports_search_results").performScrollToNode(hasTestTag(teamTag))
        val team = compose.onNodeWithTag(teamTag)
        focus(fixture, team)
        team.performKeyInput { pressKey(Key.DirectionCenter) }
        waitFocused(compose.onNodeWithTag("sports_detail_back"))
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFocused(compose.onNodeWithTag(teamTag))
        assertDraft(word)
        assertEquals(word, fixture.queries.last())

        val countryTag = "sports_search_${COUNTRY.key.storageKey}"
        compose.onNodeWithTag("sports_search_results").performScrollToNode(hasTestTag(countryTag))
        val country = compose.onNodeWithTag(countryTag)
        focus(fixture, country)
        country.performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(COUNTRY.key, fixture.entities.last())
        assertDraft("")
        compose.runOnIdle { fixture.updateHub { it.copy(search = it.search.copy(query = "Liverp")) } }
        assertDraft("")
        assertTrue(fixture.plays.isEmpty())
    }

    private fun launch(initialDetail: SportsEntityDetailState? = null, initialQuery: String = "synthetic"): Fixture {
        val fixture = Fixture(initialDetail, initialQuery)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                NuvioTheme {
                    val input = LocalInputModeManager.current
                    var chromeFocused by remember { mutableStateOf(false) }
                    SideEffect { fixture.input = input }
                    CompositionLocalProvider(
                        LocalSidebarExpanded provides chromeFocused,
                        LocalContentFocusRequester provides fixture.entry,
                        LocalPrimaryPageActive provides fixture.active.value,
                    ) {
                        Column(Modifier.requiredSize(960.dp, 600.dp)) {
                            Box(Modifier.fillMaxWidth().height(48.dp).testTag(HEADER).focusRequester(fixture.header)
                                .onFocusChanged { chromeFocused = it.isFocused }.clickable {}) { BasicText("Header") }
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                SportsHubContent(
                                    state = fixture.state.value, saving = fixture.saving.value, saveFailed = false,
                                    busy = fixture.busy.value, playbackError = null, entry = fixture.entry,
                                    onSave = { _, completed -> completed() }, onRetryPreferences = {},
                                    onDay = { day -> fixture.days += day; fixture.updateHub { it.copy(day = day) } },
                                    onQuery = { query ->
                                        fixture.queries += query
                                        if (!fixture.deferQueries) fixture.updateHub { it.copy(search = it.search.copy(query = query)) }
                                    },
                                    onEntity = { entity ->
                                        fixture.entities += entity.key
                                        if (entity.key.kind != SportsEntityKind.Country) fixture.updateHub {
                                            it.copy(detail = SportsEntityDetailState(entity, MONTH, fixtures = listOf(MATCH_ONE)))
                                        }
                                    },
                                    onMonth = { month -> fixture.months += month; fixture.updateHub { it.copy(detail = it.detail!!.copy(month = month)) } },
                                    onCloseDetail = { fixture.closedDetails++; fixture.updateHub { it.copy(detail = null) } },
                                    onToggleFollow = { entity ->
                                        fixture.follows += entity.key
                                        val current = fixture.state.value
                                        val preferences = current.preferences!!
                                        val followed = preferences.followedEntities
                                        fixture.state.value = current.copy(preferences = preferences.copy(followedEntities =
                                            if (followed.any { it.key == entity.key }) followed.filterNot { it.key == entity.key } else followed + entity))
                                    },
                                    onRefresh = {}, onSources = { fixture.sourcesOpened++ }, onPlay = { fixture.plays += it.id },
                                )
                            }
                        }
                    }
                }
            }
        }
        headerFocus(fixture)
        return fixture
    }

    private fun headerFocus(fixture: Fixture) {
        compose.runOnIdle {
            assertTrue(fixture.input.requestInputMode(InputMode.Keyboard))
            assertTrue(fixture.header.requestFocus())
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
    }

    private fun focus(fixture: Fixture, node: SemanticsNodeInteraction) {
        compose.runOnIdle { assertTrue(fixture.input.requestInputMode(InputMode.Keyboard)) }
        node.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        waitFocused(node)
    }

    private fun waitFocused(node: SemanticsNodeInteraction) {
        compose.waitUntil(5_000) {
            runCatching { node.fetchSemanticsNode().config.getOrElse(SemanticsProperties.Focused) { false } }.getOrDefault(false)
        }
        node.assertIsFocused()
    }

    private class Fixture(detail: SportsEntityDetailState?, initialQuery: String) {
        val state = mutableStateOf(SportsScreenState(
            preferences = SportsPreferences(completed = true, sports = setOf(SportsKind.Soccer)),
            hub = SportsHubState(day = DAY, fixtures = listOf(MATCH_ONE, MATCH_TWO), detail = detail,
                search = SportsSearchState(query = initialQuery, countries = listOf(COUNTRY),
                    competitions = listOf(COMPETITION), teams = listOf(TEAM_ONE, TEAM_TWO), complete = true)),
        ))
        val active = mutableStateOf(true)
        val saving = mutableStateOf(false)
        val busy = mutableStateOf(false)
        val header = FocusRequester()
        val entry = FocusRequester()
        lateinit var input: InputModeManager
        val queries = mutableListOf<String>()
        val entities = mutableListOf<SportsEntityKey>()
        val follows = mutableListOf<SportsEntityKey>()
        val days = mutableListOf<LocalDate>()
        val months = mutableListOf<YearMonth>()
        val plays = mutableListOf<String>()
        var closedDetails = 0
        var sourcesOpened = 0
        var deferQueries = false
        fun updateHub(transform: (SportsHubState) -> SportsHubState) { state.value = state.value.copy(hub = transform(state.value.hub)) }
    }

    private companion object {
        const val HEADER = "sports_native_header"
        val DAY: LocalDate = LocalDate.of(2026, 11, 15)
        val MONTH: YearMonth = YearMonth.of(2026, 11)
        val COUNTRY = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Country, "country"), "Synthetic Country")
        val COMPETITION = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Competition, "league"), "Synthetic League", countryName = COUNTRY.name)
        val TEAM_ONE = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Team, "team-a"), "Synthetic Team A", countryName = COUNTRY.name)
        val TEAM_TWO = SportsEntity(SportsEntityKey("synthetic", SportsEntityKind.Team, "team-b"), "Synthetic Team B", countryName = COUNTRY.name)
        val CHANNEL = LiveTvChannel("synthetic-channel", "Synthetic Channel", "https://example.invalid/synthetic")
        val PROGRAM = LiveTvProgram("Synthetic Team B match", 1_794_744_000_000L, 1_794_751_200_000L)
        val MATCH_ONE = SportsFixture("match-one", SportsKind.Soccer, "Synthetic opening match", COMPETITION,
            null, DAY.toString(), false, SportsFixtureStatus.Scheduled,
            participants = listOf(SportsParticipant(TEAM_ONE), SportsParticipant(TEAM_TWO)))
        val MATCH_TWO = MATCH_ONE.copy(id = "match-two", title = "Synthetic second match",
            watchOptions = listOf(SportsWatchOption(CHANNEL, PROGRAM, "Synthetic exact guide match")))
    }
}
