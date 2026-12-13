package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.core.tmdb.isReleasedNetworkDate
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class HomeNetwork(val id: Int, val label: String)

// Verified against TMDB's official TV network export dated 2026-11-14.
val HOME_NETWORKS = listOf(
    HomeNetwork(213, "Netflix"), HomeNetwork(2739, "Disney+"), HomeNetwork(1024, "Prime Video"),
    HomeNetwork(453, "Hulu"), HomeNetwork(3353, "Peacock"), HomeNetwork(4330, "Paramount+"),
    HomeNetwork(49, "HBO"), HomeNetwork(2552, "Apple TV"), HomeNetwork(67, "Showtime"),
    HomeNetwork(174, "AMC"), HomeNetwork(88, "FX"), HomeNetwork(4, "BBC One"),
    HomeNetwork(1112, "Crunchyroll"), HomeNetwork(56, "Cartoon Network"), HomeNetwork(13, "Nickelodeon")
)

internal const val HOME_NETWORK_ROW_KEY = "nuviofork_networks"
internal const val HOME_RAIL_FOCUS_SETTLE_MS = 200L
enum class HomeNetworkPhase { IDLE, SETUP, LOADING, READY, EMPTY, ERROR }
data class HomeNetworkRailState(
    val network: HomeNetwork = HOME_NETWORKS.first(),
    val phase: HomeNetworkPhase = HomeNetworkPhase.IDLE,
    val items: List<MetaPreview> = emptyList(),
    val profileId: Int = 1,
)

internal data class HomeNetworkContext(
    val profileId: Int,
    val language: String,
    val configurationRevision: Long,
    val ready: Boolean,
    val configured: Boolean,
)

data class HomeNetworkPosition(val firstVisibleIndex: Int = 0, val offset: Int = 0, val focusedIndex: Int = 0)

/** One active request and bounded public-result cache; no credentials enter this state. */
internal class HomeNetworkRailController(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val progressiveFetch: (suspend (Int, String, (List<MetaPreview>) -> Unit) -> TmdbEntityRailPageResult)? = null,
    private val fetch: suspend (networkId: Int, language: String) -> TmdbEntityRailPageResult,
) {
    private data class CacheKey(val context: HomeNetworkContext, val networkId: Int)
    private data class CachedItems(val items: List<MetaPreview>, val savedAt: Long)
    private val cache = object : LinkedHashMap<CacheKey, CachedItems>(28, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, CachedItems>) = size > 28
    }
    private val selectedByProfile = mutableMapOf<Int, Int>()
    private val positions = mutableMapOf<Pair<Int, Int>, HomeNetworkPosition>()
    private val mutableState = MutableStateFlow(HomeNetworkRailState())
    val state = mutableState.asStateFlow()
    private var context: HomeNetworkContext? = null
    private var availableIds = HOME_NETWORKS.map { it.id }
    private var active = false
    private var generation = 0L
    private var request: Job? = null
    private var focusRequest: Job? = null
    private var pendingFocusId: Int? = null

    fun configure(next: HomeNetworkContext, choices: List<Int> = HOME_NETWORKS.map { it.id }) {
        val valid = choices.distinct().filter { id -> HOME_NETWORKS.any { it.id == id } }
        if (next == context && availableIds == valid) return
        val old = context
        val wasEmpty = availableIds.isEmpty()
        val pendingFocusRemoved = pendingFocusId?.let { it !in valid } == true
        if (pendingFocusRemoved) cancelPendingFocus()
        availableIds = valid
        context = next
        if (old?.configurationRevision != next.configurationRevision) cache.clear()
        val selected = selectedByProfile[next.profileId] ?: valid.firstOrNull()
        val id = selected.takeIf { it in valid } ?: valid.firstOrNull()
        val network = HOME_NETWORKS.firstOrNull { it.id == id } ?: HOME_NETWORKS.first()
        val selectionChanged = mutableState.value.network != network || wasEmpty != valid.isEmpty()
        if (old != next || selectionChanged) {
            cancelPendingFocus()
            mutableState.value = HomeNetworkRailState(network = network, profileId = next.profileId)
        }
        if (id != null) selectedByProfile[next.profileId] = id
        // Reordering or hiding another tab cannot restart this tab's in-flight request.
        if (old != next || selectionChanged ||
            (pendingFocusRemoved && mutableState.value.phase == HomeNetworkPhase.LOADING && request?.isActive != true)) load()
    }

    fun activate() {
        if (active && (focusRequest?.isActive == true ||
                (mutableState.value.phase == HomeNetworkPhase.LOADING && request?.isActive == true))) return
        active = true
        load()
    }

    /** Stop this rail's waiter and follow-up discovery; shared weekly cache work owns its lifetime. */
    fun deactivate() {
        cancelPendingFocus()
        if (!active) return
        active = false
        generation++
        request?.cancel()
        request = null
    }

    fun select(networkId: Int) {
        if (networkId !in availableIds) return
        cancelPendingFocus()
        selectNetwork(networkId)
    }

    /** Keep the displayed catalog stable while remote focus traverses the tabs. */
    fun focusSelect(networkId: Int) {
        if (networkId !in availableIds) return
        if (pendingFocusId == networkId && focusRequest?.isActive == true) return
        cancelPendingFocus()
        if (!active) { selectNetwork(networkId); return }
        val current = mutableState.value
        if (current.network.id == networkId &&
            (current.phase != HomeNetworkPhase.LOADING || request?.isActive == true)) return
        val captured = context
        val token = ++generation
        request?.cancel()
        request = null
        pendingFocusId = networkId
        focusRequest = scope.launch {
            delay(HOME_RAIL_FOCUS_SETTLE_MS)
            if (generation != token || context != captured || !active || networkId !in availableIds) return@launch
            focusRequest = null
            pendingFocusId = null
            selectNetwork(networkId)
        }
    }

    private fun cancelPendingFocus() {
        focusRequest?.cancel()
        focusRequest = null
        pendingFocusId = null
    }

    private fun selectNetwork(networkId: Int) {
        if (networkId !in availableIds) return
        val network = HOME_NETWORKS.firstOrNull { it.id == networkId } ?: return
        if (mutableState.value.network == network) {
            if (mutableState.value.phase in setOf(HomeNetworkPhase.IDLE, HomeNetworkPhase.SETUP, HomeNetworkPhase.ERROR) ||
                (mutableState.value.phase == HomeNetworkPhase.LOADING && request?.isActive != true)) load()
            return
        }
        val profileId = context?.profileId ?: mutableState.value.profileId
        selectedByProfile[profileId] = networkId
        mutableState.value = HomeNetworkRailState(network = network, profileId = profileId)
        load()
    }

    fun retry() { cancelPendingFocus(); load(force = true) }
    fun position(networkId: Int) = positions[(context?.profileId ?: 1) to networkId] ?: HomeNetworkPosition()
    fun rememberPosition(profileId: Int, networkId: Int, position: HomeNetworkPosition) {
        if (profileId != context?.profileId) return
        if (HOME_NETWORKS.none { it.id == networkId }) return
        positions[profileId to networkId] = position
    }

    private fun load(force: Boolean = false) {
        val token = ++generation
        request?.cancel()
        val captured = context ?: return
        val network = mutableState.value.network
        if (!captured.ready || network.id !in availableIds) return
        if (!captured.configured) {
            mutableState.value = mutableState.value.copy(phase = HomeNetworkPhase.SETUP, items = emptyList())
            return
        }
        if (!active) return
        val key = CacheKey(captured, network.id)
        val cached = if (force) null else cache[key]?.takeIf {
            nowMillis() - it.savedAt in 0 until 3_600_000L && it.items.all { item -> isReleasedNetworkDate(item.released) }
        }
        if (cached != null) {
            mutableState.value = mutableState.value.copy(
                phase = if (cached.items.isEmpty()) HomeNetworkPhase.EMPTY else HomeNetworkPhase.READY,
                items = cached.items,
            )
            return
        }
        mutableState.value = mutableState.value.copy(phase = HomeNetworkPhase.LOADING, items = emptyList())
        request = scope.launch {
            try {
                coroutineContext.ensureActive()
                if (generation != token || context != captured || mutableState.value.network.id != network.id) return@launch
                val publish: (List<MetaPreview>) -> Unit = { verified ->
                    scope.launch {
                        if (generation == token && context == captured && mutableState.value.network.id == network.id &&
                            mutableState.value.phase == HomeNetworkPhase.LOADING) {
                            mutableState.value = mutableState.value.copy(items = verified.take(20))
                        }
                    }
                }
                val result = progressiveFetch?.invoke(network.id, captured.language, publish)
                    ?: fetch(network.id, captured.language)
                coroutineContext.ensureActive()
                if (generation != token || context != captured || mutableState.value.network.id != network.id) return@launch
                if (result.failed) {
                    mutableState.value = mutableState.value.copy(phase = HomeNetworkPhase.ERROR, items = result.items.take(20))
                } else {
                    val items = result.items.take(20)
                    cache[key] = CachedItems(items, nowMillis())
                    mutableState.value = mutableState.value.copy(
                        phase = if (items.isEmpty()) HomeNetworkPhase.EMPTY else HomeNetworkPhase.READY,
                        items = items,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == token && context == captured) {
                    mutableState.value = mutableState.value.copy(phase = HomeNetworkPhase.ERROR)
                }
            }
        }
    }
}
