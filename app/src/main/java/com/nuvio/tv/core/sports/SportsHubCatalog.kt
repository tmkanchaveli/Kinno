package com.nuvio.tv.core.sports

/** Supported public ESPN competition paths; these are coverage, never current-season club rosters. */
object SportsHubCatalog {
    val competitions: List<SportsEntity> = listOf(
        soccer("eng.1", "Premier League", "GB-ENG", "England", "premier-league"),
        soccer("esp.1", "La Liga", "ES", "Spain", "la-liga"),
        soccer("ger.1", "Bundesliga", "DE", "Germany", "bundesliga"),
        soccer("ita.1", "Serie A", "IT", "Italy", "serie-a"),
        soccer("fra.1", "Ligue 1", "FR", "France", "ligue-1"),
        soccer("uefa.champions", "UEFA Champions League", null, null, "champions-league"),
        soccer("uefa.europa", "UEFA Europa League", null, null, "europa-league"),
        soccer("uefa.europa.conf", "UEFA Conference League", null, null, "conference-league"),
        soccer("eng.fa", "FA Cup", "GB-ENG", "England", "fa-cup"),
        soccer("eng.league_cup", "EFL Cup", "GB-ENG", "England", "league-cup"),
        soccer("usa.1", "Major League Soccer", "US", "United States", "mls"),
        soccer("sco.1", "Scottish Premiership", "GB-SCT", "Scotland", "scottish-premiership"),
        soccer("ned.1", "Eredivisie", "NL", "Netherlands", "eredivisie"),
        soccer("por.1", "Primeira Liga", "PT", "Portugal", "primeira-liga"),
        soccer("fifa.world", "FIFA World Cup", null, null, "world-cup"),
        soccer("uefa.euro", "UEFA European Championship", null, null, "european-championship"),
        soccer("uefa.nations", "UEFA Nations League", null, null, "nations-league"),
        SportsEntity(SportsEntityKey("espn", SportsEntityKind.Competition, "racing/f1"), "Formula 1", SportsKind.F1,
            competitionId = "racing/f1", aliases = setOf("F1", "Formula One")),
        SportsEntity(SportsEntityKey("espn", SportsEntityKind.Competition, "mma/ufc"), "UFC", SportsKind.UFC,
            competitionId = "mma/ufc", aliases = setOf("Ultimate Fighting Championship")),
    )
    val countries: List<SportsEntity> = competitions.mapNotNull { league ->
        val code = league.countryCode ?: return@mapNotNull null
        SportsEntity(SportsEntityKey("espn", SportsEntityKind.Country, code), checkNotNull(league.countryName),
            countryCode = code, countryName = league.countryName)
    }.distinctBy { it.key }

    fun competition(id: String?): SportsEntity? = competitions.firstOrNull { it.competitionId == id }

    fun legacyTeam(choice: SportsChoice): SportsEntity = SportsEntity(
        SportsEntityKey("local", SportsEntityKind.Team, choice.id), choice.name,
        legacyId = choice.id, aliases = choice.aliases,
    )

    fun matchLegacy(team: SportsEntity): SportsEntity {
        if (team.sport != SportsKind.Soccer || competition(team.competitionId) == null) return team
        val names = (team.aliases + team.name).map(::normalizeSportsText).toSet()
        val matches = SportsCatalog.soccerTeams.filter { choice ->
            choice.aliases.any { normalizeSportsText(it) in names }
        }
        val choice = matches.singleOrNull() ?: return team
        return team.copy(legacyId = choice.id, aliases = (team.aliases + choice.aliases).take(16).toSet())
    }

    private fun soccer(path: String, name: String, country: String?, countryName: String?, legacyId: String): SportsEntity {
        val aliases = SportsCatalog.soccerLeagues.firstOrNull { it.id == legacyId }?.aliases.orEmpty()
        return SportsEntity(SportsEntityKey("espn", SportsEntityKind.Competition, "soccer/$path"), name,
            countryCode = country, countryName = countryName, competitionId = "soccer/$path", legacyId = legacyId, aliases = aliases)
    }
}

fun SportsPreferences.follows(entity: SportsEntity): Boolean = followedEntities.any { it.key == entity.key } ||
    when (entity.key.kind) {
        SportsEntityKind.Team -> entity.legacyId != null && entity.legacyId in soccerTeamIds
        SportsEntityKind.Competition -> entity.legacyId != null && entity.legacyId in soccerLeagueIds
        SportsEntityKind.Country -> false
    }

internal fun SportsPreferences.toggled(entity: SportsEntity): SportsPreferences {
    if (entity.key.kind == SportsEntityKind.Country) return this
    return if (follows(entity)) copy(
        followedEntities = followedEntities.filterNot { it.key == entity.key || (entity.legacyId != null && it.legacyId == entity.legacyId && it.key.kind == entity.key.kind) },
        soccerTeamIds = if (entity.key.kind == SportsEntityKind.Team) soccerTeamIds - entity.legacyId.orEmpty() else soccerTeamIds,
        soccerLeagueIds = if (entity.key.kind == SportsEntityKind.Competition) soccerLeagueIds - entity.legacyId.orEmpty() else soccerLeagueIds,
    ) else copy(sports = sports + entity.sport, followedEntities = (followedEntities + entity).distinctBy { it.key })
}
