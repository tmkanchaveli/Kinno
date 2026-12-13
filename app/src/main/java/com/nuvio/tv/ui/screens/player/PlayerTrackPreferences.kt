package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController.RememberedSubtitleSelection
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController.RememberedTrackSelection
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController.TrackPreference

/** Main-thread owner of the viewer's choices, deferred track restoration and decoder handoff. */
internal class PlayerTrackPreferences {
    private data class ScopedSubtitle(val stream: String, val selection: RememberedSubtitleSelection)
    private data class Handoff(val stream: String, val engine: InternalPlayerEngine, val preference: TrackPreference)
    internal data class Restore(val revision: Long, val preference: TrackPreference, val sourceEngine: InternalPlayerEngine?)
    internal data class AddonRequest(val sequence: Long, val stream: String, val videoId: String?)

    private var remembered: TrackPreference? = null
    private var loaded: TrackPreference? = null
    var pendingSaved: TrackPreference? = null
        private set
    private var handoff: Handoff? = null
    private var explicit: ScopedSubtitle? = null
    private var effective: ScopedSubtitle? = null
    var revision = 0L
        private set
    @Volatile private var addonRequestSequence = 0L

    private enum class Restored { NONE, DISABLED, ADDON }
    private var restored = Restored.NONE
    var blocksAutoSelection = false
        private set
    var pendingAddon: Subtitle? = null
        private set

    val forPersistence get() = remembered ?: loaded ?: pendingSaved ?: TrackPreference()
    val retainsRestoredSubtitle get() = restored != Restored.NONE

    fun beginAddonRequest(stream: String, videoId: String?) =
        AddonRequest(++addonRequestSequence, stream, videoId)

    fun acceptsAddonRequest(request: AddonRequest, stream: String, videoId: String?) =
        request.sequence == addonRequestSequence && request.stream == stream && request.videoId == videoId

    fun acceptLoad(startRevision: Long, preference: TrackPreference?) {
        if (revision != startRevision || pendingSaved != null) return
        pendingSaved = preference
        loaded = preference
        revision++
    }

    fun rememberAudio(track: RememberedTrackSelection) {
        remembered = forPersistence.copy(audio = track)
        pendingSaved = null
        clearHandoff()
    }

    fun rememberSubtitle(stream: String, subtitle: RememberedSubtitleSelection) {
        remembered = forPersistence.copy(subtitle = subtitle)
        pendingSaved = null
        clearHandoff()
        clearRestoration()
        blocksAutoSelection = true
        explicit = ScopedSubtitle(stream, subtitle)
        effective = explicit
    }

    fun observedSubtitle(stream: String, subtitle: RememberedSubtitleSelection) {
        effective = ScopedSubtitle(stream, subtitle)
    }

    fun subtitleForHandoff(stream: String, captured: RememberedSubtitleSelection?): RememberedSubtitleSelection? {
        val explicitHere = explicit?.takeIf { it.stream == stream }?.selection
        // A decoder may briefly report its old track after the viewer explicitly chose Off.
        if (explicitHere == RememberedSubtitleSelection.Disabled) return explicitHere
        if (captured != null && captured != RememberedSubtitleSelection.Disabled) return captured
        return effective?.takeIf { it.stream == stream }?.selection ?: explicitHere ?: remembered?.subtitle ?: captured
    }

    fun captureHandoff(stream: String, engine: InternalPlayerEngine, preference: TrackPreference?) {
        handoff = preference?.let { Handoff(stream, engine, it) }
        clearRestoration()
        revision++
    }

    fun clearHandoff() {
        handoff = null
        revision++
    }

    fun handoffFrom(stream: String, engine: InternalPlayerEngine) =
        handoff?.let { it.stream == stream && it.engine == engine } == true

    fun beginRestore(stream: String): Restore? {
        val current = handoff
        if (current != null) {
            if (current.stream == stream) return Restore(revision, current.preference, current.engine)
            clearHandoff()
        }
        return pendingSaved?.let { Restore(revision, it, null) }
    }

    fun finishRestore(request: Restore, remaining: TrackPreference?): Boolean {
        if (request.revision != revision) return false
        if (request.sourceEngine == null) pendingSaved = remaining
        else handoff = remaining?.let { handoff?.copy(preference = it) }
        revision++
        return true
    }

    fun keepForRebuild(stream: String, visible: RememberedSubtitleSelection?) {
        if (pendingSaved != null) return
        val selected = explicit?.takeIf { it.stream == stream }?.selection
        val subtitle = if (selected == RememberedSubtitleSelection.Disabled) selected else visible ?: selected
        if (subtitle == null) return
        pendingSaved = TrackPreference(subtitle = subtitle)
        revision++
    }

    fun selectServerSubtitle() {
        blocksAutoSelection = true
        pendingSaved = pendingSaved?.copy(subtitle = null)
        pendingAddon = null
        clearHandoff()
    }

    fun clearServerSubtitle() {
        pendingSaved = remembered ?: pendingSaved
        revision++
    }

    fun switchSource(newEpisode: Boolean) {
        addonRequestSequence++
        if (newEpisode) pendingSaved = null
        clearRestoration()
        clearHandoff()
        explicit = null
        effective = null
    }

    fun beginEngine(): Boolean {
        blocksAutoSelection = false
        explicit = null
        effective = null
        addonRequestSequence++
        return retainsRestoredSubtitle
    }

    fun refreshEpisodeSubtitles(): Boolean {
        val disabled = restored == Restored.DISABLED || remembered?.subtitle == RememberedSubtitleSelection.Disabled
        if (!blocksAutoSelection && !disabled) remembered = remembered?.copy(subtitle = null)
        blocksAutoSelection = false
        clearRestoration()
        if (disabled) restored = Restored.DISABLED
        return disabled
    }

    fun restoredOff() {
        blocksAutoSelection = true
        restored = Restored.DISABLED
        pendingAddon = null
    }

    fun restoredInternal() {
        blocksAutoSelection = true
    }

    fun restoringAddon(subtitle: Subtitle? = null) {
        blocksAutoSelection = true
        restored = Restored.ADDON
        if (subtitle != null) pendingAddon = subtitle
    }

    fun allowAutomaticSubtitle() {
        blocksAutoSelection = false
        clearRestoration()
    }

    private fun clearRestoration() {
        restored = Restored.NONE
        pendingAddon = null
    }
}
