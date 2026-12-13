package com.nuvio.tv.core.sports

import java.net.URI
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

private const val MAX_SPORTS_JSON_LENGTH = 2 * 1024 * 1024
private const val MAX_TEAMS = 500
private const val MAX_EVENTS = 1_000
private const val MAX_STANDINGS = 100
private val remoteId = Regex("[A-Za-z0-9_.-]{1,96}")
private val goalScore = Regex("[0-9]{1,3}")
private val datePrefix = Regex("^\\d{4}-\\d{2}-\\d{2}(?:$|[T ])")

/** Optional provider artwork enriches the supplied identity; metadata never renames it. */
internal fun parseEspnCompetition(raw: String, competition: SportsEntity): SportsEntity =
    enrichCompetition(sportsObject(raw), competition)

/** Public feed parsers are deliberately independent of IPTV sources and profile state. */
internal fun parseEspnTeams(raw: String, competition: SportsEntity): List<SportsEntity> {
    val root = sportsObject(raw)
    val sports = root["sports"] as? JsonArray ?: malformedSportsFeed()
    val result = linkedMapOf<SportsEntityKey, SportsEntity>()
    for (sport in sports.take(8)) {
        val sportObject = sport as? JsonObject ?: continue
        val leagues = sportObject["leagues"] as? JsonArray ?: malformedSportsFeed()
        for (league in leagues.take(32)) {
            val leagueObject = league as? JsonObject ?: continue
            val teams = leagueObject["teams"] as? JsonArray ?: malformedSportsFeed()
            for (row in teams.take(MAX_TEAMS)) {
                val team = (row as? JsonObject)?.get("team") as? JsonObject ?: continue
                parseTeam(team, competition)?.let { result.putIfAbsent(it.key, it) }
                if (result.size == MAX_TEAMS) return result.values.toList()
            }
        }
    }
    return result.values.toList()
}

internal fun parseEspnFixtures(raw: String, competition: SportsEntity): List<SportsFixture> {
    val root = sportsObject(raw)
    val events = root["events"] as? JsonArray ?: malformedSportsFeed()
    val enrichedCompetition = enrichCompetition(root, competition)
    val result = linkedMapOf<String, SportsFixture>()
    for (element in events.take(MAX_EVENTS)) {
        val event = element as? JsonObject ?: continue
        val eventId = event.text("id")?.takeIf(remoteId::matches) ?: continue
        val eventTitle = event.text("name") ?: event.text("shortName") ?: continue
        val competitions = event["competitions"] as? JsonArray ?: continue
        if (competition.sport == SportsKind.UFC) {
            // A fight card's event timestamp is valid card data. Its first bout is not
            // necessarily the main event and its numeric result is not a football score.
            fixture(event, event, enrichedCompetition, eventId, eventTitle, "card", emptyList())?.let { result[it.id] = it }
        }
        for (record in competitions.take(100)) {
            val contest = record as? JsonObject ?: continue
            val kind = contest.obj("type")?.let { it.text("text") ?: it.text("name") ?: it.text("abbreviation") }
            if (competition.sport == SportsKind.UFC && !isExplicitBout(kind)) continue
            val contestId = contest.text("id")?.takeIf(remoteId::matches)
            val id = when (competition.sport) {
                SportsKind.Soccer -> contestId ?: eventId
                // Session IDs are scoped to their weekend; no unstable array-position key.
                SportsKind.F1 -> contestId?.let { "$eventId:$it" } ?: continue
                SportsKind.UFC -> contestId?.let { "$eventId:bout:$it" } ?: continue
            }
            val status = parseStatus(contest.obj("status") ?: event.obj("status"))
            val participants = parseParticipants(contest, competition, status)
            val title = when {
                competition.sport == SportsKind.F1 && !kind.isNullOrBlank() -> "$eventTitle · $kind"
                competition.sport == SportsKind.UFC && participants.size >= 2 -> participants.take(2).joinToString(" vs ") { it.entity.name }
                else -> eventTitle
            }
            fixture(event, contest, enrichedCompetition, id, title,
                when (competition.sport) { SportsKind.Soccer -> "match"; SportsKind.F1 -> kind ?: "session"; SportsKind.UFC -> "bout" },
                participants)?.let { result[it.id] = it }
            if (result.size >= MAX_EVENTS) return result.values.take(MAX_EVENTS)
        }
    }
    return result.values.take(MAX_EVENTS)
}

internal fun parseEspnStandings(raw: String, competition: SportsEntity): List<SportsStanding> {
    val root = sportsObject(raw)
    val tables = mutableListOf<JsonArray>()
    fun collect(node: JsonObject, depth: Int) {
        node.obj("standings")?.let { table ->
            tables += table["entries"] as? JsonArray ?: malformedSportsFeed()
        }
        if (depth < 3) (node["children"] as? JsonArray)?.take(32)?.forEach { child ->
            (child as? JsonObject)?.let { collect(it, depth + 1) }
        }
    }
    collect(root, 0)
    if (tables.isEmpty()) {
        if ((root["children"] as? JsonArray)?.isEmpty() == true) return emptyList()
        malformedSportsFeed()
    }
    val result = linkedMapOf<SportsEntityKey, SportsStanding>()
    for (table in tables) for (element in table.take(MAX_STANDINGS)) {
        val row = element as? JsonObject ?: continue
        val team = row.obj("team")?.let { parseTeam(it, competition) } ?: continue
        val stats = (row["stats"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            .associateBy { it.text("name") }
        fun stat(name: String): Int? = stats[name]?.let { it.integer("value") ?: it.integer("displayValue") }
        result.putIfAbsent(team.key, SportsStanding(
            rank = stat("rank") ?: row.obj("note")?.integer("rank"), team = team,
            played = stat("gamesPlayed"), wins = stat("wins"), draws = stat("ties"), losses = stat("losses"),
            goalsFor = stat("pointsFor"), goalsAgainst = stat("pointsAgainst"), points = stat("points"),
        ))
        if (result.size == MAX_STANDINGS) return result.values.toList()
    }
    return result.values.toList()
}

private fun fixture(
    event: JsonObject,
    contest: JsonObject,
    competition: SportsEntity,
    id: String,
    title: String,
    kind: String,
    participants: List<SportsParticipant>,
): SportsFixture? {
    // F1 must have a session date. The envelope's date can be practice, not the race.
    val rawDate = contest.text("date") ?: contest.text("startDate")
        ?: event.text("date").takeUnless { competition.sport == SportsKind.F1 }
        ?: return null
    val date = rawDate.takeIf(datePrefix::containsMatchIn)?.take(10)?.let {
        runCatching { LocalDate.parse(it).toString() }.getOrNull()
    } ?: return null
    // ESPN commonly omits seconds ("2026-11-22T16:30Z"). ISO offset time accepts
    // that form as well as seconds/fractions without assuming a device timezone.
    val millis = runCatching { OffsetDateTime.parse(rawDate).toInstant().toEpochMilli() }.getOrNull()
    // Explicit provider uncertainty wins over a syntactically valid midnight timestamp.
    val validTime = contest.bool("timeValid") ?: event.bool("timeValid") ?: (millis != null)
    val statusObject = contest.obj("status") ?: event.obj("status")
    return SportsFixture(
        id = "espn:${namespace(competition)}:$id", sport = competition.sport, title = title.take(240),
        competition = competition, startMillis = millis.takeIf { validTime }, date = date,
        timeConfirmed = validTime && millis != null, status = parseStatus(statusObject),
        statusText = statusObject?.obj("type")?.let { it.text("shortDetail") ?: it.text("detail") ?: it.text("description") },
        participants = participants, kind = kind.take(80),
        eventVenue = contest.obj("venue")?.text("fullName"),
    )
}

private fun parseParticipants(
    contest: JsonObject,
    competition: SportsEntity,
    status: SportsFixtureStatus,
): List<SportsParticipant> = (contest["competitors"] as? JsonArray)?.take(60)?.mapNotNull { element ->
    val row = element as? JsonObject ?: return@mapNotNull null
    val entity = (row.obj("team") ?: row.obj("athlete"))?.let { parseTeam(it, competition) } ?: return@mapNotNull null
    val score = if (competition.sport == SportsKind.Soccer && status in setOf(SportsFixtureStatus.Live, SportsFixtureStatus.Finished)) {
        val value = row["score"]
        val primitive = value as? JsonPrimitive
        val structured = value as? JsonObject
        (primitive?.contentOrNull ?: structured?.text("displayValue") ?: structured?.text("value"))
            ?.takeIf(goalScore::matches)
            ?: structured?.integer("value")?.takeIf { it in 0..999 }?.toString()
    } else null
    SportsParticipant(entity, score,
        home = when (row.text("homeAway")) { "home" -> true; "away" -> false; else -> null },
        winner = row.bool("winner").takeIf { status == SportsFixtureStatus.Finished },
    )
}.orEmpty()

private fun parseTeam(team: JsonObject, competition: SportsEntity): SportsEntity? {
    val id = team.text("id")?.takeIf(remoteId::matches) ?: return null
    val name = team.text("displayName") ?: team.text("fullName") ?: team.text("name") ?: return null
    val aliases = listOfNotNull(name, team.text("name"), team.text("shortDisplayName"), team.text("abbreviation"))
        .filter { it.length <= 120 }.toSet()
    val competitionPath = competition.competitionId ?: competition.key.id
    // Global search can return unrelated clubs with a familiar name (for example
    // Liverpool in Uruguay). Name aliases only apply within supported competitions.
    val legacy = if (competition.sport == SportsKind.Soccer && SportsHubCatalog.competition(competitionPath) != null) SportsCatalog.soccerTeams.singleOrNull { choice ->
        choice.aliases.any { alias -> aliases.any { it.equals(alias, ignoreCase = true) } }
    }?.id else null
    return SportsEntity(
        key = SportsEntityKey("espn", SportsEntityKind.Team, "${namespace(competition)}:$id"),
        name = name.take(120), sport = competition.sport, logoUrl = logo(team),
        competitionId = competitionPath,
        legacyId = legacy, aliases = aliases,
    )
}

private fun parseStatus(status: JsonObject?): SportsFixtureStatus {
    val type = status?.obj("type") ?: return SportsFixtureStatus.Unknown
    val name = type.text("name").orEmpty().uppercase(Locale.ROOT)
    val description = type.text("description").orEmpty().uppercase(Locale.ROOT)
    return when {
        "POSTPON" in name || "POSTPON" in description -> SportsFixtureStatus.Postponed
        "CANCEL" in name || "ABANDON" in name || "CANCEL" in description || "ABANDON" in description -> SportsFixtureStatus.Cancelled
        "SUSPEND" in name || "DELAY" in name -> SportsFixtureStatus.Unknown
        type.text("state") == "post" || type.bool("completed") == true -> SportsFixtureStatus.Finished
        type.text("state") == "in" -> SportsFixtureStatus.Live
        type.text("state") == "pre" -> SportsFixtureStatus.Scheduled
        else -> SportsFixtureStatus.Unknown
    }
}

private fun isExplicitBout(kind: String?): Boolean = kind?.lowercase(Locale.ROOT)?.let {
    it == "fight" || it == "bout" || it == "main event" || it == "co-main event" || it.endsWith(" bout")
} == true

private fun namespace(competition: SportsEntity): String = when (competition.sport) {
    SportsKind.Soccer -> "soccer"; SportsKind.F1 -> "racing"; SportsKind.UFC -> "mma"
}

private fun enrichCompetition(root: JsonObject, competition: SportsEntity): SportsEntity {
    if (competition.key.provider != "espn" || competition.key.kind != SportsEntityKind.Competition) return competition
    val path = competition.competitionId ?: competition.key.id
    val sport = namespace(competition)
    if (!path.startsWith("$sport/") || path.count { it == '/' } != 1) return competition
    val slug = path.substringAfter('/')
    if (!remoteId.matches(slug)) return competition
    val leagues = buildList<JsonObject> {
        (root["leagues"] as? JsonArray)?.take(32)?.forEach { (it as? JsonObject)?.let(::add) }
        (root["sports"] as? JsonArray)?.take(8)?.forEach { element ->
            val parent = element as? JsonObject ?: return@forEach
            (parent["leagues"] as? JsonArray)?.take(32)?.forEach { (it as? JsonObject)?.let(::add) }
        }
    }
    val sportId = when (competition.sport) { SportsKind.Soccer -> "600"; SportsKind.F1 -> "2000"; SportsKind.UFC -> "3301" }
    val matches = leagues.filter { league ->
        if (league.text("slug") != slug) return@filter false
        // A supplied UID can verify both sport and numeric league identity. A slug
        // alone is accepted only when no contradictory provider identity accompanies it.
        val uid = league.text("uid") ?: return@filter true
        val id = league.text("id") ?: return@filter false
        uid == "s:$sportId~l:$id"
    }
    if (matches.mapNotNull { it.text("id") }.distinct().size > 1) return competition
    val image = matches.firstNotNullOfOrNull(::logo) ?: return competition
    return if (image == competition.logoUrl) competition else competition.copy(logoUrl = image)
}

private fun logo(team: JsonObject): String? {
    val logos = (team["logos"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    val ranked = logos.sortedBy { image ->
        val default = (image["rel"] as? JsonArray)?.any { (it as? JsonPrimitive)?.contentOrNull == "default" } == true
        (if (default) 0 else 10) + (if (image.integer("width") == 500) 0 else 1)
    }
    return (ranked.mapNotNull { it.text("href") } + listOfNotNull(team.text("logo"), team.obj("headshot")?.text("href")))
        .firstOrNull(::safeSportsImage)
}

private fun safeSportsImage(value: String): Boolean = value.length <= 2_048 && runCatching {
    val uri = URI(value)
    uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
        (uri.port == -1 || uri.port == 443)
}.getOrDefault(false)

private fun sportsObject(raw: String): JsonObject {
    if (raw.length > MAX_SPORTS_JSON_LENGTH) malformedSportsFeed()
    return try { Json.parseToJsonElement(raw) as? JsonObject ?: malformedSportsFeed() }
    catch (_: Exception) { malformedSportsFeed() }
}

private fun malformedSportsFeed(): Nothing = throw IllegalArgumentException("Sports data is unavailable")
private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.integer(key: String): Int? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.intOrNull ?: value.doubleOrNull?.takeIf { it.isFinite() && it % 1.0 == 0.0 && it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble() }?.toInt()
}
