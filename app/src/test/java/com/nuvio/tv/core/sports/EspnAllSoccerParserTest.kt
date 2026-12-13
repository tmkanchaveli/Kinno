package com.nuvio.tv.core.sports

import org.junit.Assert.*
import org.junit.Test

class EspnAllSoccerParserTest {
    private val premier = checkNotNull(SportsHubCatalog.competition("soccer/eng.1"))
    private val cup = checkNotNull(SportsHubCatalog.competition("soccer/eng.fa"))

    @Test fun mixedKnownAndUnknownLeaguesKeepVerifiedIdentityAndHonestUnknownNames() {
        val fixtures = parseEspnAllSoccerFixtures(feed(event("101", "700"), event("102", "9999")), mapOf("700" to premier))
        assertEquals(listOf("espn:soccer:101", "espn:soccer:102"), fixtures.map { it.id })
        assertEquals(premier, fixtures[0].competition)
        val unknown = fixtures[1].competition
        assertEquals(SportsEntityKey("espn", SportsEntityKind.Competition, "soccer:league:9999"), unknown.key)
        assertEquals("Soccer", unknown.name)
        assertNull(unknown.competitionId)
        assertNull(unknown.countryCode)
        assertNull(unknown.logoUrl)
        assertTrue(fixtures.all { it.watchOptions.isEmpty() })
    }

    @Test fun clubAndFixtureIdsStayGlobalAcrossLeagueAndCupParsing() {
        val raw = feed(event("101", "700"), event("102", "7000"), event("101", "700"))
        val fixtures = parseEspnAllSoccerFixtures(raw, mapOf("700" to premier, "7000" to cup))
        assertEquals(2, fixtures.size)
        assertEquals(listOf(premier, cup), fixtures.map { it.competition })
        assertEquals(SportsEntityKey("espn", SportsEntityKind.Team, "soccer:364"), fixtures[0].participants[0].entity.key)
        assertEquals(fixtures[0].participants[0].entity.key, fixtures[1].participants[0].entity.key)
        assertEquals("liverpool", fixtures[1].participants[0].entity.legacyId)
        val ordinary = parseEspnFixtures(feed(event("102", "7000")), cup).single()
        assertEquals(ordinary.id, fixtures[1].id)
        assertEquals(ordinary.participants.map { it.entity.key }, fixtures[1].participants.map { it.entity.key })
    }

    @Test fun sameGlobalFixtureIsNotDuplicatedByRepeatedLeagueGroups() {
        val fixtures = parseEspnAllSoccerFixtures(feed(event("101", "700"), event("101", "7000")), mapOf("700" to premier, "7000" to cup))
        assertEquals(1, fixtures.size)
        assertEquals("espn:soccer:101", fixtures.single().id)
    }

    @Test fun malformedWrongSportAndMismatchedEventUidsAreRejected() {
        val original = event("101", "700")
        val bad = listOf(
            original.replace("s:600~l:700~e:101", "s:600~l:700~e:999"),
            original.replace("s:600~l:700~e:101", "s:2000~l:700~e:101"),
            original.replace("s:600~l:700~e:101", "s:600~l:seven~e:101"),
            original.replace("s:600~l:700~e:101", "s:600~l:700~e:101~unexpected:1"),
            original.replace("\"uid\":\"s:600~l:700~e:101\",", ""),
        )
        assertTrue(parseEspnAllSoccerFixtures(feed(*bad.toTypedArray()), emptyMap()).isEmpty())
    }

    @Test fun explicitContestUidMustAgreeWithEventLeagueAndContestIdentity() {
        val valid = event("101", "700", contestUid = "s:600~l:700~e:101~c:101")
        val wrongLeague = event("102", "700", contestUid = "s:600~l:999~e:102~c:102")
        val wrongContest = event("103", "700", contestUid = "s:600~l:700~e:103~c:999")
        assertEquals(listOf("espn:soccer:101"), parseEspnAllSoccerFixtures(feed(valid, wrongLeague, wrongContest), emptyMap()).map { it.id })
    }

    @Test fun nonSoccerOrWrongProviderCacheEntryCannotRelabelUnknownLeague() {
        val f1 = checkNotNull(SportsHubCatalog.competition("racing/f1"))
        for (entry in listOf(f1, premier.copy(key = premier.key.copy(provider = "other")))) {
            val fixture = parseEspnAllSoccerFixtures(feed(event("101", "700")), mapOf("700" to entry)).single()
            assertEquals("Soccer", fixture.competition.name)
            assertNull(fixture.competition.competitionId)
        }
    }

    @Test fun numericLeagueIdentityRequiresExactSlugAndMatchingSportQualifiedUid() {
        assertEquals("700", parseEspnCompetitionNumericId("""{"leagues":[${league("700", "eng.1", "s:600~l:700")}]}""", premier))
        for (row in listOf(
            league("700", "esp.1", "s:600~l:700"),
            league("700", "eng.1", "s:2000~l:700"),
            league("700", "eng.1", "s:600~l:701"),
            league("seven", "eng.1", "s:600~l:seven"),
            """{"id":"700","slug":"eng.1"}""",
        )) assertNull(parseEspnCompetitionNumericId("""{"leagues":[$row]}""", premier))
    }

    @Test fun nestedIdentityDeduplicatesExactMatchesButRejectsAmbiguousNumericIds() {
        val one = league("700", "eng.1", "s:600~l:700")
        val two = league("701", "eng.1", "s:600~l:701")
        assertEquals("700", parseEspnCompetitionNumericId("""{"sports":[{"leagues":[$one]}]}""", premier))
        assertEquals("700", parseEspnCompetitionNumericId("""{"leagues":[$one],"sports":[{"leagues":[$one]}]}""", premier))
        assertNull(parseEspnCompetitionNumericId("""{"leagues":[$one],"sports":[{"leagues":[$two]}]}""", premier))
    }

    @Test fun malformedAndOversizedPayloadsFailWithoutProviderDetails() {
        val multiByte = """{"events":[],"padding":"${"é".repeat(1_048_576)}"}"""
        for (raw in listOf("not JSON with private-looking details", "[]", "{}", multiByte)) {
            try {
                parseEspnAllSoccerFixtures(raw, emptyMap())
                fail("Expected bounded feed rejection")
            } catch (failure: IllegalArgumentException) {
                assertEquals("Sports data is unavailable", failure.message)
                assertNull(failure.cause)
            }
        }
        assertTrue(parseEspnAllSoccerFixtures("{\"events\":[]}", emptyMap()).isEmpty())
    }

    @Test fun eventLimitBoundsDelegatedParsing() {
        val events = (1..1_001).map { event(it.toString(), "700") }
        val page = parseEspnAllSoccerPage(feed(*events.toTypedArray()), mapOf("700" to premier))
        assertEquals(1_000, page.items.size)
        assertFalse(page.items.any { it.id == "espn:soccer:1001" })
        assertTrue(page.truncated)
    }

    @Test fun rejectedAndDuplicateRecordsNeverHideRawFeedTruncation() {
        val events = List(500) { event("101", "700") } + List(501) { "{}" }
        val page = parseEspnAllSoccerPage(feed(*events.toTypedArray()), emptyMap())
        assertEquals(listOf("espn:soccer:101"), page.items.map { it.id })
        assertTrue(page.truncated)
    }

    @Test fun exactlyFullProviderPageIsConservativelyIncompleteEvenWithFewValidFixtures() {
        val events = List(1_000) { event("101", "700") }
        val page = parseEspnAllSoccerPage(feed(*events.toTypedArray()), emptyMap())
        assertEquals(1, page.items.size)
        assertTrue(page.truncated)
        assertFalse(parseEspnAllSoccerPage(feed(event("101", "700")), emptyMap()).truncated)
        assertFalse(parseEspnAllSoccerPage(feed(), emptyMap()).truncated)
    }

    private fun feed(vararg events: String) = "{\"events\":[${events.joinToString(",")}]}"
    private fun league(id: String, slug: String, uid: String) = """{"id":"$id","slug":"$slug","uid":"$uid"}"""
    private fun event(id: String, leagueId: String, contestUid: String? = null): String {
        val identity = contestUid?.let { "\"uid\":\"$it\"," }.orEmpty()
        return """{"id":"$id","uid":"s:600~l:$leagueId~e:$id","name":"Liverpool vs Arsenal","date":"2026-11-15T16:30Z","competitions":[{"id":"$id",${identity}"date":"2026-11-15T16:30Z","status":{"type":{"state":"pre","name":"STATUS_SCHEDULED"}},"competitors":[{"homeAway":"home","team":{"id":"364","displayName":"Liverpool"}},{"homeAway":"away","team":{"id":"359","displayName":"Arsenal"}}]}]}"""
    }
}
