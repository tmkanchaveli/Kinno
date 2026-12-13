package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvProgram
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.sports.*

/** One snapshot only, owned by the serial guide flow and evaluated on its worker dispatcher. */
internal class SportsGuideMatchCache(
    private val match: (List<LiveTvChannel>, Map<String, List<LiveTvProgram>>, SportsPreferences, Long, () -> Unit) -> SportsBrowseResult = ::matchSportsGuide,
) {
    private data class Inputs(val profile: Int, val version: Long, val ready: Boolean,
        val channels: List<LiveTvChannel>, val programs: Map<String, List<LiveTvProgram>>,
        val preferences: SportsPreferences?, val now: Long)
    private var inputs: Inputs? = null
    private var result = SportsBrowseResult()

    fun clear() { inputs = null; result = SportsBrowseResult() }

    fun matches(live: LiveTvState, preferences: SportsPreferences?, now: Long, checkCancelled: () -> Unit): SportsBrowseResult {
        checkCancelled()
        val next = Inputs(live.profileId, live.storageVersion, live.ready, live.channels, live.programs, preferences, now)
        if (next == inputs) return result
        val matched = if (live.ready && preferences?.completed == true)
            match(live.channels, live.programs, preferences, now, checkCancelled) else SportsBrowseResult()
        checkCancelled()
        inputs = next
        result = matched
        return matched
    }
}

/** Reuse only the current guide index and the current feed/detail lists; never share across profiles. */
internal class SportsFixtureProjectionCache(
    private val indexFor: (List<LiveTvChannel>, Map<String, List<LiveTvProgram>>, () -> Unit) -> SportsFixtureWatchIndex = ::SportsFixtureWatchIndex,
) {
    private var scope: Pair<Int, Long>? = null
    private var channels: List<LiveTvChannel>? = null
    private var programs: Map<String, List<LiveTvProgram>>? = null
    private var matchedAt: Long? = null
    private var index: SportsFixtureWatchIndex? = null
    private var feedInput: List<SportsFixture>? = null
    private var feedOutput = emptyList<SportsFixture>()
    private var detailInput: List<SportsFixture>? = null
    private var detailOutput = emptyList<SportsFixture>()

    fun project(hub: SportsHubState, live: LiveTvState, nowMillis: Long, checkCancelled: () -> Unit): SportsHubState {
        checkCancelled()
        val nextScope = hub.profileId to hub.storageVersion
        val ready = live.ready && live.profileId == hub.profileId && live.storageVersion == hub.storageVersion
        val nextChannels = if (ready) live.channels else emptyList()
        val nextPrograms = if (ready) live.programs else emptyMap()
        if (scope != nextScope || channels != nextChannels || programs != nextPrograms) {
            val nextIndex = indexFor(nextChannels, nextPrograms, checkCancelled)
            checkCancelled()
            scope = nextScope
            channels = nextChannels
            programs = nextPrograms
            index = nextIndex
            feedInput = null
            detailInput = null
            feedOutput = emptyList()
            detailOutput = emptyList()
        }
        if (matchedAt != nowMillis) {
            matchedAt = nowMillis
            feedInput = null
            detailInput = null
        }
        fun projectItems(items: List<SportsFixture>) = items.mapIndexed { i, fixture ->
            if (i % 32 == 0) checkCancelled()
            fixture.copy(watchOptions = checkNotNull(index).match(fixture, nowMillis, checkCancelled))
        }
        if (feedInput != hub.fixtures) {
            val projected = projectItems(hub.fixtures)
            checkCancelled()
            feedInput = hub.fixtures
            feedOutput = projected
        }
        val detail = hub.detail
        if (detail == null) {
            detailInput = null
            detailOutput = emptyList()
        } else if (detailInput != detail.fixtures) {
            val projected = projectItems(detail.fixtures)
            checkCancelled()
            detailInput = detail.fixtures
            detailOutput = projected
        }
        return hub.copy(fixtures = feedOutput, detail = detail?.copy(fixtures = detailOutput))
    }
}
