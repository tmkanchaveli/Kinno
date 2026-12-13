package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.tv.domain.model.isPlaceholder

/** A CW payload includes mutable progress and art. Match the episode, including in a shuffle slot. */
private fun ModernPayload.sameArtworkOwner(other: ModernPayload?): Boolean = when {
    this === other -> true
    this is ModernPayload.ContinueWatching && other is ModernPayload.ContinueWatching ->
        item.contentType() == other.item.contentType() && continueWatchingEpisodeKey(item) == continueWatchingEpisodeKey(other.item)
    this is ModernPayload.Catalog && other is ModernPayload.Catalog ->
        focusKey == other.focusKey && itemId == other.itemId && itemType == other.itemType && addonBaseUrl == other.addonBaseUrl
    this is ModernPayload.CollectionFolder && other is ModernPayload.CollectionFolder ->
        collectionId == other.collectionId && folderId == other.folderId
    else -> false
}

/** Only called when the ordered presentation changes. The existing per-row index skips unrelated shelves. */
internal fun ModernCarouselItem.latestIn(presentation: ModernHomePresentationState): ModernCarouselItem {
    for (row in presentation.rows.list) {
        if (key !in presentation.lookups.activeItemKeysByRow[row.key].orEmpty()) continue
        row.items.list.firstOrNull { it.key == key && payload.sameArtworkOwner(it.payload) }?.let { return it }
    }
    return this
}

/** A focus visit presents one finished shot, even if richer title metadata arrives later. */
internal class HomeFocusedArtwork {
    var item by mutableStateOf<ModernCarouselItem?>(null)
        private set
    private var shown by mutableStateOf<Pair<ModernPayload, List<String>>?>(null)

    fun focus(card: ModernCarouselItem) {
        if (item?.key != card.key && shown?.first?.sameArtworkOwner(card.payload) != true) shown = null
        item = card
    }

    fun shown(scene: ModernHeroSceneState) {
        val owner = scene.actionTarget ?: return
        if (item?.payload?.sameArtworkOwner(owner) == false) return
        val sources = scene.stillSources()
        if (sources.isNotEmpty()) shown = owner to sources
    }

    fun retainShot(scene: ModernHeroSceneState): ModernHeroSceneState {
        val sources = shown?.takeIf { it.first.sameArtworkOwner(scene.actionTarget) }?.second ?: return scene
        return scene.copy(heroBackdrop = sources.first(), presentedSources = sources)
    }
}

/** The card image can be a small episode thumbnail. Hero candidates come only from title artwork fields. */
internal fun HeroPreview.sharpArtworkSources(): List<String> =
    listOfNotNull(backdrop, frozenBackdropUrl, originalPoster, poster)
        .filter { it.isNotBlank() && !it.isPlaceholder() }.distinct()

internal fun ModernHeroSceneState.stillSources(): List<String> = presentedSources ?:
    (listOfNotNull(heroBackdrop) + preview?.sharpArtworkSources().orEmpty())
        .filter { it.isNotBlank() && !it.isPlaceholder() }.distinct()

internal val LocalHomeFocusedArtwork = staticCompositionLocalOf<HomeFocusedArtwork?> { null }

/** Follow actual card focus now. Only the settled scene may start a full-size network request or trailer. */
internal fun ModernHeroSceneState.forFocusedArtwork(
    card: ModernCarouselItem?,
    live: ModernHeroSceneState,
    settledKey: String?,
): ModernHeroSceneState {
    if (card == null || (card.key == settledKey && actionTarget == card.payload)) return this
    val preview = if (live.actionTarget == card.payload) live.preview ?: card.heroPreview else card.heroPreview
    val url = preview.sharpArtworkSources().firstOrNull()
    return copy(heroBackdrop = url, preview = preview, actionTarget = card.payload,
        enrichmentActive = false, shouldPlayTrailer = false, trailerFirstFrameRendered = false,
        trailerUrl = null, trailerAudioUrl = null, trailerPlaybackKey = null)
}
