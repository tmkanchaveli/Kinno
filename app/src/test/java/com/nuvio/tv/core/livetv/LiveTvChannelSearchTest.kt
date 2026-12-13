package com.nuvio.tv.core.livetv

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvChannelSearchTest {
    private fun channel(id: String, name: String, group: String? = null) =
        LiveTvChannel(id, name, "fixture:$id", group = group)

    private fun names(channels: List<LiveTvChannel>, query: String, groups: Boolean = false) =
        LiveTvChannelSearchIndex.build(channels).search(query, groups).map { it.name }

    @Test fun exactPrefixWordAndSubstringAreOrderedBeforeGroupOnlyMatches() {
        val channels = listOf(channel("group", "Documentaries", "TNT"),
            channel("substring", "ATNT Movies"), channel("word", "Movie TNT World"),
            channel("prefix", "TNT Extra"), channel("exact", "US: TNT HD"))
        assertEquals(listOf("US: TNT HD", "TNT Extra", "Movie TNT World", "ATNT Movies", "Documentaries"),
            names(channels, "tnt", true))
        assertEquals(4, names(channels, "tnt").size)
    }

    @Test fun multiwordQueryAtAWordBoundaryOutranksAnEmbeddedSubstring() {
        assertEquals(listOf("Movie Sky Sports", "ASky Sports"),
            names(listOf(channel("substring", "ASky Sports"), channel("word", "Movie Sky Sports")), "sky sports"))
    }

    @Test fun qualityOrdersOnlyCopiesOfTheSameChannelName() {
        val copies = listOf("TNT SD", "TNT Backup", "TNT HD", "TNT", "TNT FHD", "TNT 4K")
        assertEquals(listOf("TNT 4K", "TNT FHD", "TNT HD", "TNT", "TNT SD", "TNT Backup"),
            names(copies.mapIndexed { i, name -> channel("$i", name) }, "TNT"))
        assertEquals(listOf("TNT Action SD", "TNT Sport 4K"),
            names(listOf(channel("sport", "TNT Sport 4K"), channel("action", "TNT Action SD")), "tnt"))
    }

    @Test fun regionIdentityIsRetainedWhenOrderingQualityCopies() {
        assertEquals(listOf("UK: TNT 4K", "US: TNT 4K", "US: TNT SD"),
            names(listOf(channel("us-sd", "US: TNT SD"), channel("uk", "UK: TNT 4K"),
                channel("us-4k", "US: TNT 4K")), "tnt"))
    }

    @Test fun qualityTermsInQueryDoNotHideOtherCopiesOfTheSameChannel() {
        assertEquals(listOf("TNT 4K", "TNT HD"),
            names(listOf(channel("hd", "TNT HD"), channel("4k", "TNT 4K")), " tnt hd "))
    }

    @Test fun emptyQueryPreservesTheSuppliedProviderOrRecentOrder() {
        val channels = listOf(channel("b", "Zulu SD"), channel("a", "Alpha 4K"))
        assertEquals(channels, LiveTvChannelSearchIndex.build(channels).search(" \t "))
    }

    @Test fun numericNamesMatchWithoutInventingChannelNumbers() {
        assertEquals(listOf("101", "101 News", "News 101"),
            names(listOf(channel("word", "News 101"), channel("prefix", "101 News"),
                channel("exact", "101"), channel("index", "Other")), "101"))
    }

    @Test fun punctuationAndCaseAreNormalizedWithoutChangingDisplayedNames() {
        assertEquals(listOf("US: Sky-Sports_FHD"),
            names(listOf(channel("sky", "US: Sky-Sports_FHD"), channel("other", "Movies")), "SKY sports"))
    }

    @Test fun noMatchAndPunctuationOnlyQueryAreEmpty() {
        val channels = listOf(channel("one", "BBC One", "UK"))
        assertTrue(names(channels, "nonexistent", true).isEmpty())
        assertTrue(names(channels, "!!!", true).isEmpty())
    }

    @Test fun groupMatchesRemainDesktopOnlyAndBelowNameMatches() {
        val channels = listOf(channel("group", "Channel One", "Sports"), channel("name", "Sports Channel", "News"))
        assertEquals(listOf("Sports Channel"), names(channels, "sports"))
        assertEquals(listOf("Sports Channel", "Channel One"), names(channels, "sports", true))
    }

    @Test fun tiesRetainProviderOrderAndAllDistinctVariants() {
        val channels = listOf(channel("first", "BBC One HD"), channel("second", "BBC One HD"))
        assertEquals(listOf("first", "second"), LiveTvChannelSearchIndex.build(channels).search("bbc").map { it.id })
    }

    @Test fun resultCannotBeReusedForAnotherQueryProfileOrSourceSnapshot() {
        val channels = listOf(channel("one", "BBC One"))
        val request = LiveTvSearchRequest(channels, "bbc", "profile1")
        val result = LiveTvSearchResult(request, channels)
        assertTrue(result.matches(request))
        assertTrue(!result.matches(request.copy(query = "sky")))
        assertTrue(!result.matches(request.copy(contextKey = "profile2")))
        assertTrue(!result.matches(request.copy(channels = ArrayList(channels))))
    }

    @Test fun indexingAndSortingCooperateWithCancellation() {
        val channels = (0 until 1024).map { channel("$it", "BBC ${1024 - it}") }
        var checks = 0
        var cancelled = false
        try {
            LiveTvChannelSearchIndex.build(channels) { if (++checks == 2) throw CancellationException() }
        } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
        val index = LiveTvChannelSearchIndex.build(channels)
        checks = 0
        cancelled = false
        try {
            // Sixteen scan checks, then the first sorting comparison must also cooperate.
            index.search("BBC") { if (++checks == 17) throw CancellationException() }
        } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertEquals(17, checks)
    }

    @Test fun latestQueryCancelsQueuedSearchWork() = runTest {
        val channels = listOf(channel("bbc", "BBC One"), channel("sky", "Sky Sports"))
        val old = LiveTvSearchRequest(channels, "bbc", "profile1")
        val latest = old.copy(query = "sky")
        val result = searchLiveTvChannels(flowOf(old, latest),
            dispatcher = StandardTestDispatcher(testScheduler, "search-worker")).toList()
        assertEquals(listOf("sky"), result.single().channels.map { it.id })
        assertTrue(result.single().matches(latest))
    }

    @Test fun profileChangeReplacesTheIndexedSourceAndDoesNotPublishTheOldProfile() = runTest {
        val old = LiveTvSearchRequest(listOf(channel("old", "BBC Old")), "bbc", "profile1")
        val latest = LiveTvSearchRequest(listOf(channel("new", "BBC New")), "bbc", "profile2")
        val result = searchLiveTvChannels(flowOf(old, latest),
            dispatcher = StandardTestDispatcher(testScheduler, "search-worker")).toList()
        assertEquals(listOf("new"), result.single().channels.map { it.id })
        assertTrue(result.single().matches(latest))
    }
}

