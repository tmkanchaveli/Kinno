package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class HomeGenre(val id: Int, val label: String, val movieGenreId: Int?, val tvGenreId: Int?)

// TMDB's movie and TV genre namespaces differ; ARVIO's paired categories are unions.
val HOME_GENRES = listOf(
    HomeGenre(28, "Action", 28, 10759), HomeGenre(12, "Adventure", 12, 10759),
    HomeGenre(35, "Comedy", 35, 35), HomeGenre(80, "Crime", 80, 80),
    HomeGenre(18, "Drama", 18, 18), HomeGenre(99, "Documentary", 99, 99),
    HomeGenre(10751, "Family", 10751, 10751),
    HomeGenre(14, "Fantasy", 14, 10765), HomeGenre(27, "Horror", 27, null),
    HomeGenre(878, "Sci-Fi", 878, 10765), HomeGenre(53, "Thriller", 53, null),
)
internal const val HOME_GENRE_ROW_KEY = "kinno_genres"
enum class HomeGenrePhase { IDLE, SETUP, LOADING, READY, EMPTY, ERROR }
data class HomeGenreRailState(
    val genre: HomeGenre = HOME_GENRES.first(),
    val phase: HomeGenrePhase = HomeGenrePhase.IDLE,
    val items: List<MetaPreview> = emptyList(),
    val profileId: Int = 1,
    val hasMore: Boolean = false,
    val returnFocusRequest: Long = 0L,
)
internal data class HomeGenreContext(
    val profileId: Int, val language: String, val configurationRevision: Long,
    val ready: Boolean, val configured: Boolean,
)

/** One visible genre request, isolated selections and positions, bounded one-hour public cache. */
internal class HomeGenreRailController(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val selectionDebounceMillis: Long = HOME_RAIL_FOCUS_SETTLE_MS,
    private val fetch: suspend (HomeGenre, String, (List<MetaPreview>) -> Unit) -> TmdbEntityRailPageResult,
) {
    private data class CacheKey(val context: HomeGenreContext, val genreId: Int)
    private data class Cached(val items: List<MetaPreview>, val hasMore: Boolean, val savedAt: Long)
    private val cache = object : LinkedHashMap<CacheKey, Cached>(20, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Cached>) = size > 20
    }
    private val selectedByProfile = mutableMapOf<Int, Int>()
    private val positions = mutableMapOf<Pair<Int, Int>, HomeNetworkPosition>()
    private val mutableState = MutableStateFlow(HomeGenreRailState())
    val state = mutableState.asStateFlow()
    private var context: HomeGenreContext? = null
    private var availableIds = HOME_GENRES.map { it.id }
    private var visible = false
    private var generation = 0L
    private var request: Job? = null
    private var focusRequest: Job? = null
    private var pendingFocusId: Int? = null
    private var returnFocusSequence = 0L

    fun configure(next: HomeGenreContext, choices: List<Int> = HOME_GENRES.map { it.id }) {
        val valid = choices.distinct().filter { id -> HOME_GENRES.any { it.id == id } }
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
        val genre = HOME_GENRES.firstOrNull { it.id == id } ?: HOME_GENRES.first()
        val selectionChanged = mutableState.value.genre != genre || wasEmpty != valid.isEmpty()
        if (old != next || selectionChanged) {
            cancelPendingFocus()
            mutableState.value = HomeGenreRailState(genre = genre, profileId = next.profileId)
        }
        if (id != null) selectedByProfile[next.profileId] = id
        // Reordering or hiding another tab cannot restart this tab's in-flight request.
        if (old != next || selectionChanged ||
            (pendingFocusRemoved && mutableState.value.phase == HomeGenrePhase.LOADING && request?.isActive != true)) load()
    }

    fun setVisible(value: Boolean) {
        if (value == visible) return
        visible = value
        if (visible) load() else { cancelPendingFocus(); generation++; request?.cancel(); request = null }
    }

    fun select(id: Int) {
        if (id !in availableIds) return
        cancelPendingFocus()
        cancelReturnForUserSelection()
        selectGenre(id)
    }

    fun focusSelect(id: Int) {
        if (id !in availableIds) return
        cancelReturnForUserSelection()
        if (pendingFocusId == id && focusRequest?.isActive == true) return
        cancelPendingFocus()
        if (!visible) { selectGenre(id); return }
        val current = mutableState.value
        if (current.genre.id == id &&
            (current.phase != HomeGenrePhase.LOADING || request?.isActive == true)) return
        val captured = context
        val token = ++generation
        request?.cancel()
        request = null
        pendingFocusId = id
        focusRequest = scope.launch {
            delay(selectionDebounceMillis)
            if (generation != token || context != captured || !visible || id !in availableIds) return@launch
            focusRequest = null
            pendingFocusId = null
            selectGenre(id)
        }
    }

    private fun cancelReturnForUserSelection() {
        if (mutableState.value.returnFocusRequest != 0L) {
            mutableState.value = mutableState.value.copy(returnFocusRequest = 0L)
        }
    }

    private fun cancelPendingFocus() {
        focusRequest?.cancel()
        focusRequest = null
        pendingFocusId = null
    }

    private fun selectGenre(id: Int) {
        if (id !in availableIds) return
        val genre = HOME_GENRES.firstOrNull { it.id == id } ?: return
        if (genre == mutableState.value.genre) {
            if (mutableState.value.phase == HomeGenrePhase.LOADING && request?.isActive != true) load()
            return
        }
        selectedByProfile[mutableState.value.profileId] = id
        mutableState.value = HomeGenreRailState(genre = genre, profileId = mutableState.value.profileId)
        load()
    }

    fun retry() { cancelPendingFocus(); load(force = true) }
    /** Owned by the Home entry, not a lazy row that may be disposed by navigation. */
    fun requestReturnFocus() {
        if (context?.ready != true) return
        mutableState.value = mutableState.value.copy(returnFocusRequest = ++returnFocusSequence)
    }
    fun consumeReturnFocus(request: Long) {
        if (request != 0L && mutableState.value.returnFocusRequest == request) {
            mutableState.value = mutableState.value.copy(returnFocusRequest = 0L)
        }
    }
    fun position(id: Int) = positions[(context?.profileId ?: 1) to id] ?: HomeNetworkPosition()
    fun rememberPosition(profileId: Int, id: Int, position: HomeNetworkPosition) {
        if (context?.profileId == profileId && HOME_GENRES.any { it.id == id }) positions[profileId to id] = position
    }

    private fun load(force: Boolean = false) {
        val token = ++generation
        request?.cancel()
        val captured = context ?: return
        val genre = mutableState.value.genre
        if (!captured.ready || genre.id !in availableIds) return
        if (!captured.configured) {
            mutableState.value = mutableState.value.copy(phase = HomeGenrePhase.SETUP, items = emptyList())
            return
        }
        if (!visible) return
        val key = CacheKey(captured, genre.id)
        val cached = if (force) null else cache[key]?.takeIf { nowMillis() - it.savedAt in 0 until 3_600_000L }
        if (cached != null) {
            mutableState.value = mutableState.value.copy(items = cached.items, hasMore = cached.hasMore,
                phase = if (cached.items.isEmpty()) HomeGenrePhase.EMPTY else HomeGenrePhase.READY)
            return
        }
        mutableState.value = mutableState.value.copy(phase = HomeGenrePhase.LOADING, items = emptyList())
        request = scope.launch {
            try {
                val result = fetch(genre, captured.language) { items ->
                    scope.launch {
                        if (generation == token && context == captured && visible && mutableState.value.phase == HomeGenrePhase.LOADING) {
                            mutableState.value = mutableState.value.copy(items = items.take(20))
                        }
                    }
                }
                coroutineContext.ensureActive()
                if (generation != token || context != captured || !visible) return@launch
                val items = result.items.take(20)
                if (!result.failed) cache[key] = Cached(items, result.hasMore, nowMillis())
                mutableState.value = mutableState.value.copy(items = items, hasMore = result.hasMore, phase = when {
                    result.failed -> HomeGenrePhase.ERROR
                    items.isEmpty() -> HomeGenrePhase.EMPTY
                    else -> HomeGenrePhase.READY
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == token && context == captured) mutableState.value = mutableState.value.copy(phase = HomeGenrePhase.ERROR)
            }
        }
    }
}
