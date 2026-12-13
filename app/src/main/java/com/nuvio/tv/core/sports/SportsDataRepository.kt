package com.nuvio.tv.core.sports

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Public facts only. Profile favorites and private IPTV/channel matching never enter this cache. */
@Singleton
class SportsDataRepository internal constructor(
    private val transport: SportsPublicTransport,
    private val wallTimeMillis: () -> Long,
    private val timeZone: () -> ZoneId,
) {
    @Inject constructor(transport: SportsPublicTransport) : this(transport, System::currentTimeMillis, ZoneId::systemDefault)
    private val directoryMutex = Mutex()
    private val teamDirectory = LinkedHashMap<String, SportsDataPage<SportsEntity>>()
    private val competitionDirectory = ConcurrentHashMap<String, SportsEntity>()
    private val numericCompetitionDirectory = ConcurrentHashMap<String, SportsEntity>()
    private val dayFormat = DateTimeFormatter.BASIC_ISO_DATE

    internal suspend fun teams(competition: SportsEntity, force: Boolean = false, interactive: Boolean = false): SportsDataPage<SportsEntity> = withContext(Dispatchers.IO) {
        val path = checkedPath(competition)
        val cached = directoryMutex.withLock { teamDirectory[path] }
        val now = wallTimeMillis()
        if (!force && cached != null && now >= cached.fetchedAtMillis && now - cached.fetchedAtMillis < DAY) return@withContext cached
        val url = "$SITE$path/teams?limit=1000"
        val response = if (interactive) transport.getInteractive(url, DAY, force) else transport.get(url, DAY, force)
        val enriched = rememberCompetition(response.body, competition)
        val result = SportsDataPage(parseEspnTeams(response.body, enriched).map(SportsHubCatalog::matchLegacy), response.fetchedAtMillis, response.stale)
        directoryMutex.withLock { teamDirectory[path] = result }
        result
    }

    internal suspend fun knownTeams(): List<SportsEntity> = directoryMutex.withLock {
        teamDirectory.values.flatMap { it.items }.distinctBy { it.key }
    }

    internal suspend fun followed(preferences: SportsPreferences): Pair<List<SportsEntity>, List<SportsEntity>> {
        val known = knownTeams()
        val teams = preferences.followedEntities.filter { it.key.kind == SportsEntityKind.Team }.toMutableList()
        SportsCatalog.soccerTeams.filter { it.id in preferences.soccerTeamIds }.forEach { choice ->
            teams += known.firstOrNull { it.legacyId == choice.id } ?: SportsHubCatalog.legacyTeam(choice)
        }
        val leagues = preferences.followedEntities.filter { it.key.kind == SportsEntityKind.Competition } +
            SportsHubCatalog.competitions.filter { it.legacyId in preferences.soccerLeagueIds }
        return teams.distinctBy { it.legacyId ?: it.key.storageKey } to leagues.distinctBy { it.key }.map(::knownCompetition)
    }

    /** Resolve saved legacy clubs progressively; the saved slug remains authoritative and untouched. */
    internal suspend fun enrichLegacyFollows(
        preferences: SportsPreferences,
        onProgress: (Pair<List<SportsEntity>, List<SportsEntity>>) -> Unit,
    ) {
        if (SportsKind.Soccer !in preferences.sports || preferences.soccerTeamIds.isEmpty()) return
        fun unresolved(known: List<SportsEntity>) = preferences.soccerTeamIds - known.mapNotNull { it.legacyId }.toSet()
        if (unresolved(knownTeams()).isEmpty()) return
        val candidates = (activeCompetitions(preferences) + SportsHubCatalog.competitions)
            .filter { it.sport == SportsKind.Soccer }.distinctBy { it.key }
        for (competition in candidates) {
            currentCoroutineContext().ensureActive()
            try { teams(competition) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { continue }
            onProgress(followed(preferences))
            if (unresolved(knownTeams()).isEmpty()) return
        }
    }

    internal fun activeCompetitions(preferences: SportsPreferences): List<SportsEntity> {
        val selected = preferences.followedEntities.mapNotNull { SportsHubCatalog.competition(it.competitionId) } +
            SportsHubCatalog.competitions.filter { it.legacyId in preferences.soccerLeagueIds }
        val selectedSoccer = selected.filter { it.sport == SportsKind.Soccer }
        val legacyTeamCoverage = if (preferences.soccerTeamIds.isNotEmpty()) {
            // Existing favorites carry no provider league membership. Keep the advertised
            // major-league browsing coverage alongside selected competitions, rather than
            // allowing a followed cup to suppress a legacy favorite's domestic matches.
            SportsHubCatalog.competitions.filter { it.sport == SportsKind.Soccer }.take(5)
        } else emptyList()
        val soccer = (selectedSoccer + legacyTeamCoverage).ifEmpty {
            // This is browsing coverage, not an invented followed preference. The label
            // remains explicit; the directory permits choosing additional competitions.
            SportsHubCatalog.competitions.filter { it.sport == SportsKind.Soccer }.take(5)
        }
        return (soccer + SportsHubCatalog.competitions.filter { it.sport != SportsKind.Soccer })
            .filter { it.sport in preferences.sports }.distinctBy { it.key }
    }

    internal suspend fun today(
        preferences: SportsPreferences, day: LocalDate, force: Boolean = false,
        onProgress: (SportsDataPage<SportsFixture>) -> Unit = {},
    ): SportsDataPage<SportsFixture> = withContext(Dispatchers.IO) {
        val nowMillis = wallTimeMillis()
        val zone = timeZone()
        val currentDay = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val requestDays = scoreboardRequestDates(day, nowMillis, zone)
        val maximumAge = scoreboardRefreshAge(day, currentDay)
        val leagues = activeCompetitions(preferences)
        val kept = mutableListOf<SportsFixture>()
        var oldest = Long.MAX_VALUE
        var stale = false
        var successful = 0
        for (league in leagues) {
            currentCoroutineContext().ensureActive()
            try {
                val page = fixtures(league, requestDays.map(dayFormat::format), maximumAge, force)
                val resolvedTeams = resolvedLegacyTeams(preferences)
                kept += page.items.filter { fixtureInDayWindow(it, day, nowMillis, zone) && preferences.includesFixture(it, resolvedTeams) }
                oldest = minOf(oldest, page.fetchedAtMillis)
                stale = stale || page.stale
                successful++
                onProgress(SportsDataPage(sortedFixtures(kept), oldest, stale))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { stale = true }
        }
        // The all-soccer scoreboard supplies a bounded day window, not a worldwide team
        // directory. It finds followed clubs across cups without assuming season membership.
        val crossCompetitionTeams = SportsKind.Soccer in preferences.sports &&
            (preferences.soccerTeamIds.isNotEmpty() || preferences.followedEntities.any {
                it.sport == SportsKind.Soccer && it.key.kind == SportsEntityKind.Team
            })
        if (crossCompetitionTeams) for (date in requestDays) {
            currentCoroutineContext().ensureActive()
            try {
                val response = transport.get("${SITE}soccer/all/scoreboard?dates=${dayFormat.format(date)}&limit=1000",
                    maximumAge, force)
                val parsed = parseEspnAllSoccerPage(response.body, numericCompetitionDirectory.toMap())
                val resolvedTeams = resolvedLegacyTeams(preferences)
                kept += parsed.items.filter { fixtureInDayWindow(it, day, nowMillis, zone) && preferences.includesFixture(it, resolvedTeams) }
                oldest = minOf(oldest, response.fetchedAtMillis)
                stale = stale || response.stale || parsed.truncated
                successful++
                onProgress(SportsDataPage(sortedFixtures(kept), oldest, stale))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { stale = true }
        }
        if (successful == 0 && (leagues.isNotEmpty() || crossCompetitionTeams)) throw SportsDataUnavailableException()
        SportsDataPage(sortedFixtures(kept), oldest.takeUnless { it == Long.MAX_VALUE } ?: wallTimeMillis(), stale)
    }

    internal suspend fun search(
        query: String, country: SportsEntity? = null,
        onProgress: (SportsSearchState) -> Unit = {},
    ): SportsSearchState = withContext(Dispatchers.Default) {
        val term = normalizeSportsText(query)
        val scope = SportsHubCatalog.competitions.filter { it.sport == SportsKind.Soccer && (country == null || it.countryCode == country.countryCode) }
        val matchingCountries = SportsHubCatalog.countries.filter { matches(it, term) }
        val matchingCompetitions = SportsHubCatalog.competitions.filter { (country == null || it.countryCode == country.countryCode) && matches(it, term) }
        fun snapshot(known: List<SportsEntity>, loading: Boolean, complete: Boolean, failed: Boolean, timestamp: Long?): SportsSearchState = SportsSearchState(
            query, if (country == null) matchingCountries else emptyList(),
            (if (country != null && term.isBlank()) scope else matchingCompetitions).map(::knownCompetition),
            known.filter { matches(it, term) }.distinctBy { it.key }.take(100), loading,
            if (failed) "Some sports data is unavailable. Try again." else null, complete, timestamp,
        )
        val cached = knownTeams().filter { country == null || SportsHubCatalog.competition(it.competitionId)?.countryCode == country.countryCode }
        if (term.length < 2 && country == null) return@withContext snapshot(cached, false, false, false, null)
        onProgress(snapshot(cached, true, false, false, null))
        val namedCountries = matchingCountries.map { it.countryCode }.toSet()
        val prioritized = scope.sortedBy { if (it in matchingCompetitions || it.countryCode in namedCountries) 0 else 1 }
        // Keep already displayed valid matches while later league indexes arrive.
        val found = cached.toMutableList()
        var failed = false
        var oldest = Long.MAX_VALUE
        for (league in prioritized) {
            currentCoroutineContext().ensureActive()
            try {
                val page = teams(league)
                found += page.items
                oldest = minOf(oldest, page.fetchedAtMillis)
                failed = failed || page.stale
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            onProgress(snapshot(found, true, false, failed, oldest.takeUnless { it == Long.MAX_VALUE }))
        }
        snapshot(found, false, !failed, failed, oldest.takeUnless { it == Long.MAX_VALUE })
    }

    internal suspend fun resolve(entity: SportsEntity): SportsEntity {
        if (entity.key.provider == "espn" && entity.key.kind == SportsEntityKind.Team && entity.competitionId != null) return entity
        knownTeams().firstOrNull { entity.legacyId != null && it.legacyId == entity.legacyId }?.let { return it }
        for (league in SportsHubCatalog.competitions.filter { it.sport == SportsKind.Soccer }) {
            currentCoroutineContext().ensureActive()
            try {
                teams(league, interactive = true).items.firstOrNull { entity.legacyId != null && it.legacyId == entity.legacyId }?.let { return it }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* An unavailable league must not erase the saved favorite. */ }
        }
        throw SportsDataUnavailableException()
    }

    internal suspend fun detail(entity: SportsEntity, month: YearMonth, force: Boolean = false): SportsEntityDetailState = withContext(Dispatchers.IO) {
        val resolved = if (entity.key.kind == SportsEntityKind.Team) resolve(entity) else entity
        val league = if (resolved.key.kind == SportsEntityKind.Competition) resolved else
            SportsHubCatalog.competition(resolved.competitionId) ?: throw SportsDataUnavailableException()
        coroutineScope {
            val eventsJob = async {
                if (resolved.key.kind == SportsEntityKind.Team) teamFixtures(resolved, league, month, force)
                else fixtures(league, scoreboardUtcMonths(month, timeZone()), HOUR, force, interactive = true)
            }
            val tableJob = async {
                if (league.sport != SportsKind.Soccer) null else try { standings(league, force) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            }
            val events = eventsJob.await()
            val table = tableJob.await()
            SportsEntityDetailState(knownCompetition(resolved), month,
                fixtures = sortedFixtures(events.items.filter { fixtureDate(it, timeZone())?.let(YearMonth::from) == month }),
                standings = table?.items.orEmpty(),
                form = if (resolved.key.kind == SportsEntityKind.Team) teamForm(events.items, resolved.key) else emptyList(),
                updatedAtMillis = minOf(events.fetchedAtMillis, table?.fetchedAtMillis ?: Long.MAX_VALUE),
                stale = events.stale || table?.stale == true,
                error = if (events.stale || (table == null && league.sport == SportsKind.Soccer)) "Some sports data is unavailable. Try again." else null,
            )
        }
    }

    private suspend fun fixtures(league: SportsEntity, dates: List<String>, age: Long, force: Boolean, interactive: Boolean = false): SportsDataPage<SportsFixture> {
        val pages = dates.map { date ->
            currentCoroutineContext().ensureActive()
            try {
                // ESPN scoreboards accept a single YYYYMMDD or YYYYMM, not a date range.
                // Date windows use bounded overlapping UTC days/months.
                val url = "$SITE${checkedPath(league)}/scoreboard?dates=$date&limit=1000"
                val response = if (interactive) transport.getInteractive(url, age, force) else transport.get(url, age, force)
                SportsDataPage(parseEspnFixtures(response.body, rememberCompetition(response.body, league)), response.fetchedAtMillis, response.stale)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
        val successful = pages.filterNotNull()
        if (successful.isEmpty()) throw SportsDataUnavailableException()
        return SportsDataPage(successful.flatMap { it.items }.distinctBy { it.id }, successful.minOf { it.fetchedAtMillis },
            successful.size != pages.size || successful.any { it.stale })
    }

    private suspend fun teamFixtures(team: SportsEntity, league: SportsEntity, month: YearMonth, force: Boolean): SportsDataPage<SportsFixture> = coroutineScope {
        val id = team.key.id.substringAfter(':').takeIf { it.matches(Regex("[0-9]+")) } ?: throw SportsDataUnavailableException()
        val path = checkedPath(league)
        // A season response includes multiple months. Keep it once, then filter locally.
        // Query both adjacent season years for Jan–July so northern-hemisphere cross-year
        // seasons and calendar-year leagues remain provider-defined rather than guessed.
        val years = if (month.monthValue <= 7) listOf(month.year - 1, month.year) else listOf(month.year)
        val attempts = years.flatMap { year -> listOf(false, true).map { future -> async {
            try {
                val response = transport.getInteractive("$SITE$path/teams/$id/schedule?season=$year" + if (future) "&fixture=true" else "", HOUR, force)
                SportsDataPage(parseEspnFixtures(response.body, league), response.fetchedAtMillis, response.stale)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        } } }.map { it.await() }
        val pages = attempts.filterNotNull()
        if (pages.isEmpty()) throw SportsDataUnavailableException()
        SportsDataPage(pages.flatMap { it.items }.distinctBy { it.id }, pages.minOf { it.fetchedAtMillis },
            pages.size != attempts.size || pages.any { it.stale })
    }

    private suspend fun standings(league: SportsEntity, force: Boolean): SportsDataPage<SportsStanding> {
        val response = transport.getInteractive("https://site.api.espn.com/apis/v2/sports/${checkedPath(league)}/standings", 5 * MINUTE, force)
        return SportsDataPage(parseEspnStandings(response.body, league), response.fetchedAtMillis, response.stale)
    }

    private fun checkedPath(entity: SportsEntity): String = SportsHubCatalog.competition(entity.competitionId)?.competitionId
        ?: throw SportsDataUnavailableException()

    private fun knownCompetition(entity: SportsEntity): SportsEntity = if (entity.key.kind == SportsEntityKind.Competition)
        entity.competitionId?.let(competitionDirectory::get) ?: entity else entity

    private suspend fun resolvedLegacyTeams(preferences: SportsPreferences): Map<String, SportsEntityKey> =
        (knownTeams() + preferences.followedEntities.filter { it.key.kind == SportsEntityKind.Team })
            .filter { it.legacyId != null && it.key.provider == "espn" }
            .groupBy { checkNotNull(it.legacyId) }
            .mapNotNull { (legacy, candidates) -> candidates.map { it.key }.distinct().singleOrNull()?.let { legacy to it } }.toMap()

    private fun rememberCompetition(raw: String, competition: SportsEntity): SportsEntity {
        val enriched = parseEspnCompetition(raw, knownCompetition(competition))
        if (enriched.logoUrl != null) competition.competitionId?.let { competitionDirectory[it] = enriched }
        parseEspnCompetitionNumericId(raw, competition)?.let { numericCompetitionDirectory[it] = enriched }
        return enriched
    }

    private fun matches(entity: SportsEntity, term: String) = term.isBlank() ||
        (entity.aliases + entity.name).any { normalizeSportsText(it).contains(term) }

    companion object {
        private const val SITE = "https://site.api.espn.com/apis/site/v2/sports/"
        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR
    }
}

/** Favorite teams and competitions are a union; following a club never follows its entire league. */
internal fun SportsPreferences.includesFixture(fixture: SportsFixture, resolvedLegacyTeams: Map<String, SportsEntityKey> = emptyMap()): Boolean {
    if (fixture.sport !in sports) return false
    if (fixture.sport != SportsKind.Soccer) return true
    val soccerFollows = followedEntities.filter { it.sport == SportsKind.Soccer }
    if (soccerLeagueIds.isEmpty() && soccerTeamIds.isEmpty() && soccerFollows.isEmpty()) return true
    if (follows(fixture.competition)) return true
    val canonicalTeams = soccerFollows.filter { it.key.kind == SportsEntityKind.Team }
    val resolved = resolvedLegacyTeams + canonicalTeams.mapNotNull { team -> team.legacyId?.let { it to team.key } }.toMap()
    return fixture.participants.any { participant ->
        canonicalTeams.any { it.key == participant.entity.key } || soccerTeamIds.any { legacy ->
            val known = resolved[legacy]
            if (known != null) participant.entity.key == known
            else SportsHubCatalog.competition(fixture.competition.competitionId) != null &&
                SportsHubCatalog.competition(participant.entity.competitionId) != null &&
                SportsHubCatalog.matchLegacy(participant.entity).legacyId == legacy
        }
    }
}

internal fun fixtureDate(fixture: SportsFixture, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
    fixture.startMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        ?: fixture.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** UTC scoreboards covering this local date, including 23/25-hour daylight-saving days. */
internal fun scoreboardUtcDates(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<LocalDate> {
    val first = day.atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC).toLocalDate()
    val last = day.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1).atOffset(ZoneOffset.UTC).toLocalDate()
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.take(3).toList()
}

internal const val SPORTS_LIVE_CARRY_MILLIS = 12 * 60 * 60_000L

/** Only Today carries an ongoing programme from yesterday; historical/future views stay exact. */
internal fun fixtureInDayWindow(fixture: SportsFixture, day: LocalDate, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    val fixtureDay = fixtureDate(fixture, zone)
    if (fixtureDay == day) return true
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val start = fixture.startMillis ?: return false
    return day == today && fixtureDay == today.minusDays(1) && fixture.status == SportsFixtureStatus.Live &&
        fixture.timeConfirmed && start <= nowMillis && nowMillis - start <= SPORTS_LIVE_CARRY_MILLIS
}

internal fun scoreboardRequestDates(day: LocalDate, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): List<LocalDate> {
    val dates = scoreboardUtcDates(day, zone).toMutableSet()
    if (day == Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()) {
        dates += Instant.ofEpochMilli(nowMillis - SPORTS_LIVE_CARRY_MILLIS).atOffset(ZoneOffset.UTC).toLocalDate()
    }
    return dates.sorted().take(3)
}

internal fun scoreboardRefreshAge(day: LocalDate, today: LocalDate): Long =
    if (day == today || day == today.minusDays(1)) 60_000L else 60 * 60_000L

internal fun scoreboardUtcMonths(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): List<String> {
    val first = YearMonth.from(month.atDay(1).atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC))
    val last = YearMonth.from(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().minusNanos(1).atOffset(ZoneOffset.UTC))
    return generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }.take(2)
        .map { "%04d%02d".format(java.util.Locale.ROOT, it.year, it.monthValue) }.toList()
}

internal fun sortedFixtures(items: List<SportsFixture>): List<SportsFixture> = items.distinctBy { it.id }
    .sortedWith(compareBy<SportsFixture> { it.startMillis ?: Long.MAX_VALUE }.thenBy { it.id })

internal fun teamForm(fixtures: List<SportsFixture>, team: SportsEntityKey): List<String> = fixtures
    .filter { it.status == SportsFixtureStatus.Finished && it.sport == SportsKind.Soccer }
    .sortedByDescending { it.startMillis }.mapNotNull { event ->
        val own = event.participants.singleOrNull { it.entity.key == team }?.score?.toIntOrNull() ?: return@mapNotNull null
        val opponent = event.participants.singleOrNull { it.entity.key != team }?.score?.toIntOrNull() ?: return@mapNotNull null
        when { own > opponent -> "W"; own < opponent -> "L"; else -> "D" }
    }.take(5)
