package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.livetv.*
import com.nuvio.tv.core.sports.*
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class SportsMatchingProjectionTest {
    private val now = 1_800_000_000_000L
    private val preferences = SportsPreferences(true, setOf(SportsKind.Soccer))
    private val channel = LiveTvChannel("one", "Sports", "https://example.invalid/one")
    private val program = LiveTvProgram("Liverpool vs Arsenal", now - 1_000, now + 60_000)
    private val live = LiveTvState(profileId = 1, storageVersion = 1, ready = true,
        channels = listOf(channel), programs = mapOf(channel.id to listOf(program)))
    private val league = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Competition, "soccer/eng.1"), "Premier League")
    private fun team(id: String, name: String) = SportsEntity(SportsEntityKey("espn", SportsEntityKind.Team, id), name)
    private val fixture = SportsFixture("fixture", SportsKind.Soccer, "Liverpool vs Arsenal", league,
        now, "2027-01-15", true, SportsFixtureStatus.Live,
        participants = listOf(SportsParticipant(team("liverpool", "Liverpool")), SportsParticipant(team("arsenal", "Arsenal"))))
    private fun events(state: LiveTvState = live) = state
    private fun hub() = SportsHubState(profileId = 1, storageVersion = 1, fixtures = listOf(fixture),
        detail = SportsEntityDetailState(league, fixtures = listOf(fixture)))

    @Test fun openedFixturesUseFullGuideEvenWhenFavoriteBrowseListWouldExcludeThem() {
        val restrictive = preferences.copy(soccerTeamIds = setOf("chelsea"))
        assertTrue(matchSportsGuide(live.channels, live.programs, restrictive, now).events.isEmpty())
        val projected = SportsFixtureProjectionCache().project(hub(), live, now) {}
        assertEquals(channel, projected.fixtures.single().watchOptions.single().channel)
    }

    @Test fun clockExpiryAndReadinessInvalidateBothPrivateFixtureLists() {
        val cache = SportsFixtureProjectionCache()
        assertEquals(1, cache.project(hub(), live, now) {}.fixtures.single().watchOptions.size)
        val expired = cache.project(hub(), live, program.endMillis) {}
        assertTrue(expired.fixtures.single().watchOptions.isEmpty())
        assertTrue(expired.detail!!.fixtures.single().watchOptions.isEmpty())
        val cold = cache.project(hub(), live.copy(ready = false), now) {}
        assertTrue(cold.fixtures.single().watchOptions.isEmpty())
        val differentScope = cache.project(hub(), live.copy(storageVersion = 2), now) {}
        assertTrue(differentScope.fixtures.single().watchOptions.isEmpty())
    }

    @Test fun rawGuideWatchLinksRemainAvailablePastTheBrowseResultLimit() {
        val otherChannels = (1..125).map { channel.copy(id = "early-$it") }
        val early = program.copy(title = "Premier League: Chelsea vs Arsenal", startMillis = now - 60_000)
        val all = live.copy(channels = otherChannels + channel,
            programs = otherChannels.associate { it.id to listOf(early) } + live.programs)
        val browse = matchSportsGuide(all.channels, all.programs, preferences, now)
        assertEquals(120, browse.events.size)
        assertTrue(browse.events.none { it.channel.id == channel.id })
        assertEquals(channel, SportsFixtureProjectionCache().project(hub(), all, now) {}.fixtures.single().watchOptions.single().channel)
    }

    @Test fun favoriteRecentRefreshAndErrorChangesReuseTheGuideMatch() {
        var calls = 0
        val cache = SportsGuideMatchCache { channels, programs, prefs, time, cancel ->
            calls++; matchSportsGuide(channels, programs, prefs, time, cancel)
        }
        val result = cache.matches(live, preferences, now) {}
        assertEquals(1, result.events.size)
        val changed = live.copy(settings = live.settings.copy(favorites = setOf(channel.id), recent = listOf(channel.id)),
            refreshing = true, guideFailed = true, lastRefreshMillis = now)
        assertSame(result, cache.matches(changed, preferences, now) {})
        assertEquals(1, calls)
    }

    @Test fun guideChannelsPreferencesClockReadinessAndScopeInvalidateTheGuideMatch() {
        var calls = 0
        val cache = SportsGuideMatchCache { channels, programs, prefs, time, cancel ->
            calls++; matchSportsGuide(channels, programs, prefs, time, cancel)
        }
        cache.matches(live, preferences, now) {}
        val renamed = live.copy(channels = listOf(channel.copy(name = "Renamed")))
        cache.matches(renamed, preferences, now) {}
        val updatedGuide = renamed.copy(programs = mapOf(channel.id to listOf(program.copy(title = "Premier League: Liverpool vs Arsenal"))))
        cache.matches(updatedGuide, preferences, now) {}
        val follows = preferences.copy(soccerTeamIds = setOf("liverpool"))
        cache.matches(updatedGuide, follows, now) {}
        assertTrue(cache.matches(updatedGuide, follows, program.endMillis) {}.events.isEmpty())
        cache.matches(updatedGuide.copy(profileId = 2), follows, program.endMillis) {}
        cache.matches(updatedGuide.copy(profileId = 2, storageVersion = 2), follows, program.endMillis) {}
        assertEquals(7, calls)
        assertTrue(cache.matches(live.copy(ready = false), preferences, now) {}.events.isEmpty())
        cache.matches(live, preferences, now) {}
        assertEquals(8, calls)
    }

    @Test fun cancelledGuideComputationIsNotCommittedAndCanRetry() {
        var calls = 0
        val cache = SportsGuideMatchCache { channels, programs, prefs, time, cancel ->
            calls++
            if (calls == 1) throw CancellationException("obsolete")
            matchSportsGuide(channels, programs, prefs, time, cancel)
        }
        try { cache.matches(live, preferences, now) {}; fail("must cancel") }
        catch (_: CancellationException) { }
        assertEquals(1, cache.matches(live, preferences, now) {}.events.size)
        assertEquals(2, calls)
    }

    @Test fun searchLoadingAndOtherHubPresentationChangesReuseIndexAndBothFixtureLists() {
        var builds = 0
        val cache = SportsFixtureProjectionCache { channels, programs, cancel -> builds++; SportsFixtureWatchIndex(channels, programs, cancel) }
        val hub = hub()
        val first = cache.project(hub, events(), now) {}
        assertEquals(listOf(channel), first.fixtures.single().watchOptions.map { it.channel })
        val next = cache.project(hub.copy(loading = true, search = SportsSearchState(query = "Liverpool", loading = true),
            detail = hub.detail!!.copy(loading = true, error = "retry")), events(), now) {}
        assertSame(first.fixtures, next.fixtures)
        assertSame(first.detail!!.fixtures, next.detail!!.fixtures)
        assertEquals("Liverpool", next.search.query)
        assertEquals("retry", next.detail.error)
        assertEquals(1, builds)
    }

    @Test fun fixtureScoreOrStatusChangeReprojectsOnlyTheChangedList() {
        val cache = SportsFixtureProjectionCache()
        val hub = hub()
        val first = cache.project(hub, events(), now) {}
        val next = cache.project(hub.copy(fixtures = listOf(fixture.copy(status = SportsFixtureStatus.Cancelled))), events(), now) {}
        assertTrue(next.fixtures.single().watchOptions.isEmpty())
        assertSame(first.detail!!.fixtures, next.detail!!.fixtures)
        val scored = fixture.copy(participants = fixture.participants.map { it.copy(score = "1") })
        val detailChanged = cache.project(hub.copy(fixtures = listOf(fixture.copy(status = SportsFixtureStatus.Cancelled)),
            detail = hub.detail!!.copy(fixtures = listOf(scored))), events(), now) {}
        assertSame(next.fixtures, detailChanged.fixtures)
        assertEquals("1", detailChanged.detail!!.fixtures.single().participants.first().score)
    }

    @Test fun guideAndProfileStorageChangesNeverReuseOldPrivateWatchOptions() {
        var builds = 0
        val cache = SportsFixtureProjectionCache { channels, programs, cancel -> builds++; SportsFixtureWatchIndex(channels, programs, cancel) }
        val hub = hub()
        val first = cache.project(hub, events(), now) {}
        val other = channel.copy(id = "two", streamUrl = "https://example.invalid/two")
        val nextEvents = events(live.copy(channels = listOf(other), programs = mapOf(other.id to listOf(program))))
        val next = cache.project(hub.copy(profileId = 2), nextEvents.copy(profileId = 2), now) {}
        assertEquals("one", first.fixtures.single().watchOptions.single().channel.id)
        assertEquals("two", next.fixtures.single().watchOptions.single().channel.id)
        val reset = cache.project(hub.copy(profileId = 2, storageVersion = 2), live.copy(profileId = 2, storageVersion = 2, channels = emptyList(), programs = emptyMap()), now) {}
        assertTrue(reset.fixtures.single().watchOptions.isEmpty())
        assertTrue(reset.detail!!.fixtures.single().watchOptions.isEmpty())
        assertEquals(3, builds)
    }

    @Test fun cancelledFixtureProjectionCanRetryWithoutReturningAPartialList() {
        val cache = SportsFixtureProjectionCache()
        var checks = 0
        try {
            cache.project(hub(), events(), now) { if (++checks == 4) throw CancellationException("obsolete") }
            fail("must cancel")
        } catch (_: CancellationException) { }
        val result = cache.project(hub(), events(), now) {}
        assertEquals(1, result.fixtures.single().watchOptions.size)
        assertEquals(1, result.detail!!.fixtures.single().watchOptions.size)
    }
}
