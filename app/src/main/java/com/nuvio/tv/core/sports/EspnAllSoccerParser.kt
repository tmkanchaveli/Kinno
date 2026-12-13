package com.nuvio.tv.core.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val ALL_SOCCER_MAX_BYTES = 2 * 1024 * 1024
private const val ALL_SOCCER_MAX_EVENTS = 1_000
private val allSoccerEventUid = Regex("s:600~l:([1-9][0-9]{0,17})~e:([1-9][0-9]{0,17})")
private val providerNumericId = Regex("[1-9][0-9]{0,17}")
private val competitionSlug = Regex("[A-Za-z0-9_.-]{1,96}")

internal data class EspnAllSoccerPage(val items: List<SportsFixture>, val truncated: Boolean)

/** The all-soccer feed identifies leagues numerically, without trustworthy names or API paths. */
internal fun parseEspnAllSoccerFixtures(
    raw: String,
    knownLeagues: Map<String, SportsEntity>,
): List<SportsFixture> = parseEspnAllSoccerPage(raw, knownLeagues).items

internal fun parseEspnAllSoccerPage(
    raw: String,
    knownLeagues: Map<String, SportsEntity>,
): EspnAllSoccerPage {
    val root = allSoccerObject(raw)
    val events = root["events"] as? JsonArray ?: unavailableAllSoccerFeed()
    // An exactly full provider page may also be capped. Rejected/duplicate records
    // cannot turn that incomplete input into a claim of complete coverage.
    val inputCapped = events.size >= ALL_SOCCER_MAX_EVENTS
    val groups = linkedMapOf<String, MutableList<JsonObject>>()
    for (element in events.take(ALL_SOCCER_MAX_EVENTS)) {
        val event = element as? JsonObject ?: continue
        val identity = allSoccerEventUid.matchEntire(event.text("uid").orEmpty()) ?: continue
        val leagueId = identity.groupValues[1]
        val eventId = identity.groupValues[2]
        if (event.text("id") != eventId) continue
        val contests = event["competitions"] as? JsonArray ?: continue
        val validContests = contests.take(100).mapNotNull { value ->
            val contest = value as? JsonObject ?: return@mapNotNull null
            val contestId = contest.text("id") ?: eventId
            if (!providerNumericId.matches(contestId)) return@mapNotNull null
            // Missing contest UIDs are common; an explicit contradictory identity is not evidence.
            if (contest.containsKey("uid") &&
                contest.text("uid") != "s:600~l:$leagueId~e:$eventId~c:$contestId") return@mapNotNull null
            contest
        }
        if (validContests.isEmpty()) continue
        groups.getOrPut(leagueId) { mutableListOf() } +=
            JsonObject(event + ("competitions" to JsonArray(validContests)))
    }
    val result = linkedMapOf<String, SportsFixture>()
    for ((leagueId, group) in groups) {
        val competition = knownLeagues[leagueId]?.takeIf {
            it.sport == SportsKind.Soccer && it.key.provider == "espn" && it.key.kind == SportsEntityKind.Competition
        } ?: SportsEntity(
            SportsEntityKey("espn", SportsEntityKind.Competition, "soccer:league:$leagueId"),
            "Soccer", SportsKind.Soccer,
        )
        val groupJson = JsonObject(mapOf("events" to JsonArray(group))).toString()
        for (fixture in parseEspnFixtures(groupJson, competition)) {
            // The existing parser gives soccer events and teams global sport-qualified IDs.
            result.putIfAbsent(fixture.id, fixture)
            if (result.size == ALL_SOCCER_MAX_EVENTS) return EspnAllSoccerPage(result.values.toList(), truncated = true)
        }
    }
    return EspnAllSoccerPage(result.values.toList(), truncated = inputCapped)
}

/** Populate the league identity cache only from an exact slug, numeric ID and sport-qualified UID. */
internal fun parseEspnCompetitionNumericId(raw: String, competition: SportsEntity): String? {
    if (competition.key.provider != "espn" || competition.key.kind != SportsEntityKind.Competition) return null
    val (sportPath, sportId) = when (competition.sport) {
        SportsKind.Soccer -> "soccer" to "600"
        SportsKind.F1 -> "racing" to "2000"
        SportsKind.UFC -> "mma" to "3301"
    }
    val path = competition.competitionId ?: competition.key.id
    if (!path.startsWith("$sportPath/") || path.count { it == '/' } != 1) return null
    val slug = path.substringAfter('/')
    if (!competitionSlug.matches(slug)) return null
    val root = allSoccerObject(raw)
    val leagues = buildList {
        (root["leagues"] as? JsonArray)?.take(32)?.forEach { (it as? JsonObject)?.let(::add) }
        (root["sports"] as? JsonArray)?.take(8)?.forEach { value ->
            val parent = value as? JsonObject ?: return@forEach
            (parent["leagues"] as? JsonArray)?.take(32)?.forEach { (it as? JsonObject)?.let(::add) }
        }
    }
    val identities = leagues.mapNotNull { league ->
        if (league.text("slug") != slug) return@mapNotNull null
        val id = league.text("id")?.takeIf(providerNumericId::matches) ?: return@mapNotNull null
        id.takeIf { league.text("uid") == "s:$sportId~l:$id" }
    }.distinct()
    return identities.singleOrNull()
}

private fun allSoccerObject(raw: String): JsonObject {
    if (raw.length > ALL_SOCCER_MAX_BYTES || raw.toByteArray(Charsets.UTF_8).size > ALL_SOCCER_MAX_BYTES) {
        unavailableAllSoccerFeed()
    }
    return try {
        Json.parseToJsonElement(raw) as? JsonObject ?: unavailableAllSoccerFeed()
    } catch (_: IllegalArgumentException) {
        unavailableAllSoccerFeed()
    }
}

private fun unavailableAllSoccerFeed(): Nothing = throw IllegalArgumentException("Sports data is unavailable")
private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
