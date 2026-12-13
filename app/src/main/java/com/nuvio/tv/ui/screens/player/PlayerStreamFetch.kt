package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.components.SourceChipItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal enum class PlayerStreamPanel { SOURCES, EPISODES }
internal enum class StreamPanelLoad { FRESH, RESUME, CACHED }

/** Main-thread owner of a panel's provider collection and its dependent badge/link jobs. */
internal class PlayerStreamPanelSession(private val scope: CoroutineScope, private val panel: PlayerStreamPanel) {
    private var target: String? = null
    private var active: PlayerStreamFetch? = null
    private var completed = false
    private var closed = false

    fun start(key: String, forceRefresh: Boolean, hasPayload: Boolean): PlayerStreamFetch? {
        if (closed) return null
        val sameTarget = key == target && !forceRefresh
        if (sameTarget && panel == PlayerStreamPanel.SOURCES && !completed && active?.isCollecting == true) return null
        val mode = when {
            !sameTarget || !hasPayload -> StreamPanelLoad.FRESH
            completed -> StreamPanelLoad.CACHED
            panel == PlayerStreamPanel.SOURCES -> StreamPanelLoad.RESUME
            else -> StreamPanelLoad.FRESH
        }
        cancel()
        target = key
        completed = mode == StreamPanelLoad.CACHED
        return PlayerStreamFetch(scope, panel, mode).also { active = it }
    }

    fun complete(fetch: PlayerStreamFetch): Boolean {
        if (active !== fetch || !fetch.scope.isActive) return false
        completed = true
        return true
    }

    fun cancel() {
        active?.cancel()
        active = null
    }

    fun close() {
        closed = true
        cancel()
    }
}

/** Only work from the active fetch may publish rows, provider status, or prepared links. */
internal class PlayerStreamFetch(
    parent: CoroutineScope,
    private val panel: PlayerStreamPanel,
    val mode: StreamPanelLoad = StreamPanelLoad.FRESH
) {
    private val job = SupervisorJob(parent.coroutineContext[Job])
    val scope = CoroutineScope(parent.coroutineContext + job)
    private var collection: Job? = null
    val isCollecting: Boolean get() = collection?.isActive == true
    private val scheduledBadges = mutableSetOf<Stream>()
    var preparationStarted = false

    fun launchCollector(block: suspend CoroutineScope.() -> Unit) {
        collection = scope.launch(block = block)
    }

    fun cancel() = job.cancel()

    // Called by the sequential collector before starting background jobs.
    fun newBadgeInputs(rows: List<Stream>): List<Stream> = rows.filter(scheduledBadges::add)

    fun begin(state: PlayerUiState, clear: Boolean): PlayerUiState =
        withResults(state, results(state).begin(job, clear))

    fun update(state: MutableStateFlow<PlayerUiState>, transform: (PlayerUiState) -> PlayerUiState) {
        state.update { current -> if (results(current).owns(job)) transform(current) else current }
    }

    fun updateResults(state: MutableStateFlow<PlayerUiState>, transform: (PlayerStreamResults) -> PlayerStreamResults) =
        update(state) { current -> withResults(current, transform(results(current))) }

    fun results(state: PlayerUiState) =
        if (panel == PlayerStreamPanel.SOURCES) state.sourceResults else state.episodeResults

    private fun withResults(state: PlayerUiState, results: PlayerStreamResults) =
        if (panel == PlayerStreamPanel.SOURCES) state.copy(sourceResults = results) else state.copy(episodeResults = results)

    fun chips(state: PlayerUiState): List<SourceChipItem> =
        if (panel == PlayerStreamPanel.SOURCES) state.sourceChips else state.episodeSourceChips

    fun withChips(state: PlayerUiState, chips: List<SourceChipItem>) =
        if (panel == PlayerStreamPanel.SOURCES) state.copy(sourceChips = chips) else state.copy(episodeSourceChips = chips)
}
