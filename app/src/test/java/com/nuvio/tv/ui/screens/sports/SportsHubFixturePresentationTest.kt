package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.sports.SportsEntity
import com.nuvio.tv.core.sports.SportsEntityKey
import com.nuvio.tv.core.sports.SportsEntityKind
import com.nuvio.tv.core.sports.SportsFixture
import com.nuvio.tv.core.sports.SportsFixtureStatus
import com.nuvio.tv.core.sports.SportsKind
import com.nuvio.tv.core.sports.SportsParticipant
import org.junit.Assert.assertEquals
import org.junit.Test

class SportsHubFixturePresentationTest {
    private val competition = SportsEntity(
        SportsEntityKey("fixture", SportsEntityKind.Competition, "league"), "Synthetic league")
    private val spain = SportsParticipant(SportsEntity(
        SportsEntityKey("fixture", SportsEntityKind.Team, "spain"), "Spain"), score = "0", home = true)
    private val england = SportsParticipant(SportsEntity(
        SportsEntityKey("fixture", SportsEntityKind.Team, "england"), "England"), score = "2", home = false)
    private val fixture = SportsFixture("synthetic", SportsKind.Soccer, "England at Spain",
        competition, null, null, false, SportsFixtureStatus.Live, participants = listOf(spain, england))

    @Test fun awayAtHomeProviderTitleDisplaysInTheSameOrderAsScores() {
        assertEquals("Spain vs England", fixture.hubDisplayTitle("vs"))
        assertEquals(listOf("0", "2"), fixture.participants.map { it.score })
        assertEquals("England at Spain", fixture.title)
    }

    @Test fun providerParticipantOrderIsPreservedEvenWhenAwayComesFirst() {
        val awayFirst = fixture.copy(participants = listOf(england, spain))
        assertEquals("England vs Spain", awayFirst.hubDisplayTitle("vs"))
        assertEquals(listOf("2", "0"), awayFirst.participants.map { it.score })
    }

    @Test fun incompleteSoccerPairsAndOtherSportsKeepTheProviderTitle() {
        listOf(emptyList(), listOf(spain), listOf(spain, england, spain),
            listOf(spain, england.copy(entity = england.entity.copy(name = " ")))).forEach { participants ->
            assertEquals(fixture.title, fixture.copy(participants = participants).hubDisplayTitle("vs"))
        }
        listOf(SportsKind.F1, SportsKind.UFC).forEach { sport ->
            assertEquals(fixture.title, fixture.copy(sport = sport).hubDisplayTitle("vs"))
        }
    }

    @Test fun displayUsesTheLocalizedMatchupSeparator() {
        assertEquals("Spain gegen England", fixture.hubDisplayTitle("gegen"))
    }
}
