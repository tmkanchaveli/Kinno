package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.domain.model.isPlaceholder

/** Artwork and metadata always belong to one selected poster, including during enrichment. */
internal fun commitModernHeroScene(
    incoming: ModernHeroSceneState,
    previous: ModernHeroSceneState?,
    hold: Boolean,
    allowProviderPreview: Boolean = false,
): ModernHeroSceneState {
    val missingPreview = incoming.preview?.title.isNullOrBlank()
    val pending = hold || incoming.enrichmentActive || missingPreview
    val fallback = previous?.takeIf { !it.preview?.title.isNullOrBlank() }
    // A settled item already carries its own title, action and provider art. Keep playback
    // paused while enrichment runs, but don't make that network lookup block the still.
    val hasProviderPreview = allowProviderPreview && !incoming.heroBackdrop.isNullOrBlank() &&
        !incoming.heroBackdrop.isPlaceholder() && incoming.actionTarget != null
    val holdPair = hold || missingPreview || (incoming.enrichmentActive && !hasProviderPreview)
    val paired = if (holdPair && fallback != null) incoming.copy(
        heroBackdrop = fallback.heroBackdrop,
        preview = fallback.preview,
        actionTarget = fallback.actionTarget,
    ) else incoming
    return if (pending) paired.copy(
        enrichmentActive = false,
        shouldPlayTrailer = false,
        trailerFirstFrameRendered = false,
        trailerUrl = null,
        trailerAudioUrl = null,
        trailerPlaybackKey = null,
    ) else paired
}

/** While a still is loading, the visible picture owns both the hero text and its action. */
internal fun ModernHeroSceneState.captionForArtwork(visible: ModernHeroSceneState?): ModernHeroSceneState =
    if (visible != null && (heroBackdrop != visible.heroBackdrop || actionTarget != visible.actionTarget) &&
        !(shouldPlayTrailer && trailerFirstFrameRendered)) visible else this

internal class HomeTrailerPlayback {
    var renderedKey by mutableStateOf<String?>(null)
        private set
    var endedCollectionKey by mutableStateOf<String?>(null)
        private set

    fun firstFrame(key: String, activeKey: String?) {
        if (key == activeKey) renderedKey = key
    }

    fun leave(key: String) {
        if (key == renderedKey) renderedKey = null
    }

    fun finish(key: String, activeKey: String?, collectionKey: String?, endCatalog: () -> Unit) {
        if (key != activeKey) return
        leave(key)
        if (key == collectionKey) endedCollectionKey = key else endCatalog()
    }
}
