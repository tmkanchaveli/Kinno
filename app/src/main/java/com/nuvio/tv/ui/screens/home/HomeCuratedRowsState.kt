package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.homecatalogs.HOME_CATALOGS
import com.nuvio.tv.core.homecatalogs.HomeCatalogShelfResult
import com.nuvio.tv.domain.model.ProfileHomeCustomization
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val HOME_CURATED_PREFIX = "kinno_curated:"
internal const val HOME_CURATED_ADDON = "kinno_public_catalogs"
enum class HomeCuratedPhase { IDLE, LOADING, READY, EMPTY, ERROR }

data class HomeCuratedShelfState(
    val phase: HomeCuratedPhase = HomeCuratedPhase.IDLE,
    val items: List<MetaPreview> = emptyList(),
    val metadataIncomplete: Boolean = false,
)

data class HomeCuratedRowsState(
    val profileId: Int = 1,
    val shelves: Map<String, HomeCuratedShelfState> = HOME_CATALOGS.associate { it.id to HomeCuratedShelfState() },
)

data class HomeCuratedRowsBinding(
    val state: HomeCuratedRowsState,
    val activate: (String) -> Unit,
    val retry: (String) -> Unit,
    val setVisibleIds: (Set<String>) -> Unit = { ids -> ids.forEach(activate) },
    val setProvidedIds: (Set<String>) -> Unit = {},
    val presentationCache: HomeCuratedPresentationCache = HomeCuratedPresentationCache(),
    val customization: ProfileHomeCustomization? = null,
)

internal data class HomeCuratedContext(
    val profileId: Int,
    val language: String,
    val configurationRevision: Long,
    val ready: Boolean,
    val hideUnreleased: Boolean = false,
)

/** Stable shelf identities exist before IO. Only explicitly activated shelves request data. */
internal class HomeCuratedRowsController(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (String, String, Boolean, (List<MetaPreview>) -> Unit) -> HomeCatalogShelfResult,
) {
    private val mutableState = MutableStateFlow(HomeCuratedRowsState())
    val state = mutableState.asStateFlow()
    private var context: HomeCuratedContext? = null
    private var generation = 0L
    private val jobs = mutableMapOf<String, Job>()
    private val requestIds = mutableMapOf<String, Long>()
    private var requestSequence = 0L
    private val completedAt = mutableMapOf<String, Long>()
    private val active = linkedSetOf<String>()
    private val providedIds = mutableSetOf<String>()
    private var enabledIds = HOME_CATALOGS.map { it.id }
    private var pageVisible = true
    private val permits = Semaphore(2)

    fun configure(next: HomeCuratedContext, choices: List<String> = HOME_CATALOGS.map { it.id }) {
        val valid = choices.distinct().filter { id -> HOME_CATALOGS.any { it.id == id } }
        if (next == context) {
            if (enabledIds != valid) {
                enabledIds = valid
                active.retainAll(valid.toSet())
                cancelRequests(jobs.keys.filterTo(mutableSetOf()) { it !in valid })
            }
            return
        }
        enabledIds = valid
        if (context != null && next.profileId != context?.profileId) providedIds.clear()
        generation++
        jobs.values.forEach(Job::cancel)
        jobs.clear()
        requestIds.clear()
        completedAt.clear()
        active.clear()
        context = next
        mutableState.value = HomeCuratedRowsState(profileId = next.profileId)
        if (next.ready) enabledIds.firstOrNull()?.let(::activate)
    }

    fun activate(id: String) {
        if (id !in enabledIds) return
        active += id
        request(id, force = false)
    }

    fun retry(id: String) {
        if (id !in enabledIds) return
        active += id
        request(id, force = true)
    }

    fun refreshActive() = active.toList().forEach { request(it, force = false) }

    fun setPageVisible(visible: Boolean) {
        if (pageVisible == visible) return
        pageVisible = visible
        if (!visible) cancelRequests(jobs.keys.toSet()) else refreshActive()
    }

    /** The current viewport plus the existing two-row lookahead, not every shelf ever visited. */
    fun setVisibleIds(ids: Set<String>) {
        val valid = ids.filterTo(linkedSetOf()) { it in enabledIds }
        active.clear()
        active += valid
        cancelRequests(jobs.keys.filterTo(mutableSetOf()) { it !in valid })
        refreshActive()
    }

    /** An enabled exact-source catalog supplies these rows; do not hydrate a discarded duplicate. */
    fun setProvidedIds(ids: Set<String>) {
        val valid = ids.filterTo(mutableSetOf()) { id -> HOME_CATALOGS.any { it.id == id } }
        if (valid == providedIds) return
        providedIds.clear()
        providedIds += valid
        cancelRequests(valid)
        refreshActive()
    }

    private fun cancelRequests(ids: Set<String>) {
        ids.forEach { id ->
            jobs.remove(id)?.cancel()
            requestIds.remove(id)
            val previous = mutableState.value.shelves[id] ?: return@forEach
            if (previous.phase == HomeCuratedPhase.LOADING) publish(id, previous.copy(phase = HomeCuratedPhase.IDLE))
        }
    }

    private fun request(id: String, force: Boolean) {
        if (!pageVisible || id in providedIds || id !in enabledIds) return
        val captured = context?.takeIf { it.ready } ?: return
        if (!force && jobs[id]?.isActive == true) return
        val previous = mutableState.value.shelves.getValue(id)
        val age = completedAt[id]?.let { nowMillis() - it }
        if (!force && age != null && age in 0 until 3_600_000L) return
        // Errors are retried deliberately, rather than on every visible-row snapshot.
        if (!force && previous.phase == HomeCuratedPhase.ERROR) return
        jobs.remove(id)?.cancel()
        val token = generation
        val requestId = ++requestSequence
        requestIds[id] = requestId
        publish(id, previous.copy(phase = HomeCuratedPhase.LOADING))
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = permits.withPermit {
                    fetch(id, captured.language, captured.hideUnreleased) { items ->
                        scope.launch {
                            if (current(token, captured, id, requestId) && jobs[id]?.isActive == true &&
                                mutableState.value.shelves[id]?.phase == HomeCuratedPhase.LOADING) {
                                publish(id, HomeCuratedShelfState(HomeCuratedPhase.LOADING, items))
                            }
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (!current(token, captured, id, requestId)) return@launch
                if (result.failed) {
                    publish(id, previous.copy(phase = HomeCuratedPhase.ERROR))
                } else {
                    completedAt[id] = nowMillis()
                    publish(id, HomeCuratedShelfState(
                        if (result.items.isEmpty()) HomeCuratedPhase.EMPTY else HomeCuratedPhase.READY,
                        result.items, result.metadataIncomplete,
                    ))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current(token, captured, id, requestId)) publish(id, previous.copy(phase = HomeCuratedPhase.ERROR))
            }
        }
        jobs[id] = job
        job.start()
    }

    private fun current(token: Long, captured: HomeCuratedContext, id: String, requestId: Long) =
        generation == token && context == captured && requestIds[id] == requestId
    private fun publish(id: String, value: HomeCuratedShelfState) {
        mutableState.update { it.copy(shelves = it.shelves + (id to value)) }
    }
}
