package com.nuvio.tv.core.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram

/** Index the loaded guide, independently of favorites and the browse list's 120-entry cap. */
internal class SportsFixtureWatchIndex(
    channels: List<LiveTvChannel>,
    programs: Map<String, List<LiveTvProgram>>,
    checkCancelled: () -> Unit = {},
) {
    private data class Entry(val channel: LiveTvChannel, val program: LiveTvProgram) {
        val text: String get() = " ${normalizeSportsText(program.title.take(512) + " " + program.description.orEmpty().take(2048))} "
    }
    private val entries = buildList {
        var scanned = 0
        val seen = hashSetOf<String>()
        for (channel in channels) {
            if (!seen.add(channel.id)) continue
            for (program in programs[channel.id].orEmpty()) {
                if (scanned++ % 64 == 0) checkCancelled()
                add(Entry(channel, program))
            }
        }
    }

    fun match(fixture: SportsFixture, nowMillis: Long = System.currentTimeMillis(), checkCancelled: () -> Unit = {}): List<SportsWatchOption> {
        if (!fixture.timeConfirmed) return emptyList()
        val start = fixture.startMillis ?: return emptyList()
        if (fixture.status in setOf(SportsFixtureStatus.Cancelled, SportsFixtureStatus.Postponed, SportsFixtureStatus.Finished)) return emptyList()
        val participants = fixture.participants.map { side ->
            (side.entity.aliases + side.entity.name).map(::normalizeSportsText)
                .filter { it.length >= 3 && it !in AMBIGUOUS_NAMES }
        }
        val title = normalizeSportsText(fixture.title)
        val exact = mutableListOf<SportsWatchOption>()
        val possible = mutableListOf<SportsWatchOption>()
        val competitionNames = (fixture.competition.aliases + fixture.competition.name)
            .map(::normalizeSportsText).filter { it.length >= 6 }.sortedByDescending { it.length }
        for ((i, entry) in entries.withIndex()) {
            if (i % 64 == 0) checkCancelled()
            val program = entry.program
            if (program.endMillis <= nowMillis || program.startMillis > start + 60 * 60_000L ||
                program.endMillis < start - 15 * 60_000L || !sportsProgrammeMayMatch(program, fixture.sport)) continue
            val text = entry.text
            val programmeEvidence = " ${normalizeSportsText(program.title.take(512) + " " + program.category.orEmpty().take(128))} "
            val bothInTitle = participants.size == 2 && participants.all { names -> names.any { programmeEvidence.contains(" $it ") } }
            val soccerEvidence = programmeEvidence.contains(" football ") || programmeEvidence.contains(" soccer ") ||
                competitionNames.any { programmeEvidence.contains(" $it ") }
            val confirmed = when (fixture.sport) {
                SportsKind.Soccer -> participants.size == 2 && (bothInTitle || soccerEvidence) &&
                    participants.all { names -> names.any { text.contains(" $it ") } }
                SportsKind.UFC -> {
                    val card = UFC_NUMBER.find(title)?.value
                    (card != null && text.contains(" $card ")) ||
                        (participants.size == 2 && participants.all { names -> names.any { text.contains(" $it ") } })
                }
                SportsKind.F1 -> {
                    val distinctive = title.split(' ').filter { it.length >= 5 && it !in F1_GENERIC }
                    val session = normalizeSportsText(fixture.kind.orEmpty())
                    distinctive.any { text.contains(" $it ") } &&
                        !(session == "race" && (text.contains(" sprint ") || text.contains(" qualifying ") || text.contains(" practice "))) &&
                        !(session == "qualifying" && text.contains(" sprint ")) &&
                        (session.isBlank() || text.contains(" $session ") ||
                            (session == "practice" && text.contains(" practice ")))
                }
            }
            if (confirmed) exact += SportsWatchOption(entry.channel, program, "Matching teams or event and guide time")
            else if (fixture.sport == SportsKind.Soccer && genericCompetitionProgramme(program, text, competitionNames)) {
                possible += SportsWatchOption(entry.channel, program, "Competition listed in guide; match not confirmed", fixtureConfirmed = false)
            }
        }
        checkCancelled()
        return (exact + possible).distinctBy { it.channel.id }.take(8)
    }

    private fun genericCompetitionProgramme(program: LiveTvProgram, text: String, names: List<String>): Boolean {
        // A different named matchup must not become a fallback for this fixture.
        if (MATCHUP.containsMatchIn(text)) return false
        val title = " ${normalizeSportsText(program.title.take(512))} "
        val name = names.firstOrNull { title.contains(" $it ") } ?: return false
        val rest = title.replace(" $name ", " ").trim().split(' ').filter { it.isNotEmpty() }
        return rest.all { token -> token.all(Char::isDigit) || token in GENERIC_COMPETITION_WORDS }
    }

    companion object {
        private val UFC_NUMBER = Regex("\\bufc [0-9]{2,4}\\b")
        private val F1_GENERIC = setOf("formula", "grand", "practice", "qualifying", "session", "sprint", "championship")
        private val AMBIGUOUS_NAMES = setOf("united", "city", "football", "soccer", "racing", "athletic", "sporting", "club")
        private val MATCHUP = Regex("\\b(?:v|vs|versus|against|host|hosts|face|faces)\\b| / | @ ")
        private val GENERIC_COMPETITION_WORDS = setOf("live", "football", "soccer", "uefa", "match", "coverage", "hd", "uhd")
    }
}
