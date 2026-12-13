package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsFixtureWatchMatcherTest {
    private val kickoff = 1_800_000_000_000L
    private val minute = 60_000L

    @Test fun nationalTeamsMatchRawGuideWithoutAStaticCatalogOrFavorite() {
        val channel = LiveTvChannel("bbc", "BBC Two", "https://example.invalid/bbc")
        val programme = LiveTvProgram("International Football", kickoff - 30 * minute, kickoff + 120 * minute,
            "Live coverage of Scotland's Nations League trip to Switzerland.")
        val fixture = soccer().copy(competition = nations(), participants = listOf(
            participant("switzerland", "Switzerland"), participant("scotland", "Scotland")))
        val result = SportsFixtureWatchIndex(listOf(channel), mapOf(channel.id to listOf(programme))).match(fixture)
        assertEquals(listOf(channel), result.map { it.channel })
        assertTrue(result.single().fixtureConfirmed)
    }

    @Test fun genericCompetitionChannelsAreExplicitPossibilitiesAfterExactMatches() {
        val events = listOf(event("generic", "Live: UEFA Nations League 26/27"),
            event("exact", "UEFA Nations League: Arsenal vs Liverpool"),
            event("other-teams", "UEFA Nations League: Germany vs Netherlands"),
            event("other-competition", "CONCACAF Nations League"),
            event("highlights", "UEFA Nations League Highlights"),
            event("replay", "UEFA Nations League", description = "Replay of yesterday's match"))
        val result = index(events).match(soccer().copy(competition = nations()))
        assertEquals(listOf("exact", "generic"), result.map { it.channel.id })
        assertTrue(result.first().fixtureConfirmed)
        assertTrue(!result.last().fixtureConfirmed)
    }

    @Test fun finishedFixturesAndExpiredGuideSlotsHaveNoWatchLinks() {
        val index = index(listOf(event("exact", "Arsenal vs Liverpool")))
        assertTrue(index.match(soccer().copy(status = SportsFixtureStatus.Finished)).isEmpty())
        assertTrue(index.match(soccer(), kickoff + 120 * minute).isEmpty())
    }

    @Test fun providerThreeLetterTeamAliasesCanMatchButNotInsideOtherWords() {
        val fixture = soccer().copy(participants = listOf(
            participant("germany", "Germany", aliases = setOf("GER")),
            participant("netherlands", "Netherlands", aliases = setOf("NED"))))
        assertEquals(listOf("exact"), index(listOf(event("exact", "Football: GER v NED"),
            event("partial", "Football: GER v NEDERLAND"))).match(fixture).map { it.channel.id })
    }

    @Test fun rawGuideRejectsReplaysOtherSportsInvalidDurationsAndOrphanChannels() {
        val channel = LiveTvChannel("loaded", "Sports", "https://example.invalid/loaded")
        fun programme(title: String) = LiveTvProgram(title, kickoff, kickoff + 120 * minute)
        val index = SportsFixtureWatchIndex(listOf(channel), mapOf(
            channel.id to listOf(programme("Arsenal vs Liverpool Replay"),
                programme("Basketball: Arsenal vs Liverpool"), programme("Arsenal vs Liverpool").copy(endMillis = kickoff),
                programme("Arsenal vs Liverpool").copy(endMillis = kickoff + 13 * 60 * minute)),
            "removed" to listOf(programme("Arsenal vs Liverpool"))))
        assertTrue(index.match(soccer()).isEmpty())
    }

    private fun nations() = checkNotNull(SportsHubCatalog.competition("soccer/uefa.nations"))

    @Test fun nationalTeamsMentionedOnlyInTravelDescriptionsDoNotCreateMatchLinks() {
        val fixture = soccer().copy(competition = nations(), participants = listOf(
            participant("switzerland", "Switzerland"), participant("scotland", "Scotland")))
        val result = index(listOf(event("travel", "Railway Journeys", description = "Explore Scotland and Switzerland."),
            event("football", "International Football", description = "Scotland travel to Switzerland."),
            event("matchup", "Switzerland vs Scotland"))).match(fixture)
        assertEquals(listOf("football", "matchup"), result.map { it.channel.id })
    }

    @Test fun soccerRequiresBothParticipantsAndNearbyGuideTime() {
        val exact = event("exact", "Football: Arsenal vs Liverpool")
        val description = event("description", "Premier League", description = "Arsenal host Liverpool.")
        val index = index(listOf(
            event("one", "Football: Arsenal vs Chelsea"),
            event("generic", "Premier League: Live football"),
            event("later", "Arsenal vs Liverpool", start = kickoff + 61 * minute),
            event("ended", "Arsenal vs Liverpool", start = kickoff - 120 * minute, end = kickoff - 16 * minute),
            event("different-sport", "Arsenal vs Liverpool", sport = SportsKind.UFC),
            exact, description,
        ))

        val result = index.match(soccer().copy(competition = checkNotNull(SportsHubCatalog.competition("soccer/eng.1"))))

        assertEquals(listOf("exact", "description"), result.filter { it.fixtureConfirmed }.map { it.channel.id })
        assertEquals(listOf("generic"), result.filterNot { it.fixtureConfirmed }.map { it.channel.id })
        assertSame(exact.channel, result[0].channel)
        assertSame(exact.program, result[0].program)
    }

    @Test fun unconfirmedOrMissingKickoffNeverAcquiresWatchEvidence() {
        val index = index(listOf(event("match", "Arsenal vs Liverpool")))
        assertTrue(index.match(soccer().copy(startMillis = null)).isEmpty())
        assertTrue(index.match(soccer().copy(timeConfirmed = false)).isEmpty())
    }

    @Test fun cancelledAndPostponedFixturesNeverAcquireWatchEvidence() {
        val index = index(listOf(event("match", "Arsenal vs Liverpool")))
        for (status in listOf(SportsFixtureStatus.Cancelled, SportsFixtureStatus.Postponed)) {
            assertTrue(index.match(soccer().copy(status = status)).isEmpty())
        }
    }

    @Test fun genericClubAliasesAndPartialNamesDoNotEstablishBothParticipants() {
        val fixture = soccer().copy(participants = listOf(
            participant("manchester-united", "Manchester United", aliases = setOf("United")),
            participant("manchester-city", "Manchester City", aliases = setOf("City")),
        ))
        val index = index(listOf(
            event("generic", "Football: United vs City"),
            event("partial", "Manchester Unitedville vs Manchester City"),
            event("proper", "Manchester United vs Manchester City"),
        ))
        assertEquals(listOf("proper"), index.match(fixture).map { it.channel.id })
    }

    @Test fun duplicateGuideEntriesCollapsePerChannelButAlternateChannelsRemain() {
        val first = event("one", "Arsenal vs Liverpool", channelName = "Sports")
        val second = event("two", "Arsenal vs Liverpool", channelName = "Sports")
        val index = index(listOf(first, first.copy(id = "duplicate"), second))
        assertEquals(listOf("one", "two"), index.match(soccer()).map { it.channel.id })
    }

    @Test fun f1NumberedPracticeRequiresTheSameSessionAndGrandPrix() {
        val index = index(listOf(
            event("practice-two", "Formula 1 Australian Grand Prix Practice 2", SportsKind.F1),
            event("unspecified", "Formula 1 Australian Grand Prix Practice", SportsKind.F1),
            event("other-place", "Formula 1 Singapore Grand Prix Practice 1", SportsKind.F1),
            event("correct", "Formula 1 Australian Grand Prix Practice 1", SportsKind.F1),
        ))
        assertEquals(listOf("correct"), index.match(f1("Australian Grand Prix", "Practice 1")).map { it.channel.id })
    }

    @Test fun f1GrandPrixRaceDoesNotAcquireSprintOrQualifyingLinks() {
        val index = index(listOf(
            event("sprint", "Formula 1 Australian Grand Prix Sprint Race", SportsKind.F1),
            event("qualifying", "Formula 1 Australian Grand Prix Qualifying", SportsKind.F1),
            event("other-place", "Formula 1 Singapore Grand Prix Race", SportsKind.F1),
            event("correct", "Formula 1 Australian Grand Prix Race", SportsKind.F1),
        ))
        assertEquals(listOf("correct"), index.match(f1("Australian Grand Prix", "Race")).map { it.channel.id })
    }

    @Test fun genericF1ProgrammeDoesNotProveAGrandPrixOrSession() {
        val index = index(listOf(event("generic", "Formula 1 Race", SportsKind.F1)))
        assertTrue(index.match(f1("Australian Grand Prix", "Race")).isEmpty())
    }

    @Test fun ufcCardNumberIsWholeAndNeverInferredFromGenericMma() {
        val index = index(listOf(
            event("other-card", "UFC 320 Main Card", SportsKind.UFC),
            event("prefix", "UFC 3210 Main Card", SportsKind.UFC),
            event("generic", "UFC Fight Night", SportsKind.UFC),
            event("mma", "MMA Main Card", SportsKind.UFC),
            event("correct", "UFC 321 Main Card", SportsKind.UFC),
        ))
        assertEquals(listOf("correct"), index.match(ufc("UFC 321", "card")).map { it.channel.id })
    }

    @Test fun ufcBoutNeedsBothFightersRatherThanAnUnidentifiedCardOrOneFighter() {
        val bout = ufc("Alex Pereira vs Magomed Ankalaev", "bout").copy(participants = listOf(
            participant("fighter-one", "Alex Pereira", SportsKind.UFC),
            participant("fighter-two", "Magomed Ankalaev", SportsKind.UFC),
        ))
        val index = index(listOf(
            event("card", "UFC 321 Main Card", SportsKind.UFC),
            event("one-fighter", "UFC: Alex Pereira vs Another Fighter", SportsKind.UFC),
            event("correct", "UFC: Alex Pereira vs Magomed Ankalaev", SportsKind.UFC),
        ))
        assertEquals(listOf("correct"), index.match(bout).map { it.channel.id })
    }

    @Test fun watchOptionsAreBoundedWithoutCollapsingDifferentChannelIdentities() {
        val index = index((1..12).map { event("channel-$it", "Arsenal vs Liverpool") })
        assertEquals((1..8).map { "channel-$it" }, index.match(soccer()).map { it.channel.id })
    }

    private fun index(events: List<SportsEvent>) = SportsFixtureWatchIndex(
        events.map { it.channel }, events.groupBy { it.channel.id }.mapValues { (_, rows) ->
            rows.map { if (it.sport == SportsKind.Soccer) it.program else it.program.copy(category = it.sport.name) }
        },
    )

    private fun soccer() = fixture(SportsKind.Soccer, "Arsenal vs Liverpool", "match").copy(
        participants = listOf(participant("arsenal", "Arsenal"), participant("liverpool", "Liverpool")),
    )

    private fun f1(title: String, session: String) = fixture(SportsKind.F1, "$title · $session", session)
    private fun ufc(title: String, kind: String) = fixture(SportsKind.UFC, title, kind)

    private fun fixture(sport: SportsKind, title: String, kind: String) = SportsFixture(
        id = "fixture", sport = sport, title = title,
        competition = SportsEntity(SportsEntityKey("fixture", SportsEntityKind.Competition, sport.name), sport.name, sport),
        startMillis = kickoff, date = "2027-01-15", timeConfirmed = true,
        status = SportsFixtureStatus.Scheduled, kind = kind,
    )

    private fun participant(id: String, name: String, sport: SportsKind = SportsKind.Soccer, aliases: Set<String> = emptySet()) =
        SportsParticipant(SportsEntity(SportsEntityKey("fixture", SportsEntityKind.Team, id), name, sport, aliases = aliases))

    private fun event(
        id: String,
        title: String,
        sport: SportsKind = SportsKind.Soccer,
        start: Long = kickoff - 15 * minute,
        end: Long = kickoff + 120 * minute,
        description: String? = null,
        channelName: String = id,
    ) = SportsEvent(
        id, sport, LiveTvChannel(id, channelName, "https://fixture.invalid/$id"),
        LiveTvProgram(title, start, end, description), emptySet(), emptySet(), SportsEventState.Upcoming,
    )
}
