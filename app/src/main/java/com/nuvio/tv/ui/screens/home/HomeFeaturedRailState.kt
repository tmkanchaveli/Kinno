package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.CollectionSource
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal data class HomeFeaturedContext(
    val profileId: Int,
    val language: String = "en",
    val configurationRevision: Long = 0,
    val hideUnreleased: Boolean = false,
    val posterPattern: String = "",
    val addons: List<Addon> = emptyList(),
    val ready: Boolean = false,
)

data class HomeFeaturedChoice(val tabId: Int, val folder: CollectionFolder)

data class HomeFeaturedRailState(
    val profileId: Int = 0,
    val collection: Collection? = null,
    val choices: List<HomeFeaturedChoice> = emptyList(),
    val selected: HomeFeaturedChoice? = null,
    val phase: HomeNetworkPhase = HomeNetworkPhase.IDLE,
    val entries: List<HomeFeaturedEntry> = emptyList(),
    val returnFocusRequest: Long = 0,
) {
    val rowKey: String? get() = collection?.let { "collection_${it.id}" }
}

internal data class HomeFeaturedRequest(
    val context: HomeFeaturedContext,
    val collectionId: String,
    val folder: CollectionFolder,
    val today: LocalDate,
)

/** Only the existing valid Featured collection is adapted; other collections retain their model. */
internal fun featuredCollection(collections: List<Collection>): Collection? = collections.firstOrNull {
    it.title.trim().equals("Featured", ignoreCase = true) && it.folders.isNotEmpty() &&
        it.id.isNotBlank() && it.folders.all { folder -> folder.id.isNotBlank() } &&
        it.folders.map { folder -> folder.id }.distinct().size == it.folders.size
}

/** One current folder request; selection/positions survive disposal without storing UI objects. */
internal class HomeFeaturedRailController(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
    private val settleMillis: Long = HOME_RAIL_FOCUS_SETTLE_MS,
    private val fetch: suspend (HomeFeaturedRequest) -> HomeFeaturedLoadResult,
) {
    private data class CacheKey(val context: HomeFeaturedContext, val collectionId: String,
        val folderId: String, val sources: List<CollectionSource>, val day: LocalDate)
    private data class Cached(val result: HomeFeaturedLoadResult, val savedAt: Long)
    private data class Owner(val profileId: Int, val collectionId: String)
    private data class PositionKey(val owner: Owner, val folderId: String)
    private data class BrowseOrigin(val context: HomeFeaturedContext, val collectionId: String,
        val folderId: String, val hidden: Boolean = false)
    private val cache = object : LinkedHashMap<CacheKey, Cached>(12, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Cached>?) = size > 12
    }
    private val selections = object : LinkedHashMap<Owner, String>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Owner, String>?) = size > 8
    }
    private val positions = object : LinkedHashMap<PositionKey, HomeNetworkPosition>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PositionKey, HomeNetworkPosition>?) = size > 64
    }
    private var tabSequence = 0
    private var tabIds = emptyMap<String, Int>()
    private var context: HomeFeaturedContext? = null
    private var pageActive = false
    private var nearVisible = false
    private var generation = 0L
    private var request: Job? = null
    private var focusRequest: Job? = null
    private var pendingFocusId: Int? = null
    private var browseOrigin: BrowseOrigin? = null
    private var returnSequence = 0L
    private val mutableState = MutableStateFlow(HomeFeaturedRailState())
    val state = mutableState.asStateFlow()

    fun configure(next: HomeFeaturedContext, collection: Collection?) {
        val valid = collection?.let { featuredCollection(listOf(it)) }
        val previous = mutableState.value
        if (context == next && previous.collection == valid) return
        cancelWork()
        browseOrigin = null
        val contextChanged = context != next
        val ownerChanged = context?.profileId != next.profileId || previous.collection?.id != valid?.id
        context = next
        if (contextChanged) cache.clear()
        val oldIds = if (ownerChanged) emptyMap() else tabIds
        tabIds = valid?.folders.orEmpty().associate { folder ->
            folder.id to (oldIds[folder.id] ?: ++tabSequence)
        }
        val choices = valid?.folders.orEmpty().map { HomeFeaturedChoice(tabIds.getValue(it.id), it) }
        val owner = valid?.let { Owner(next.profileId, it.id) }
        val remembered = owner?.let { selections[it] }
        val selected = choices.firstOrNull { it.folder.id == remembered } ?: choices.firstOrNull()
        if (owner != null && selected != null) selections[owner] = selected.folder.id
        val keep = !contextChanged && !ownerChanged && previous.selected?.folder?.id == selected?.folder?.id &&
            previous.selected?.folder?.sources == selected?.folder?.sources
        mutableState.value = HomeFeaturedRailState(next.profileId, valid, choices, selected,
            phase = if (keep && previous.phase != HomeNetworkPhase.LOADING) previous.phase else HomeNetworkPhase.IDLE,
            entries = if (keep) previous.entries else emptyList())
        load()
    }

    fun setPageActive(active: Boolean) {
        if (pageActive == active) return
        pageActive = active
        if (!active) {
            cancelWork()
            browseOrigin = browseOrigin?.copy(hidden = true)
        } else {
            val origin = browseOrigin
            if (origin?.hidden == true && origin.context == context &&
                origin.collectionId == mutableState.value.collection?.id &&
                origin.folderId == mutableState.value.selected?.folder?.id) {
                mutableState.value = mutableState.value.copy(returnFocusRequest = ++returnSequence)
            }
            browseOrigin = null
            load()
        }
    }

    fun setVisible(visible: Boolean) {
        if (nearVisible == visible) return
        nearVisible = visible
        if (visible) load() else cancelWork()
    }

    fun select(id: Int) {
        if (mutableState.value.choices.none { it.tabId == id }) return
        cancelFocus()
        browseOrigin = null
        mutableState.value = mutableState.value.copy(returnFocusRequest = 0)
        selectChoice(id)
    }

    fun focusSelect(id: Int) {
        if (mutableState.value.choices.none { it.tabId == id }) return
        browseOrigin = null
        mutableState.value = mutableState.value.copy(returnFocusRequest = 0)
        if (pendingFocusId == id && focusRequest?.isActive == true) return
        cancelFocus()
        if (!pageActive || !nearVisible) { selectChoice(id); return }
        if (mutableState.value.selected?.tabId == id &&
            (mutableState.value.phase != HomeNetworkPhase.LOADING || request?.isActive == true)) return
        val captured = context
        val token = ++generation
        request?.cancel(); request = null
        pendingFocusId = id
        focusRequest = scope.launch {
            delay(settleMillis)
            if (generation != token || captured != context || !pageActive || !nearVisible) return@launch
            focusRequest = null; pendingFocusId = null
            selectChoice(id)
        }
    }

    private fun selectChoice(id: Int) {
        val current = mutableState.value
        val choice = current.choices.firstOrNull { it.tabId == id } ?: return
        if (current.selected?.tabId != id) {
            cancelRequest()
            current.collection?.let { selections[Owner(current.profileId, it.id)] = choice.folder.id }
            mutableState.value = current.copy(selected = choice, entries = emptyList(), phase = HomeNetworkPhase.IDLE,
                returnFocusRequest = 0)
        }
        load()
    }

    fun prepareBrowse(id: Int): HomeFeaturedChoice? {
        select(id)
        val current = mutableState.value
        val captured = context ?: return null
        val selected = current.selected?.takeIf { it.tabId == id } ?: return null
        val collection = current.collection ?: return null
        browseOrigin = BrowseOrigin(captured, collection.id, selected.folder.id)
        return selected
    }

    fun consumeReturnFocus(token: Long) {
        if (token > 0 && mutableState.value.returnFocusRequest == token)
            mutableState.value = mutableState.value.copy(returnFocusRequest = 0)
    }

    fun position(id: Int): HomeNetworkPosition {
        val current = mutableState.value
        val folder = current.choices.firstOrNull { it.tabId == id }?.folder ?: return HomeNetworkPosition()
        val collection = current.collection ?: return HomeNetworkPosition()
        return positions[PositionKey(Owner(current.profileId, collection.id), folder.id)] ?: HomeNetworkPosition()
    }

    fun rememberPosition(profileId: Int, id: Int, position: HomeNetworkPosition) {
        val current = mutableState.value
        if (current.profileId != profileId) return
        val folder = current.choices.firstOrNull { it.tabId == id }?.folder ?: return
        val collection = current.collection ?: return
        positions[PositionKey(Owner(profileId, collection.id), folder.id)] = position
    }

    fun retry() { cancelFocus(); load(force = true) }
    private fun cancelFocus() { focusRequest?.cancel(); focusRequest = null; pendingFocusId = null }
    private fun cancelRequest() { generation++; request?.cancel(); request = null }
    private fun cancelWork() { cancelFocus(); cancelRequest() }

    private fun load(force: Boolean = false) {
        val captured = context ?: return
        val current = mutableState.value
        val collection = current.collection ?: return
        val choice = current.selected ?: return
        if (!captured.ready || !pageActive || !nearVisible) return
        if (focusRequest?.isActive == true) return
        if (!force && request?.isActive == true) return
        val day = today()
        val key = CacheKey(captured, collection.id, choice.folder.id, choice.folder.sources, day)
        val cached = if (force) null else cache[key]?.takeIf { nowMillis() - it.savedAt in 0 until 3_600_000L }
        if (cached != null) {
            mutableState.value = current.copy(entries = cached.result.entries,
                phase = if (cached.result.entries.isEmpty()) HomeNetworkPhase.EMPTY else HomeNetworkPhase.READY)
            return
        }
        cancelRequest()
        val token = generation
        mutableState.value = current.copy(phase = HomeNetworkPhase.LOADING, entries = emptyList())
        request = scope.launch {
            try {
                val result = fetch(HomeFeaturedRequest(captured, collection.id, choice.folder, day))
                coroutineContext.ensureActive()
                if (generation != token || context != captured || !pageActive || !nearVisible ||
                    mutableState.value.selected?.tabId != choice.tabId) return@launch
                val bounded = result.copy(entries = result.entries.take(HOME_FEATURED_PREVIEW_LIMIT))
                if (!bounded.failed) cache[key] = Cached(bounded, nowMillis())
                mutableState.value = mutableState.value.copy(entries = bounded.entries, phase = when {
                    bounded.failed -> HomeNetworkPhase.ERROR
                    bounded.entries.isEmpty() -> HomeNetworkPhase.EMPTY
                    else -> HomeNetworkPhase.READY
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == token && context == captured && pageActive && nearVisible)
                    mutableState.value = mutableState.value.copy(phase = HomeNetworkPhase.ERROR)
            }
        }
    }
}
