package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class SportsMatcherTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val all = SportsPreferences(true, SportsKind.entries.toSet())
    private val channel = channel("fixture", "Entertainment", "UK Entertainment")

    @Test fun firstVisitNeverChoosesSportsOrProducesSuggestions() {
        val f1 = channel("f1", "Sky Sports F1")
        val guide = mapOf(f1.id to listOf(program("Formula 1: Grand Prix")))
        assertEquals(SportsBrowseResult(), matchSportsGuide(listOf(f1), guide, SportsPreferences(), now))
        assertEquals(SportsBrowseResult(), matchSportsGuide(listOf(f1), guide, all.copy(completed = false), now))
    }

    @Test fun favoriteLeagueOrTeamMatchesAcrossCompetitionsAndEntertainmentChannels() {
        val programmes = listOf(
            program("Premier League: Arsenal v Chelsea"),
            program("UEFA Champions League: Liverpool vs Paris Saint-Germain", start = now + hour),
            program("La Liga: Barcelona vs Real Madrid", start = now + 2 * hour),
        )
        val interests = SportsPreferences(true, setOf(SportsKind.Soccer), setOf("premier-league"), setOf("liverpool"))
        val result = matchSportsGuide(listOf(channel), mapOf(channel.id to programmes), interests, now)
        assertEquals(programmes.take(2), result.events.map { it.program })
        assertEquals(setOf("liverpool", "psg"), result.events[1].matchedTeamIds)
        assertEquals(setOf("champions-league"), result.events[1].matchedLeagueIds)
        assertSame(channel, result.events.first().channel)
        assertEquals(3, matchSportsGuide(listOf(channel), mapOf(channel.id to programmes), all, now).events.size)
    }

    @Test fun sharedWordsAndUnrelatedSportsDoNotBecomeFavoriteTeamMatches() {
        val interests = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("manchester-united"))
        val titles = listOf("United vs City", "Leeds United v Manchester City", "United States v Canada", "Basketball: Spurs vs Lakers", "Tennis: Manchester United exhibition")
        val result = matchSportsGuide(listOf(channel), mapOf(channel.id to titles.map { program(it, category = "Soccer") }), interests, now)
        assertTrue(result.events.isEmpty())
        val proper = program("Man Utd vs Liverpool")
        assertEquals(listOf(proper), matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(proper)), interests, now).events.map { it.program })
    }

    @Test fun f1AndUfcNeedTheirSpecificIdentityNotOtherRacingOrGenericMma() {
        val accepted = listOf(program("Formula 1: Race"), program("F1: Qualifying", start = now + hour), program("UFC 321: Main card", start = now + 2 * hour))
        val rejected = listOf("Formula E: Race", "F1 Academy: Race", "Formula 2 Sprint", "MotoGP Grand Prix", "NASCAR", "MMA: Bellator", "Cricket: Indian Premier League", "Premier League Darts", "Tennis: ATP", "F10 Championship", "UFCX show")
        val result = matchSportsGuide(listOf(channel), mapOf(channel.id to accepted + rejected.map { program(it) }), all, now)
        assertEquals(accepted, result.events.map { it.program })
        assertEquals(listOf(SportsKind.F1, SportsKind.F1, SportsKind.UFC), result.events.map { it.sport })
    }

    @Test fun replayHighlightsDocumentariesAndStudioShowsAreNotEventsEvenWhenNamedLive() {
        val titles = listOf("Live highlights: Liverpool vs Arsenal", "Liverpool documentary", "UFC 321 Replay", "Formula 1 Classic", "Premier League Preview", "F1 Show", "UFC Embedded", "Football News")
        val programmes = titles.map { program(it, category = "Football") } +
            program("Inside Liverpool", category = "Football", description = "A documentary about the club.")
        assertTrue(matchSportsGuide(listOf(channel), mapOf(channel.id to programmes), all, now).events.isEmpty())
    }

    @Test fun exactProgrammeTimesDetermineOnNowUpcomingAndExpiry() {
        val live = program("UFC Fight Night", start = now - hour, end = now + hour)
        val future = program("Formula 1 Race", start = now + hour, end = now + 2 * hour)
        val ended = live.copy(endMillis = now)
        val invalid = future.copy(endMillis = future.startMillis)
        val far = future.copy(startMillis = now + SPORTS_GUIDE_HORIZON_MILLIS + 1, endMillis = now + SPORTS_GUIDE_HORIZON_MILLIS + hour)
        val dayLong = live.copy(endMillis = now + 24 * hour)
        val result = matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(future, ended, invalid, far, dayLong, live)), all, now)
        assertEquals(listOf(live, future), result.events.map { it.program })
        assertEquals(listOf(SportsEventState.OnNow, SportsEventState.Upcoming), result.events.map { it.state })
    }

    @Test fun identicalProgrammesCollapseOnlyWithinTheSameChannelAndOrphansAreIgnored() {
        val other = channel("other", "Other channel")
        val show = program("Premier League: Liverpool vs Arsenal")
        val guide = mapOf(channel.id to listOf(show, show.copy()), other.id to listOf(show), "orphan" to listOf(show))
        val result = matchSportsGuide(listOf(channel, channel, other), guide, all, now)
        assertEquals(2, result.events.size)
        assertEquals(setOf(channel.id, other.id), result.events.map { it.channel.id }.toSet())
    }

    @Test fun fallbackCandidatesNeedSpecificChannelIdentitiesAndNeverInventProgrammes() {
        val channels = listOf(
            channel("f1", "Sky Sports F1 HD"), channel("ufc", "UFC Fight Pass"),
            channel("epl", "Sky Sports Premier League"), channel("club", "LFC TV"),
            channel("generic-sky", "Sky Sports"), channel("generic-tnt", "TNT Sports 1"),
            channel("generic-espn", "ESPN"), channel("generic-group", "Channel 4", "Sport"),
            channel("formula-e", "Formula E"),
        )
        val result = matchSportsGuide(channels, emptyMap(), all, now)
        assertTrue(result.events.isEmpty())
        assertEquals(listOf("f1", "ufc", "epl", "club"), result.candidates.map { it.channel.id })
        val favorite = all.copy(sports = setOf(SportsKind.Soccer), soccerTeamIds = setOf("liverpool"))
        assertEquals(listOf("club"), matchSportsGuide(channels, emptyMap(), favorite, now).candidates.map { it.channel.id })
    }

    @Test fun titleAndCategoryEvidenceAreRequiredForDescriptionsAndCompetitionNamesAreDisambiguated() {
        val rejected = listOf(
            program("Evening entertainment", description = "Liverpool and Arsenal feature in tonight's stories."),
            program("Scottish Premier League: Celtic v Rangers"),
            program("AFC Champions League: football"),
        )
        val epl = all.copy(sports = setOf(SportsKind.Soccer), soccerLeagueIds = setOf("premier-league", "champions-league"))
        assertTrue(matchSportsGuide(listOf(channel), mapOf(channel.id to rejected), epl, now).events.isEmpty())
        val descriptionFixture = program("Premier League", description = "Liverpool meet Arsenal in today's match.")
        val liverpool = epl.copy(soccerLeagueIds = emptySet(), soccerTeamIds = setOf("liverpool"))
        assertEquals(listOf(descriptionFixture), matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(descriptionFixture)), liverpool, now).events.map { it.program })
    }

    @Test fun boundedResultsKeepNearestEventsAndSignalTruncation() {
        val programmes = (1..130).reversed().map { index -> program("UFC Fight Night $index", start = now + index * 60_000L, end = now + hour + index * 60_000L) }
        val result = matchSportsGuide(listOf(channel), mapOf(channel.id to programmes), all, now)
        assertTrue(result.truncated)
        assertEquals(120, result.events.size)
        assertEquals("UFC Fight Night 1", result.events.first().program.title)
        assertEquals("UFC Fight Night 120", result.events.last().program.title)
        val manyChannels = (1..30).map { channel("f1-$it", "Formula 1 $it") }
        val candidates = matchSportsGuide(manyChannels, emptyMap(), all, now)
        assertEquals(24, candidates.candidates.size)
        assertTrue(candidates.truncated)
    }

    @Test fun callerCanCancelProjectionAndUnknownFavoritesDoNotBroadenTheFeed() {
        val show = program("UFC Fight Night")
        assertThrows(CancellationException::class.java) {
            matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(show)), all, now) { throw CancellationException() }
        }
        val unknown = SportsPreferences(true, setOf(SportsKind.Soccer), soccerTeamIds = setOf("removed-club"))
        assertEquals(SportsBrowseResult(), matchSportsGuide(listOf(channel), mapOf(channel.id to listOf(program("Football"))), unknown, now))
    }

    private fun channel(id: String, name: String, group: String = "Sport") =
        LiveTvChannel(id, name, "http://fixture.invalid/$id", group = group)

    private fun program(title: String, start: Long = now - 60_000, end: Long = start + hour,
        category: String? = null, description: String? = null) = LiveTvProgram(title, start, end, description, category)
}
