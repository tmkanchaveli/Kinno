package com.nuvio.tv.core.sports

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SportsHubControllerTest {
    private val prefs = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"))
    private val team = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364"), "Liverpool",
        competitionId = "soccer/eng.1", legacyId = "liverpool")
    private val league = SportsHubCatalog.competitions.first()
    private val fixture = SportsFixture("event", SportsKind.Soccer, "Liverpool vs Arsenal", league,
        100_000L, "2026-11-15", true, SportsFixtureStatus.Scheduled)

    private fun data(): SportsDataRepository = mockk<SportsDataRepository>().also {
        coEvery { it.followed(any()) } returns (listOf(team) to emptyList())
        coEvery { it.enrichLegacyFollows(any(), any()) } returns Unit
        coEvery { it.today(any(), any(), any(), any()) } returns SportsDataPage(listOf(fixture), 100L)
        coEvery { it.search(any(), any(), any()) } returns SportsSearchState(complete = true)
        coEvery { it.detail(any(), any(), any()) } answers { SportsEntityDetailState(firstArg(), secondArg()) }
    }

    @Test fun inactivePageCancelsAndNeverPollsUntilVisibleAgain() = runTest {
        val data = data()
        var cancellations = 0
        coEvery { data.today(any(), any(), any(), any()) } coAnswers {
            try { awaitCancellation() } finally { cancellations++ }
        }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs)
        runCurrent()
        coVerify(exactly = 0) { data.today(any(), any(), any(), any()) }
        controller.setActive(true); runCurrent()
        controller.setActive(false); runCurrent()
        assertEquals(1, cancellations)
        advanceTimeBy(600_000); runCurrent()
        coVerify(exactly = 1) { data.today(any(), any(), any(), any()) }
        controller.setActive(true); runCurrent()
        coVerify(exactly = 2) { data.today(any(), any(), any(), any()) }
    }

    @Test fun supersededAndHiddenProgressCannotPublish() = runTest {
        val data = data()
        val callbacks = mutableListOf<(SportsDataPage<SportsFixture>) -> Unit>()
        coEvery { data.today(any(), any(), any(), any()) } coAnswers {
            callbacks += arg<(SportsDataPage<SportsFixture>) -> Unit>(3)
            awaitCancellation()
        }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.selectDay(LocalDate.now().plusDays(1)); runCurrent()
        callbacks.first()(SportsDataPage(listOf(fixture), 1L))
        assertTrue(controller.state.value.fixtures.isEmpty())
        controller.setActive(false)
        callbacks.last()(SportsDataPage(listOf(fixture), 2L))
        assertTrue(controller.state.value.fixtures.isEmpty())
    }

    @Test fun profileSwitchClearsProjectionAndRejectsLateOldProfileData() = runTest {
        val data = data()
        val callbacks = mutableListOf<(SportsDataPage<SportsFixture>) -> Unit>()
        coEvery { data.today(any(), any(), any(), any()) } coAnswers {
            callbacks += arg<(SportsDataPage<SportsFixture>) -> Unit>(3)
            awaitCancellation()
        }
        var profile = 1
        val controller = SportsHubController(data, backgroundScope) { id, _ -> id == profile }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        callbacks.single()(SportsDataPage(listOf(fixture), 1L))
        assertEquals(1, controller.state.value.fixtures.size)
        profile = 2; controller.configure(2, 1, null)
        assertTrue(controller.state.value.fixtures.isEmpty())
        assertTrue(controller.state.value.followedTeams.isEmpty())
        callbacks.single()(SportsDataPage(listOf(fixture), 2L))
        assertTrue(controller.state.value.fixtures.isEmpty())
    }

    @Test fun queryDebounceAndLatestResultGuardRejectPriorSearch() = runTest {
        val data = data()
        val callbacks = mutableMapOf<String, (SportsSearchState) -> Unit>()
        coEvery { data.search(any(), any(), any()) } coAnswers {
            callbacks[firstArg()] = arg<(SportsSearchState) -> Unit>(2)
            awaitCancellation()
        }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.search("liv"); advanceTimeBy(100)
        controller.search("liverpool"); advanceTimeBy(250); runCurrent()
        assertEquals(setOf("liverpool"), callbacks.keys)
        controller.search("arsenal"); advanceTimeBy(250); runCurrent()
        callbacks.getValue("liverpool")(SportsSearchState("liverpool", teams = listOf(team)))
        assertEquals("arsenal", controller.state.value.search.query)
        assertTrue(controller.state.value.search.teams.isEmpty())
    }

    @Test fun detailMonthChangeAndCloseRetainNoPreviousResults() = runTest {
        val data = data()
        coEvery { data.detail(any(), any(), any()) } coAnswers { awaitCancellation() }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.openTeam(team); runCurrent()
        assertEquals(team, controller.state.value.detail?.entity)
        val month = YearMonth.now().plusMonths(1)
        controller.selectMonth(month); runCurrent()
        assertEquals(month, controller.state.value.detail?.month)
        assertTrue(controller.state.value.detail!!.fixtures.isEmpty())
        controller.closeDetail(); runCurrent()
        assertNull(controller.state.value.detail)
        controller.setActive(false); controller.setActive(true); runCurrent()
        assertNull(controller.state.value.detail)
        coVerify(exactly = 2) { data.detail(any(), any(), any()) }
    }

    @Test fun errorsAreSanitizedAndSuccessfulCachedStateSurvivesRefreshFailure() = runTest {
        val data = data()
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        assertEquals(listOf(fixture), controller.state.value.fixtures)
        coEvery { data.today(any(), any(), any(), any()) } throws IllegalStateException("private URL must not escape")
        controller.refresh(); runCurrent()
        assertEquals(listOf(fixture), controller.state.value.fixtures)
        assertTrue(controller.state.value.stale)
        assertFalse(controller.state.value.error.orEmpty().contains("private"))
    }

    @Test fun closingSearchCancelsPendingIndexesAndDoesNotResumeThemWithPage() = runTest {
        val data = data()
        var cancelled = 0
        var callback: ((SportsSearchState) -> Unit)? = null
        coEvery { data.search(any(), any(), any()) } coAnswers {
            callback = arg(2)
            try { awaitCancellation() } finally { cancelled++ }
        }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.search("liverpool"); advanceTimeBy(250); runCurrent()
        controller.closeSearch(); runCurrent()
        assertEquals(1, cancelled)
        callback!!(SportsSearchState("liverpool", teams = listOf(team)))
        assertTrue(controller.state.value.search.teams.isEmpty())
        assertFalse(controller.state.value.search.loading)
        controller.setActive(false); controller.setActive(true); runCurrent()
        coVerify(exactly = 1) { data.search(any(), any(), any()) }
    }

    @Test fun enteringDetailPausesSearchAndBackResumesOnlyOriginatingVisibleSearch() = runTest {
        val data = data()
        var cancelled = 0
        coEvery { data.search(any(), any(), any()) } coAnswers {
            try { awaitCancellation() } finally { cancelled++ }
        }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.search("liverpool"); advanceTimeBy(250); runCurrent()
        controller.openTeam(team); runCurrent()
        assertEquals(1, cancelled)
        coVerify(exactly = 1) { data.detail(any(), any(), any()) }
        controller.closeDetail(); runCurrent()
        coVerify(exactly = 2) { data.search("liverpool", null, any()) }
        controller.openTeam(team); controller.closeSearch(); controller.closeDetail(); runCurrent()
        coVerify(exactly = 2) { data.search(any(), any(), any()) }
    }

    @Test fun childSectionsStopTodayPollingWithoutStoppingTheirOwnRequests() = runTest {
        val data = data()
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        assertEquals(listOf(fixture), controller.state.value.fixtures)
        controller.setDashboardVisible(false)
        controller.search("liverpool"); advanceTimeBy(250); runCurrent()
        controller.openTeam(team); runCurrent()
        advanceTimeBy(600_000); runCurrent()
        coVerify(exactly = 1) { data.today(any(), any(), any(), any()) }
        coVerify(exactly = 1) { data.search(any(), any(), any()) }
        coVerify(exactly = 1) { data.detail(any(), any(), any()) }
        assertEquals(listOf(fixture), controller.state.value.fixtures)
        controller.setDashboardVisible(true); runCurrent()
        coVerify(exactly = 2) { data.today(any(), any(), any(), any()) }
    }

    @Test fun changingFavoritesRemovesUnrelatedCachedMatchesBeforeAnotherFetchCompletes() = runTest {
        val data = data()
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        assertTrue(controller.state.value.fixtures.isNotEmpty())
        coEvery { data.today(any(), any(), any(), any()) } coAnswers { awaitCancellation() }
        controller.configure(1, 1, prefs.copy(soccerTeamIds = setOf("arsenal")))
        assertTrue(controller.state.value.fixtures.isEmpty())
        assertTrue(controller.state.value.followedTeams.isEmpty())
    }

    @Test fun retainedTodayRollsOverOnResumeWithoutAnyHiddenTimer() = runTest {
        var clock = LocalDate.of(2026, 11, 15)
        val data = data()
        val controller = SportsHubController(data, backgroundScope, today = { clock }) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.setActive(false); runCurrent()
        clock = clock.plusDays(1)
        advanceTimeBy(600_000); runCurrent()
        coVerify(exactly = 1) { data.today(any(), any(), any(), any()) }
        controller.setActive(true); runCurrent()
        assertEquals(clock, controller.state.value.day)
        coVerify(exactly = 1) { data.today(any(), clock, any(), any()) }
    }

    @Test fun explicitDayIsPreservedButTodayPollAdoptsMidnight() = runTest {
        var clock = LocalDate.of(2026, 11, 15)
        val data = data()
        val controller = SportsHubController(data, backgroundScope, today = { clock }) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        val selected = clock.minusDays(1)
        controller.selectDay(selected); runCurrent()
        clock = clock.plusDays(1)
        advanceTimeBy(300_000); runCurrent()
        assertEquals(selected, controller.state.value.day)
        controller.selectDay(clock); runCurrent()
        clock = clock.plusDays(1)
        advanceTimeBy(300_000); runCurrent()
        assertEquals(clock, controller.state.value.day)
    }

    @Test fun legacyBadgeLookupDoesNotBlockTodayAndLateHiddenResultsAreRejected() = runTest {
        val data = data()
        var cancelled = false
        var progress: ((Pair<List<SportsEntity>, List<SportsEntity>>) -> Unit)? = null
        coEvery { data.enrichLegacyFollows(any(), any()) } coAnswers {
            progress = arg(1)
            try { awaitCancellation() } finally { cancelled = true }
        }
        val controller = SportsHubController(data, backgroundScope) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        assertEquals(listOf(fixture), controller.state.value.fixtures)
        val enriched = team.copy(logoUrl = "https://fixture.invalid/badge.png")
        progress!!(listOf(enriched) to emptyList())
        assertEquals(enriched, controller.state.value.followedTeams.single())
        controller.setActive(false); runCurrent()
        assertTrue(cancelled)
        progress!!(listOf(team) to emptyList())
        assertEquals(enriched, controller.state.value.followedTeams.single())
    }

    @Test fun liveYesterdayPollsEveryMinuteAndStillStopsWhenHidden() = runTest {
        val today = LocalDate.of(2026, 11, 16)
        val yesterday = today.minusDays(1)
        val data = data()
        coEvery { data.today(any(), any(), any(), any()) } returns
            SportsDataPage(listOf(fixture.copy(status = SportsFixtureStatus.Live)), 100L)
        val controller = SportsHubController(data, backgroundScope, today = { today }) { _, _ -> true }
        controller.configure(1, 1, prefs); controller.setActive(true); runCurrent()
        controller.selectDay(yesterday); runCurrent()
        advanceTimeBy(59_999); runCurrent()
        coVerify(exactly = 1) { data.today(any(), yesterday, any(), any()) }
        advanceTimeBy(1); runCurrent()
        coVerify(exactly = 2) { data.today(any(), yesterday, any(), any()) }
        controller.setActive(false); advanceTimeBy(600_000); runCurrent()
        coVerify(exactly = 2) { data.today(any(), yesterday, any(), any()) }
    }
}
