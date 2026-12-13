package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import kotlinx.serialization.Serializable

internal const val MAX_SPORTS_FOLLOWED_ENTITIES = 128

@Serializable
enum class SportsKind { Soccer, F1, UFC }

@Serializable
data class SportsPreferences(
    val completed: Boolean = false,
    val sports: Set<SportsKind> = emptySet(),
    val soccerLeagueIds: Set<String> = emptySet(),
    val soccerTeamIds: Set<String> = emptySet(),
    /** Versioned, provider-qualified favorites. Legacy slugs above remain intact. */
    val followedEntities: List<SportsEntity> = emptyList(),
)

data class SportsChoice(val id: String, val name: String, val aliases: Set<String>)

/** OnNow describes the guide interval, not an independently verified live competition. */
enum class SportsEventState { OnNow, Upcoming }

/** An existing guide programme and its exact channel; no event schedule is inferred. */
data class SportsEvent(
    val id: String,
    val sport: SportsKind,
    val channel: LiveTvChannel,
    val program: LiveTvProgram,
    val matchedLeagueIds: Set<String>,
    val matchedTeamIds: Set<String>,
    val state: SportsEventState,
)

/** A specific channel identity without evidence of which event it is showing. */
data class SportsChannelCandidate(val channel: LiveTvChannel, val sports: Set<SportsKind>)

data class SportsBrowseResult(
    val events: List<SportsEvent> = emptyList(),
    val candidates: List<SportsChannelCandidate> = emptyList(),
    val truncated: Boolean = false,
)

internal fun SportsPreferences.normalized(): SportsPreferences {
    val leagues = soccerLeagueIds.intersect(SportsCatalog.soccerLeagues.mapTo(mutableSetOf()) { it.id })
    val teams = soccerTeamIds.intersect(SportsCatalog.soccerTeams.mapTo(mutableSetOf()) { it.id })
    // A removed/unknown favorite must not silently broaden a previously narrow Soccer feed.
    val followed = followedEntities.filter { entity ->
        entity.key.kind != SportsEntityKind.Country && entity.key.provider.length in 1..32 &&
            entity.key.provider.isNotBlank() && entity.key.id.length in 1..128 && entity.key.id.isNotBlank() &&
            entity.name.isNotBlank() && entity.name.length <= 160 &&
            entity.countryCode.bounded(16) && entity.countryName.bounded(160) &&
            entity.logoUrl.bounded(2_048) && entity.competitionId.bounded(128) && entity.legacyId.bounded(128) &&
            entity.aliases.size <= 16 && entity.aliases.all { it.length <= 160 }
    }.distinctBy { it.key }.take(MAX_SPORTS_FOLLOWED_ENTITIES)
    val lostAllSoccerFavorites = SportsKind.Soccer in sports &&
        (soccerLeagueIds.isNotEmpty() || soccerTeamIds.isNotEmpty()) && leagues.isEmpty() && teams.isEmpty()
        && followed.none { it.sport == SportsKind.Soccer }
    val lostNewFavorites = sports.any { sport ->
        followedEntities.any { it.sport == sport && it.key.kind != SportsEntityKind.Country } &&
            followed.none { it.sport == sport } &&
            (sport != SportsKind.Soccer || (leagues.isEmpty() && teams.isEmpty()))
    }
    return copy(completed = completed && sports.isNotEmpty() && !lostAllSoccerFavorites && !lostNewFavorites,
        soccerLeagueIds = leagues, soccerTeamIds = teams, followedEntities = followed)
}

private fun String?.bounded(maximumLength: Int): Boolean = this == null || length <= maximumLength
