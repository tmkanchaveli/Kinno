package com.nuvio.tv.ui.screens.sports

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.core.livetv.LiveTvRepository
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.sports.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Exercise the actual guide + public-feed join, not only the independently guarded controller. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SportsHubProfileProjectionTest {
    @get:Rule val main = MainDispatcherRule()

    private val league = SportsEntity(
        SportsEntityKey("espn", SportsEntityKind.Competition, "soccer/eng.1"),
        "Premier League", competitionId = "soccer/eng.1",
    )
    private val liverpool = team("364", "Liverpool", "liverpool")
    private val arsenal = team("359", "Arsenal", "arsenal")
    private val chelsea = team("363", "Chelsea", "chelsea")
    private val firstPreferences = preferences(liverpool)
    private val nextPreferences = preferences(arsenal)

    @Test fun unrelatedLiveAndSearchUpdatesPreserveGuideMatchAndFixtureProjection() = runTest(main.dispatcher) {
        val fixture = fixture("same-event", liverpool, arsenal)
        val harness = Harness(live(1, 1, "channel", fixture))
        harness.preferenceFlows.getValue(1).emit(firstPreferences)
        val model = SportsViewModel(harness.repository, harness.store, harness.data)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            model.setActive(true)
            awaitProjectionWithoutClockAdvance("initial feed request") { harness.todayCallbacks.size == 1 }
            harness.todayCallbacks.single()(SportsDataPage(listOf(fixture), 1))
            awaitProjectionWithoutClockAdvance("initial projected watch link") {
                model.state.value.hub.fixtures.singleOrNull()?.watchOptions?.singleOrNull()?.channel?.id == "channel"
            }
            val first = model.state.value
            harness.live.value = harness.live.value.copy(refreshing = true, guideFailed = true)
            awaitProjectionWithoutClockAdvance("updated presentation flags") { model.state.value.live.refreshing }
            assertSame(first.matches, model.state.value.matches)
            assertSame(first.hub.fixtures, model.state.value.hub.fixtures)
            model.search("")
            awaitProjectionWithoutClockAdvance("search started") { harness.searchCallbacks.size == 1 }
            harness.searchCallbacks.single()(SportsSearchState(query = "Liverpool", teams = listOf(liverpool), complete = true))
            awaitProjectionWithoutClockAdvance("search delivered") { model.state.value.hub.search.teams == listOf(liverpool) }
            assertSame(first.matches, model.state.value.matches)
            assertSame(first.hub.fixtures, model.state.value.hub.fixtures)
            assertEquals("No programme clock tick belongs to this presentation-only test", 0L, testScheduler.currentTime)
        } finally { collector.cancel(); model.viewModelScope.cancel() }
    }

    @Test fun profileSwitchWithPendingDataNeverJoinsOldFollowSearchDetailOrGuideIntoNewProfile() = runTest(main.dispatcher) {
        val firstFixture = fixture("old-event", liverpool, arsenal)
        val nextFixture = fixture("new-event", arsenal, chelsea)
        val harness = Harness(live(1, 1, "old-channel", firstFixture))
        harness.preferenceFlows.getValue(1).emit(firstPreferences)
        val detailResult = CompletableDeferred<SportsEntityDetailState>()
        var detailStarted = false
        var detailReturned = false
        coEvery { harness.data.detail(any(), any(), any()) } coAnswers {
            detailStarted = true
            // Simulate a provider finishing after cancellation; it cannot repopulate the new scope.
            withContext(NonCancellable) {
                detailResult.await().also { detailReturned = true }
            }
        }
        val model = SportsViewModel(harness.repository, harness.store, harness.data)
        val observed = mutableListOf<SportsScreenState>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            model.state.collect { observed += it }
        }
        try {
            model.setActive(true)
            awaitState("first-profile request") { harness.todayCallbacks.size == 1 }
            harness.todayCallbacks.single()(SportsDataPage(listOf(firstFixture), 1))
            awaitState("first-profile private guide projection") {
                model.state.value.hub.fixtures.singleOrNull()?.watchOptions?.singleOrNull()?.channel?.id == "old-channel"
            }
            assertEquals(listOf(liverpool), model.state.value.hub.followedTeams)
            model.search("")
            awaitState("first-profile search") { harness.searchCallbacks.size == 1 }
            harness.searchCallbacks.single()(SportsSearchState(teams = listOf(liverpool), complete = true))
            awaitState("first-profile search results") { model.state.value.hub.search.teams == listOf(liverpool) }
            model.openTeam(liverpool)
            awaitState("first-profile detail") { detailStarted && model.state.value.hub.detail?.entity == liverpool }

            harness.live.value = live(2, 1, "new-channel", nextFixture)
            // Exercise callbacks in the transition gap, before the new preferences emit.
            harness.todayCallbacks.first()(SportsDataPage(listOf(firstFixture), 2))
            harness.searchCallbacks.first()(SportsSearchState(teams = listOf(liverpool), complete = true))
            awaitState("new profile waiting for preferences") {
                model.state.value.live.profileId == 2 && model.state.value.preferences == null
            }
            assertTrue(model.state.value.hub.fixtures.isEmpty())
            assertTrue(model.state.value.hub.followedTeams.isEmpty())
            assertNull(model.state.value.hub.detail)

            harness.preferenceFlows.getValue(2).emit(nextPreferences)
            awaitState("new-profile request") { harness.todayCallbacks.size == 2 }
            harness.todayCallbacks.last()(SportsDataPage(listOf(nextFixture), 3))
            detailResult.complete(SportsEntityDetailState(liverpool, fixtures = listOf(firstFixture)))
            harness.todayCallbacks.first()(SportsDataPage(listOf(firstFixture), 4))
            harness.searchCallbacks.first()(SportsSearchState(teams = listOf(liverpool), complete = true))
            awaitState("new profile with its own watch option") {
                detailReturned && model.state.value.hub.fixtures.singleOrNull()?.watchOptions?.singleOrNull()?.channel?.id == "new-channel"
            }
            assertEquals(nextPreferences, model.state.value.preferences)
            assertEquals(listOf(arsenal), model.state.value.hub.followedTeams)
            val currentProfile = observed.filter { it.live.profileId == 2 }
            assertTrue(currentProfile.isNotEmpty())
            currentProfile.forEach { state ->
                assertFalse(state.preferences?.soccerTeamIds.orEmpty().contains("liverpool"))
                assertFalse(state.hub.followedTeams.contains(liverpool))
                assertFalse(state.hub.search.teams.contains(liverpool))
                assertNull(state.hub.detail)
                assertFalse(state.hub.fixtures.any { it.id == firstFixture.id })
                assertFalse(state.matches.events.any { it.channel.id == "old-channel" })
                assertFalse(state.watchChannelIds().contains("old-channel"))
            }
        } finally {
            detailResult.complete(SportsEntityDetailState(liverpool))
            collector.cancel()
            model.viewModelScope.cancel()
        }
    }

    @Test fun sameProfileStorageResetReprojectsCachedPublicFixtureOnlyAgainstNewGuide() = runTest(main.dispatcher) {
        val publicFixture = fixture("shared-public-event", liverpool, arsenal)
        val harness = Harness(live(1, 7, "removed-source-channel", publicFixture))
        harness.preferenceFlows.getValue(1).emit(firstPreferences)
        val model = SportsViewModel(harness.repository, harness.store, harness.data)
        val observed = mutableListOf<SportsScreenState>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            model.state.collect { observed += it }
        }
        try {
            model.setActive(true)
            awaitState("original storage request") { harness.todayCallbacks.size == 1 }
            harness.todayCallbacks.single()(SportsDataPage(listOf(publicFixture), 1))
            awaitState("original guide") { "removed-source-channel" in model.state.value.watchChannelIds() }

            harness.live.value = live(1, 8, "replacement-source-channel", publicFixture)
            val staleFixture = publicFixture.copy(id = "late-reset-response")
            harness.todayCallbacks.first()(SportsDataPage(listOf(staleFixture), 2))
            awaitState("replacement storage request") { harness.todayCallbacks.size == 2 }
            harness.todayCallbacks.last()(SportsDataPage(listOf(publicFixture), 3))
            harness.todayCallbacks.first()(SportsDataPage(listOf(staleFixture), 4))
            awaitState("replacement guide") { "replacement-source-channel" in model.state.value.watchChannelIds() }

            val resetStates = observed.filter { it.live.profileId == 1 && it.live.storageVersion == 8L }
            assertTrue(resetStates.isNotEmpty())
            resetStates.forEach { state ->
                assertFalse(state.watchChannelIds().contains("removed-source-channel"))
                assertFalse(state.matches.events.any { it.channel.id == "removed-source-channel" })
                assertFalse(state.hub.fixtures.any { it.id == staleFixture.id })
                if (state.hub.fixtures.isNotEmpty()) {
                    assertEquals(1, state.hub.profileId)
                    assertEquals(8L, state.hub.storageVersion)
                }
            }
            assertEquals(listOf(publicFixture.id), model.state.value.hub.fixtures.map { it.id })
        } finally {
            collector.cancel()
            model.viewModelScope.cancel()
        }
    }

    @Test fun hidingPageStopsPreferenceAndPendingFeedWorkImmediatelyThenResumesCurrentPreferences() = runTest(main.dispatcher) {
        val harness = Harness(LiveTvState(profileId = 1, storageVersion = 1))
        harness.preferenceFlows.getValue(1).emit(firstPreferences)
        val model = SportsViewModel(harness.repository, harness.store, harness.data)
        var collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            model.setActive(true)
            awaitState("visible feed and preferences") {
                harness.todayCallbacks.size == 1 && harness.preferenceSubscribers == 2 &&
                    model.state.value.hub.followedTeams == listOf(liverpool)
            }
            model.search("")
            awaitState("pending visible search") { harness.searchCallbacks.size == 1 }
            model.setActive(false)
            collector.cancel()
            runCurrent()
            assertEquals(0, harness.preferenceSubscribers)
            assertEquals(1, harness.cancelledToday)
            assertEquals(1, harness.cancelledSearch)
            val retained = model.state.value

            harness.preferenceFlows.getValue(1).emit(nextPreferences)
            harness.todayCallbacks.first()(SportsDataPage(listOf(fixture("hidden-late", liverpool, arsenal)), 5))
            harness.searchCallbacks.first()(SportsSearchState(teams = listOf(liverpool), complete = true))
            advanceTimeBy(600_000)
            runCurrent()
            assertEquals(retained, model.state.value)
            assertEquals(0, harness.preferenceSubscribers)
            coVerify(exactly = 1) { harness.data.today(any(), any(), any(), any()) }
            coVerify(exactly = 1) { harness.data.search(any(), any(), any()) }

            collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            model.setActive(true)
            awaitState("resumed current preferences") {
                model.state.value.preferences == nextPreferences && model.state.value.hub.followedTeams == listOf(arsenal)
            }
            assertEquals(2, harness.preferenceSubscribers)
            assertTrue(model.state.value.hub.fixtures.isEmpty())
            assertTrue(model.state.value.hub.search.teams.isEmpty())
        } finally {
            collector.cancel()
            model.viewModelScope.cancel()
        }
    }

    private inner class Harness(initial: LiveTvState) {
        val repository = mockk<LiveTvRepository>()
        val store = mockk<SportsPreferencesStore>()
        val data = mockk<SportsDataRepository>()
        val live = MutableStateFlow(initial)
        val preferenceFlows = (1..2).associateWith { MutableSharedFlow<SportsPreferences>(replay = 1) }
        val todayCallbacks = mutableListOf<(SportsDataPage<SportsFixture>) -> Unit>()
        val searchCallbacks = mutableListOf<(SportsSearchState) -> Unit>()
        var preferenceSubscribers = 0
        var cancelledToday = 0
        var cancelledSearch = 0

        init {
            every { repository.state } returns live
            preferenceFlows.forEach { (id, flow) ->
                every { store.observe(id) } returns flow.onStart { preferenceSubscribers++ }
                    .onCompletion { preferenceSubscribers-- }
            }
            coEvery { data.followed(any()) } coAnswers {
                val prefs = firstArg<SportsPreferences>()
                listOf(if ("liverpool" in prefs.soccerTeamIds) liverpool else arsenal) to emptyList()
            }
            coEvery { data.enrichLegacyFollows(any(), any()) } returns Unit
            coEvery { data.today(any(), any(), any(), any()) } coAnswers {
                todayCallbacks += arg<(SportsDataPage<SportsFixture>) -> Unit>(3)
                try { awaitCancellation() } finally { cancelledToday++ }
            }
            coEvery { data.search(any(), any(), any()) } coAnswers {
                searchCallbacks += arg<(SportsSearchState) -> Unit>(2)
                try { awaitCancellation() } finally { cancelledSearch++ }
            }
        }
    }

    private fun team(id: String, name: String, legacy: String) = SportsEntity(
        SportsEntityKey("espn", SportsEntityKind.Team, "soccer:$id"), name,
        competitionId = "soccer/eng.1", legacyId = legacy,
    )

    private fun preferences(team: SportsEntity) = SportsPreferences(
        completed = true, sports = setOf(SportsKind.Soccer), soccerTeamIds = setOf(requireNotNull(team.legacyId)),
    )

    private fun fixture(id: String, first: SportsEntity, second: SportsEntity) = SportsFixture(
        id, SportsKind.Soccer, "${first.name} vs ${second.name}", league,
        System.currentTimeMillis() + 60_000, LocalDate.now().toString(), true, SportsFixtureStatus.Scheduled,
        participants = listOf(SportsParticipant(first), SportsParticipant(second)),
    )

    private fun live(profile: Int, version: Long, channelId: String, fixture: SportsFixture): LiveTvState {
        val channel = LiveTvChannel(channelId, "Sports", "https://example.invalid/fixture")
        val start = requireNotNull(fixture.startMillis)
        return LiveTvState(profileId = profile, storageVersion = version, ready = true, channels = listOf(channel),
            programs = mapOf(channel.id to listOf(LiveTvProgram(fixture.title, start, start + 2 * 60 * 60_000))))
    }

    private fun SportsScreenState.watchChannelIds() =
        (hub.fixtures + hub.detail?.fixtures.orEmpty()).flatMap { it.watchOptions }.map { it.channel.id }.toSet()

    private fun TestScope.awaitProjectionWithoutClockAdvance(description: String, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!predicate() && System.nanoTime() < deadline) {
            runCurrent()
            // Let Default finish without suspending this test into runTest's automatic
            // time advancement: a 30-second clock tick must not invalidate this snapshot.
            Thread.sleep(1)
        }
        runCurrent()
        assertTrue(description, predicate())
    }

    private suspend fun TestScope.awaitState(description: String, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!predicate() && System.nanoTime() < deadline) {
            runCurrent()
            // Production intentionally projects on Dispatchers.Default. Yield real worker time
            // without advancing the test clock into the periodic guide/feed polling intervals.
            withContext(Dispatchers.Default) { delay(1) }
        }
        runCurrent()
        assertTrue(description, predicate())
    }
}
