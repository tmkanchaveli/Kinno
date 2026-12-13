package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.streams.StreamBadgeUpdates
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PlayerStreamResultsTest {
    @Test fun bothDrawersOfferUniquePlayableTransportsAndKeepCaptionsWithTheirOwnRelease() {
        fun track(id: String) = Subtitle(id, "https://fixture.invalid/$id.vtt", "en", "Fixture", null, true)
        val full = track("full")
        val captions = track("sdh")
        val forced = track("forced")
        val hints = StreamBehaviorHints(null, null, null, null, filename = "show.s01e01.mkv")
        val first = row(1, "Movie provider").copy(
            infoHash = null, fileIdx = null, url = "https://fixture.invalid/play",
            description = "Comet • ⚡ Local • 3.15 GB • 4K UHD", behaviorHints = hints, subtitles = listOf(full)
        )
        val mirror = first.copy(behaviorHints = hints.copy(proxyHeaders = ProxyHeaders(mapOf("X-Version" to "2"), null)),
            subtitles = listOf(forced))
        val otherEpisode = first.copy(behaviorHints = hints.copy(filename = "show.s01e02.mkv"))
        val rows = listOf(first, first.copy(subtitles = listOf(captions)), mirror, otherEpisode)
        for (initial in listOf(PlayerStreamResults.sources(), PlayerStreamResults.episodes())) {
            val results = initial.receive(rows, resume = false)
            val choices = results.pickerChoices()
            assertEquals(listOf(0, 1, 0), choices.map { it.backupNumber })
            assertEquals(listOf(first, mirror, otherEpisode), choices.map { it.stream })
            assertEquals(listOf(full, captions), results.playable(choices[0]).subtitles)
            assertEquals(mirror, results.playable(choices[1]))
            assertEquals(otherEpisode, results.playable(choices[2]))
            val reordered = initial.receive(listOf(mirror, first, otherEpisode), resume = false).pickerChoices()
            assertEquals(choices[1].key, reordered.first().key)
            val streams = choices.map(PlayerStreamChoice::stream)
            val current = findCurrentStreamIndex(streams, null, null, first.addonName, first.url, null, null,
                hints.filename, mapOf("X-Version" to "2"))
            assertEquals(1, current)
            assertEquals(0, alternateSourceFocusIndex(streams, current, first.url))
        }
    }

    @Test fun closingSourcesCancelsTheCollectorAndDecorationsAndCanResumeEvenWithAStaleLoadingFlag() = runTest {
        val session = PlayerStreamPanelSession(backgroundScope, PlayerStreamPanel.SOURCES)
        val first = requireNotNull(session.start("movie", forceRefresh = false, hasPayload = false))
        val state = MutableStateFlow(first.begin(PlayerUiState(isLoadingSourceStreams = true), clear = true))
        first.launchCollector { awaitCancellation() }
        val decoration = first.scope.launch { awaitCancellation() }
        assertNull(session.start("movie", forceRefresh = false, hasPayload = false))
        first.updateResults(state) { it.receive(listOf(row(1, "A")), resume = false) }
        session.cancel()
        assertFalse(first.isCollecting)
        assertTrue(decoration.isCancelled)

        val resumed = requireNotNull(session.start("movie", false, hasPayload = true))
        assertEquals(StreamPanelLoad.RESUME, resumed.mode)
        state.value = resumed.begin(state.value, clear = false)
        first.updateResults(state) { it.receive(listOf(row(9, "old")), resume = false) }
        assertFalse(session.complete(first))
        assertEquals(listOf("A"), state.value.sourceResults.originals.map { it.addonName })
        assertTrue(session.complete(resumed))
        assertEquals(StreamPanelLoad.CACHED, session.start("movie", false, true)?.mode)
        assertEquals(StreamPanelLoad.FRESH, session.start("movie", true, true)?.mode)
        session.cancel()
    }

    @Test fun episodeKeepsCompletedResultsWhileAutoplayIsPendingAndNeverReusesAPartialOrDifferentEpisode() = runTest {
        val session = PlayerStreamPanelSession(backgroundScope, PlayerStreamPanel.EPISODES)
        val first = requireNotNull(session.start("episode-one", false, false))
        first.launchCollector { awaitCancellation() }
        session.cancel()
        val second = requireNotNull(session.start("episode-one", false, true))
        assertEquals(StreamPanelLoad.FRESH, second.mode)
        assertFalse(session.complete(first))
        second.launchCollector { awaitCancellation() }
        assertTrue(session.complete(second))
        assertTrue(second.isCollecting)
        session.cancel()
        assertEquals(StreamPanelLoad.CACHED, session.start("episode-one", false, true)?.mode)
        assertEquals(StreamPanelLoad.FRESH, session.start("episode-two", false, true)?.mode)
        assertFalse(session.complete(second))
        session.close()
        session.close()
        assertNull(session.start("late return after exit", true, false))
    }

    @Test fun responseHeaderTransportsLearnIndependently() {
        val stream = row(1, "A").copy(url = "https://example.test/stream")
        val hints = StreamBehaviorHints(null, null, null, null)
        fun withHeaders(request: Map<String, String>?, response: Map<String, String>?) =
            stream.copy(behaviorHints = hints.copy(proxyHeaders = ProxyHeaders(request, response)))
        val mp4 = mapOf("Content-Type" to "video/mp4")
        val hls = mapOf("Content-Type" to "application/vnd.apple.mpegurl")
        assertFalse(streamStartupHistoryKey(withHeaders(null, mp4)) == streamStartupHistoryKey(withHeaders(null, hls)))
        assertFalse(streamStartupHistoryKey(withHeaders(null, mp4)) == streamStartupHistoryKey(withHeaders(mp4, null)))
        assertEquals(streamStartupHistoryKey(stream), streamStartupHistoryKey(withHeaders(null, emptyMap())))
        val routes = listOf(withHeaders(null, mp4), withHeaders(null, null))
        assertEquals(1, findCurrentStreamIndex(routes, null, null, "A", stream.url, null, null,
            null, emptyMap(), emptyMap()))
        assertEquals(0, findCurrentStreamIndex(routes, null, null, "A", stream.url, null, null,
            null, emptyMap(), mp4))
    }

    private fun row(i: Int, addon: String) = Stream(
        name = "row-$i", title = null, description = null, url = null, ytId = null,
        infoHash = i.toString(16).padStart(40, '0'), fileIdx = 0, externalUrl = null,
        behaviorHints = null, addonName = addon, addonLogo = null
    )

    @Test fun appendFilterPagingBadgesAndPreparedLinksUseTheSameCommittedRows() = runBlocking {
        val parent = CoroutineScope(Job())
        try {
            val fetch = PlayerStreamFetch(parent, PlayerStreamPanel.SOURCES)
            val state = MutableStateFlow(fetch.begin(PlayerUiState(), clear = true))
            val initial = List(230) { row(it, if (it % 2 == 0) "A" else "B") }
            val appended = initial + List(50) { row(it + 230, "A") }
            val raw = initial[4]
            val prepared = raw.copy(url = "https://prepared.invalid")
            val badge = StreamBadge("HDR")
            val badges = StreamBadgeUpdates.fromMatches(listOf(raw), listOf(raw.copy(badges = listOf(badge))))
            fetch.updateResults(state) { it.receive(initial, resume = false) }
            coroutineScope {
                launch(Dispatchers.Default) { fetch.updateResults(state) { it.receive(appended, resume = false) } }
                launch(Dispatchers.Default) { fetch.updateResults(state) { it.applyBadges(badges) } }
                launch(Dispatchers.Default) { fetch.updateResults(state) { it.prepared(raw, prepared) } }
                launch(Dispatchers.Default) {
                    state.update { it.copy(sourceResults = it.sourceResults.selectAddon("A")) }
                    state.update { it.copy(sourceResults = it.sourceResults.nextPage()) }
                }
            }
            val visible = state.value.sourceFilteredStreams
            assertEquals(165, visible.size)
            assertTrue(visible.all { it.addonName == "A" })
            assertEquals(prepared.copy(badges = listOf(badge)), visible.single { it.name == raw.name })
            fetch.updateResults(state) { it.receive(appended, resume = false) }
            assertEquals(visible, state.value.sourceFilteredStreams)
            assertEquals(100, state.value.sourceResults.selectAddon(null).visible.size)
        } finally {
            parent.cancel()
        }
    }

    @Test fun originalRowKeysKeepPreparedLinksAndDuplicateDeliveriesFocusable() {
        val raw = row(4, "A")
        val mirror = raw.copy(url = "https://mirror.invalid")
        for (empty in listOf(PlayerStreamResults.sources(), PlayerStreamResults.episodes())) {
            val initial = empty.receive(listOf(raw, mirror, raw), resume = false)
            val keys = initial.visibleKeys()
            assertEquals(3, keys.toSet().size)
            val ready = initial.prepared(raw, raw.copy(url = "https://prepared.invalid"))
            assertEquals(keys, ready.visibleKeys())
            assertEquals(mirror.url, ready.visible[1].url)
            assertEquals("https://prepared.invalid", ready.visible[0].url)
            assertEquals("https://prepared.invalid", ready.visible[2].url)
        }
    }

    @Test fun lateEpisodeRowsBadgesErrorsAndPreparedLinksCannotCrossRequestIdentity() {
        val parent = CoroutineScope(Job())
        try {
            val first = PlayerStreamFetch(parent, PlayerStreamPanel.EPISODES)
            val next = PlayerStreamFetch(parent, PlayerStreamPanel.EPISODES)
            val state = MutableStateFlow(first.begin(PlayerUiState(), clear = true))
            val shared = row(7, "Provider")
            first.updateResults(state) { it.receive(listOf(shared), resume = false) }
            state.update { next.begin(it, clear = true) }
            next.updateResults(state) { it.receive(listOf(shared), resume = false) }
            val snapshot = state.value
            first.updateResults(state) { it.receive(emptyList(), resume = false) }
            first.updateResults(state) { it.prepared(shared, shared.copy(url = "https://old.invalid")) }
            val stale = StreamBadgeUpdates.fromMatches(listOf(shared), listOf(shared.copy(badges = listOf(StreamBadge("old")))))
            first.updateResults(state) { it.applyBadges(stale) }
            first.update(state) { it.copy(episodeStreamsError = "stale", isLoadingEpisodeStreams = true) }
            assertSame(snapshot, state.value)
            assertEquals(listOf(shared), state.value.episodeFilteredStreams)
            assertEquals(listOf(shared), first.newBadgeInputs(listOf(shared)))
            val another = row(8, "Provider")
            assertEquals(listOf(another), first.newBadgeInputs(listOf(shared, another)))
            next.scope.cancel()
            next.updateResults(state) { it.receive(emptyList(), resume = false) }
            assertSame(snapshot, state.value)
        } finally {
            parent.cancel()
        }
    }
}
