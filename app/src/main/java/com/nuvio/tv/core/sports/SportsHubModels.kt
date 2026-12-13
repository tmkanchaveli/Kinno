package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.Serializable

@Serializable
enum class SportsEntityKind { Country, Competition, Team }

@Serializable
data class SportsEntityKey(val provider: String, val kind: SportsEntityKind, val id: String) {
    val storageKey: String get() = "$provider:${kind.name}:$id"
}

@Serializable
data class SportsEntity(
    val key: SportsEntityKey,
    val name: String,
    val sport: SportsKind = SportsKind.Soccer,
    val countryCode: String? = null,
    val countryName: String? = null,
    val logoUrl: String? = null,
    /** ESPN league path, separate from a team's stable cross-competition identity. */
    val competitionId: String? = null,
    val legacyId: String? = null,
    val aliases: Set<String> = emptySet(),
)

enum class SportsFixtureStatus { Scheduled, Live, Finished, Postponed, Cancelled, Unknown }

data class SportsParticipant(
    val entity: SportsEntity,
    val score: String? = null,
    val home: Boolean? = null,
    val winner: Boolean? = null,
)

/** A fixture's IPTV evidence never enters the shared public-data cache. */
data class SportsWatchOption(
    val channel: LiveTvChannel,
    val program: LiveTvProgram,
    val explanation: String,
    /** Competition-only guide evidence is a possible channel, never a confirmed match. */
    val fixtureConfirmed: Boolean = true,
)

data class SportsFixture(
    val id: String,
    val sport: SportsKind,
    val title: String,
    val competition: SportsEntity,
    val startMillis: Long?,
    val date: String?,
    val timeConfirmed: Boolean,
    val status: SportsFixtureStatus,
    val statusText: String? = null,
    val participants: List<SportsParticipant> = emptyList(),
    val watchOptions: List<SportsWatchOption> = emptyList(),
    /** A session/fight/card distinction, not inferred from a date alone. */
    val kind: String? = null,
    val eventVenue: String? = null,
)

data class SportsStanding(
    val rank: Int?,
    val team: SportsEntity,
    val played: Int? = null,
    val wins: Int? = null,
    val draws: Int? = null,
    val losses: Int? = null,
    val goalsFor: Int? = null,
    val goalsAgainst: Int? = null,
    val points: Int? = null,
)

/** Only authoritative current facts belong here; an event venue is not a club stadium. */
data class SportsTeamFacts(val manager: String? = null, val stadium: String? = null, val foundedYear: Int? = null)

data class SportsSearchState(
    val query: String = "",
    val countries: List<SportsEntity> = emptyList(),
    val competitions: List<SportsEntity> = emptyList(),
    val teams: List<SportsEntity> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val complete: Boolean = false,
    val updatedAtMillis: Long? = null,
)

data class SportsEntityDetailState(
    val entity: SportsEntity,
    val month: YearMonth = YearMonth.now(),
    val fixtures: List<SportsFixture> = emptyList(),
    val standings: List<SportsStanding> = emptyList(),
    val form: List<String> = emptyList(),
    val facts: SportsTeamFacts? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val updatedAtMillis: Long? = null,
    val stale: Boolean = false,
)

data class SportsHubState(
    val profileId: Int = 0,
    val storageVersion: Long = 0,
    val day: LocalDate = LocalDate.now(),
    val fixtures: List<SportsFixture> = emptyList(),
    val followedTeams: List<SportsEntity> = emptyList(),
    val followedCompetitions: List<SportsEntity> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val updatedAtMillis: Long? = null,
    val stale: Boolean = false,
    val search: SportsSearchState = SportsSearchState(),
    val detail: SportsEntityDetailState? = null,
    val coverageLabel: String = "Supported competitions · ESPN",
)

internal data class SportsDataPage<T>(val items: List<T>, val fetchedAtMillis: Long, val stale: Boolean = false)
