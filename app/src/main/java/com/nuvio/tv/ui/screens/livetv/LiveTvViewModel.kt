package com.nuvio.tv.ui.screens.livetv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvChannel
import com.nuvio.tv.core.livetv.LiveTvEpgSource
import com.nuvio.tv.core.livetv.LiveTvRepository
import com.nuvio.tv.core.livetv.LiveTvSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class LiveTvPlayback(val channel: LiveTvChannel, val profileId: Int, val storageVersion: Long, val source: LiveTvSource)

@HiltViewModel
class LiveTvViewModel @Inject constructor(private val repository: LiveTvRepository) : ViewModel() {
    val state = repository.state
    private val mutableError = MutableStateFlow<Int?>(null)
    val error = mutableError.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val playbackEvents = Channel<LiveTvPlayback>(Channel.BUFFERED)
    val playback = playbackEvents.receiveAsFlow()
    private var actionJob: Job? = null
    private val actionGeneration = AtomicLong()
    private val actionIsPlayback = AtomicBoolean(false)
    private val playbackLock = Any()
    private var playbackEpoch = 0L

    private fun invalidatePlaybackEvents() = synchronized(playbackLock) {
        playbackEpoch++
        while (playbackEvents.tryReceive().isSuccess) { /* Drop only queued navigation events. */ }
    }

    /** Retained but hidden pages may not prepare or replay a stale player launch. */
    fun cancelPendingPlayback() {
        invalidatePlaybackEvents()
        if (actionIsPlayback.compareAndSet(true, false)) {
            actionGeneration.incrementAndGet()
            actionJob?.cancel()
            actionJob = null
            mutableBusy.value = false
        }
    }

    init {
        viewModelScope.launch {
            state.map { it.profileId to it.storageVersion }.distinctUntilChanged().collect {
                invalidatePlaybackEvents()
                actionIsPlayback.set(false)
                actionGeneration.incrementAndGet()
                actionJob?.cancel()
                mutableBusy.value = false
                mutableError.value = null
            }
        }
    }

    fun refresh() = repository.refresh()
    fun refreshIfStale() = repository.refreshIfStale()
    fun clearError() { mutableError.value = null }
    fun showFileError() { mutableError.value = R.string.livetv_file_failed }
    fun saveSource(source: LiveTvSource, onSaved: () -> Unit) = action(onSuccess = onSaved) { profileId, storageVersion ->
        repository.saveSource(source, profileId, storageVersion)
    }
    fun saveEpg(source: LiveTvEpgSource, onSaved: () -> Unit) = action(onSuccess = onSaved) { profileId, storageVersion ->
        repository.saveEpgSource(source, profileId, storageVersion)
    }
    fun removeSource(id: String) = action { profileId, storageVersion -> repository.removeSource(id, profileId, storageVersion) }
    fun removeEpg(id: String) = action { profileId, storageVersion -> repository.removeEpgSource(id, profileId, storageVersion) }
    fun setSourceEnabled(id: String, enabled: Boolean) = action { profileId, version -> repository.setSourceEnabled(id, enabled, profileId, version) }
    fun setEpgEnabled(id: String, enabled: Boolean) = action { profileId, version -> repository.setEpgEnabled(id, enabled, profileId, version) }
    fun moveSource(id: String, direction: Int, onMoved: () -> Unit) = action(onSuccess = onMoved) { profileId, version -> repository.moveSource(id, direction, profileId, version) }
    fun moveEpg(id: String, direction: Int, onMoved: () -> Unit) = action(onSuccess = onMoved) { profileId, version -> repository.moveEpgSource(id, direction, profileId, version) }
    fun favorite(channel: LiveTvChannel) = action { profileId, storageVersion -> repository.toggleFavorite(channel.id, profileId, storageVersion) }
    fun play(channel: LiveTvChannel) {
        val epoch = synchronized(playbackLock) { playbackEpoch }
        action(R.string.livetv_play_failed, playbackAction = true) { profile, storageVersion ->
            val source = state.value.settings.sources.first { it.id == channel.sourceId }
            val prepared = repository.preparePlayback(channel, profile, storageVersion)
            currentCoroutineContext().ensureActive()
            synchronized(playbackLock) {
                if (epoch == playbackEpoch && repository.isPlaybackCurrent(channel.id, profile, storageVersion, source)) {
                    check(playbackEvents.trySend(LiveTvPlayback(prepared, profile, storageVersion, source)).isSuccess)
                }
            }
        }
    }
    fun isPlaybackCurrent(event: LiveTvPlayback) = repository.isPlaybackCurrent(event.channel.id, event.profileId, event.storageVersion, event.source)

    private fun action(failure: Int = R.string.livetv_save_failed, onSuccess: (() -> Unit)? = null, playbackAction: Boolean = false, operation: suspend (Int, Long) -> Unit) {
        if (mutableBusy.value) return
        val profileId = state.value.profileId
        val storageVersion = state.value.storageVersion
        val token = actionGeneration.incrementAndGet()
        actionIsPlayback.set(playbackAction)
        mutableBusy.value = true
        mutableError.value = null
        actionJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                check(state.value.profileId == profileId && state.value.storageVersion == storageVersion)
                operation(profileId, storageVersion)
                if (onSuccess != null) withContext(Dispatchers.Main) {
                    if (actionGeneration.get() == token && state.value.profileId == profileId &&
                        state.value.storageVersion == storageVersion) onSuccess()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalArgumentException) {
                if (actionGeneration.get() == token) mutableError.value = R.string.livetv_invalid_source
            } catch (_: Exception) {
                if (actionGeneration.get() == token) mutableError.value = failure
            } finally {
                if (actionGeneration.get() == token) {
                    actionIsPlayback.set(false)
                    mutableBusy.value = false
                }
            }
        }
    }
}
