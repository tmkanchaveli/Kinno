package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import java.text.Normalizer
import java.util.Locale
import java.util.PriorityQueue

const val SPORTS_GUIDE_HORIZON_MILLIS: Long = 48 * 60 * 60 * 1000L
private const val MAX_PROGRAMMES = 100_000
private const val MAX_EVENTS = 120
private const val MAX_CANDIDATES = 24
private const val MAX_PROGRAMME_DURATION = 12 * 60 * 60 * 1000L

private val marks = Regex("\\p{M}+")
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val matchup = Regex("(?:^|\\s)(?:v|vs|versus|at)(?:\\s|$)")
private val excludedProgrammeWords = setOf(
    "highlights", "highlight", "replay", "repeat", "rerun", "encore", "classic",
    "documentary", "documentaries", "preview", "review", "news", "magazine", "studio",
    "analysis", "interview", "interviews", "stories", "greatest", "best of", "countdown",
    "press conference", "weigh in", "build up", "match of the day", "soccer am", "prediction", "predictions",
    "f1 show", "ufc embedded", "ufc unleashed",
)
private val otherSports = setOf(
    "american football", "canadian football", "australian football", "aussie rules", "gaelic",
    "nfl", "ncaa", "super bowl", "rugby", "basketball", "nba", "baseball", "mlb", "hockey",
    "nhl", "cricket", "ipl", "tennis", "atp", "wta", "volleyball", "handball", "badminton",
    "darts", "snooker", "golf", "boxing", "cycling", "swimming", "wrestling", "wwe",
)
private val otherRacing = setOf("formula e", "formula 2", "formula 3", "f2", "f3", "f1 academy", "motogp", "nascar", "indycar")
private val f1Words = setOf("formula 1", "formula one", "f1")
private val ufcWords = setOf("ufc", "ultimate fighting championship")
private val soccerWords = setOf("soccer", "football")
private val ambiguousProviderNames = setOf("united", "city", "football", "soccer", "racing", "athletic", "sporting", "club")
private val leagueIndex = PhraseIndex(SportsCatalog.soccerLeagues)
private val teamIndex = PhraseIndex(SportsCatalog.soccerTeams)

/** Whole phrases only: Manchester United never acquires the ambiguous alias 'United'. */
internal fun normalizeSportsText(value: String): String = separators.replace(
    marks.replace(Normalizer.normalize(value, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT), " ",
).trim()

private fun hasPhrase(text: String, phrase: String): Boolean {
    var start = text.indexOf(phrase)
    while (start >= 0) {
        val end = start + phrase.length
        if ((start == 0 || text[start - 1] == ' ') && (end == text.length || text[end] == ' ')) return true
        start = text.indexOf(phrase, start + 1)
    }
    return false
}
private fun hasAny(text: String, phrases: Set<String>): Boolean = phrases.any { hasPhrase(text, it) }

private class PhraseIndex(choices: List<SportsChoice>) {
    private val byFirstWord = choices.flatMap { choice ->
        choice.aliases.map { normalizeSportsText(it) to choice.id }.distinct()
    }.groupBy { (phrase, _) -> phrase.substringBefore(' ') }

    fun matches(text: String): Set<String> {
        val result = linkedSetOf<String>()
        val padded = " $text "
        for (word in text.split(' ').distinct()) {
            for ((phrase, id) in byFirstWord[word].orEmpty()) {
                if (padded.contains(" $phrase ")) result += id
            }
        }
        return result
    }
}

private data class RecognizedSport(val sport: SportsKind, val leagues: Set<String>, val teams: Set<String>)

private fun leagueMatches(text: String, additional: PhraseIndex? = null): Set<String> =
    (leagueIndex.matches(text) + additional?.matches(text).orEmpty()).filterNotTo(linkedSetOf()) { id ->
    (id == "premier-league" && hasAny(text, setOf("scottish premier league", "indian premier league"))) ||
        (id == "champions-league" && hasAny(text, setOf("afc champions league", "caf champions league", "concacaf champions league")))
}

internal fun sportsProgrammeMayMatch(program: LiveTvProgram, sport: SportsKind): Boolean {
    if (program.endMillis <= program.startMillis ||
        program.endMillis.toDouble() - program.startMillis.toDouble() > MAX_PROGRAMME_DURATION) return false
    val title = normalizeSportsText(program.title.take(512))
    val category = normalizeSportsText(program.category.orEmpty().take(128))
    val description = normalizeSportsText(program.description.orEmpty().take(2_048))
    if (excludedSportsProgramme(title, category, description)) return false
    val evidence = "$title $category"
    if (hasAny(evidence, otherSports)) return false
    val f1 = hasAny(evidence, f1Words) && !hasAny(evidence, otherRacing)
    val ufc = hasAny(evidence, ufcWords)
    return when (sport) {
        SportsKind.Soccer -> !f1 && !ufc && !hasAny(evidence, otherRacing)
        SportsKind.F1 -> f1 && !ufc
        SportsKind.UFC -> ufc && !f1
    }
}

private fun excludedSportsProgramme(title: String, category: String, description: String): Boolean =
    title.isBlank() || hasAny("$title $category", excludedProgrammeWords) ||
        listOf("documentary", "a documentary", "highlights", "live highlights", "replay", "repeat", "a look back", "a review", "a preview", "latest news")
            .any { description == it || description.startsWith("$it ") }

private fun recognizeProgramme(program: LiveTvProgram, extraTeams: PhraseIndex?, extraLeagues: PhraseIndex?): RecognizedSport? {
    val title = normalizeSportsText(program.title.take(512))
    val category = normalizeSportsText(program.category.orEmpty().take(128))
    val description = normalizeSportsText(program.description.orEmpty().take(2_048))
    if (excludedSportsProgramme(title, category, description)) return null
    // A guide may put the fixture in its description. Broad narrative mentions alone never
    // establish the sport: title/category or a two-club matchup must supply that evidence.
    val evidence = "$title $category"
    val allText = "$evidence $description"
    if (hasAny(evidence, otherSports)) return null
    val isF1 = hasAny(evidence, f1Words) && !hasAny(evidence, otherRacing)
    val isUfc = hasAny(evidence, ufcWords)
    if (isF1 && isUfc) return null
    if (isF1) return RecognizedSport(SportsKind.F1, emptySet(), emptySet())
    if (isUfc) return RecognizedSport(SportsKind.UFC, emptySet(), emptySet())
    if (hasAny(evidence, otherRacing)) return null

    val titleLeagues = leagueMatches(evidence, extraLeagues)
    val titleTeams = teamIndex.matches(title) + extraTeams?.matches(title).orEmpty()
    val fixture = (matchup.containsMatchIn(title) || '@' in program.title) && titleTeams.size >= 2
    if (!fixture && titleLeagues.isEmpty() && !hasAny(evidence, soccerWords)) return null
    return RecognizedSport(SportsKind.Soccer, leagueMatches(allText, extraLeagues), teamIndex.matches(allText) + extraTeams?.matches(allText).orEmpty())
}

private fun SportsPreferences.follows(sport: RecognizedSport, leagueIds: Set<String>, teamIds: Set<String>): Boolean {
    if (sport.sport !in sports) return false
    if (sport.sport != SportsKind.Soccer) return true
    return (leagueIds.isEmpty() && teamIds.isEmpty()) ||
        sport.leagues.any { it in leagueIds } || sport.teams.any { it in teamIds }
}

/** CPU-only projection of current source data. Call off the UI thread; no network work occurs. */
fun matchSportsGuide(
    channels: List<LiveTvChannel>,
    programs: Map<String, List<LiveTvProgram>>,
    preferences: SportsPreferences,
    nowMillis: Long,
    checkCancelled: () -> Unit = {},
): SportsBrowseResult {
    if (!preferences.completed || preferences.sports.isEmpty()) return SportsBrowseResult()
    val interests = preferences.normalized()
    if (!interests.completed) return SportsBrowseResult()
    fun extraIndex(kind: SportsEntityKind): PhraseIndex? = interests.followedEntities
        .filter { it.sport == SportsKind.Soccer && it.key.kind == kind }
        .map { entity -> SportsChoice(entity.key.storageKey, entity.name,
            (entity.aliases + entity.name).filter { alias ->
                val normalized = normalizeSportsText(alias)
                normalized.length >= 3 && normalized !in ambiguousProviderNames
            }.toSet()) }
        .takeIf { it.isNotEmpty() }?.let(::PhraseIndex)
    val extraTeams = extraIndex(SportsEntityKind.Team)
    val extraLeagues = extraIndex(SportsEntityKind.Competition)
    val followedLeagueIds = interests.soccerLeagueIds + interests.followedEntities.filter { it.sport == SportsKind.Soccer && it.key.kind == SportsEntityKind.Competition }.map { it.key.storageKey }
    val followedTeamIds = interests.soccerTeamIds + interests.followedEntities.filter { it.sport == SportsKind.Soccer && it.key.kind == SportsEntityKind.Team }.map { it.key.storageKey }
    val horizon = if (nowMillis > Long.MAX_VALUE - SPORTS_GUIDE_HORIZON_MILLIS) Long.MAX_VALUE
        else nowMillis + SPORTS_GUIDE_HORIZON_MILLIS
    val order = compareBy<SportsEvent> { if (it.state == SportsEventState.OnNow) 0 else 1 }
        .thenBy { it.program.startMillis }.thenBy { it.channel.name }.thenBy { it.id }
    val retained = PriorityQueue(MAX_EVENTS, order.reversed())
    val retainedIds = hashSetOf<String>()
    val seenChannels = hashSetOf<String>()
    var scanned = 0
    var truncated = false

    channelLoop@ for (channel in channels) {
        if (!seenChannels.add(channel.id)) continue
        for (program in programs[channel.id].orEmpty()) {
            if (scanned >= MAX_PROGRAMMES) { truncated = true; break@channelLoop }
            if (scanned++ % 64 == 0) checkCancelled()
            if (program.endMillis <= nowMillis || program.startMillis > horizon ||
                program.endMillis <= program.startMillis ||
                program.endMillis.toDouble() - program.startMillis.toDouble() > MAX_PROGRAMME_DURATION) continue
            val recognized = recognizeProgramme(program, extraTeams, extraLeagues) ?: continue
            if (!interests.follows(recognized, followedLeagueIds, followedTeamIds)) continue
            val id = "${channel.id}:${program.startMillis}:${program.endMillis}:${normalizeSportsText(program.title.take(512))}"
            if (id in retainedIds) continue
            val event = SportsEvent(id, recognized.sport, channel, program, recognized.leagues, recognized.teams,
                if (program.isAiringAt(nowMillis)) SportsEventState.OnNow else SportsEventState.Upcoming)
            if (retained.size == MAX_EVENTS) {
                truncated = true
                if (order.compare(event, retained.peek()) >= 0) continue
                retainedIds.remove(retained.remove().id)
            }
            retained += event
            retainedIds += id
        }
    }
    checkCancelled()
    val events = retained.sortedWith(order)
    val eventChannels = events.mapTo(hashSetOf()) { it.channel.id }
    val candidates = mutableListOf<SportsChannelCandidate>()
    seenChannels.clear()
    for ((index, channel) in channels.withIndex()) {
        if (index % 64 == 0) checkCancelled()
        if (!seenChannels.add(channel.id) || channel.id in eventChannels) continue
        val matches = candidateSports(channel, interests, extraTeams, extraLeagues, followedLeagueIds, followedTeamIds)
        if (matches.isEmpty()) continue
        if (candidates.size == MAX_CANDIDATES) { truncated = true; break }
        candidates += SportsChannelCandidate(channel, matches)
    }
    return SportsBrowseResult(events, candidates, truncated)
}

private fun candidateSports(channel: LiveTvChannel, preferences: SportsPreferences, extraTeams: PhraseIndex?, extraLeagues: PhraseIndex?, followedLeagueIds: Set<String>, followedTeamIds: Set<String>): Set<SportsKind> {
    val name = normalizeSportsText(channel.name.take(512))
    if (hasAny(name, otherSports)) return emptySet()
    return buildSet {
        if (SportsKind.F1 in preferences.sports && hasAny(name, f1Words) && !hasAny(name, otherRacing)) add(SportsKind.F1)
        if (SportsKind.UFC in preferences.sports && hasAny(name, ufcWords)) add(SportsKind.UFC)
        if (SportsKind.Soccer in preferences.sports) {
            val leagues = leagueMatches(name, extraLeagues)
            val teams = teamIndex.matches(name) + extraTeams?.matches(name).orEmpty()
            val dedicated = leagues.isNotEmpty() || hasAny(name, setOf("sky sports football", "fox soccer")) ||
                (teams.isNotEmpty() && (hasPhrase(name, "tv") || matchup.containsMatchIn(name)))
            if (dedicated && preferences.follows(RecognizedSport(SportsKind.Soccer, leagues, teams), followedLeagueIds, followedTeamIds)) add(SportsKind.Soccer)
        }
    }
}
