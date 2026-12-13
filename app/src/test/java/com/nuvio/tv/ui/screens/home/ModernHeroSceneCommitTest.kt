package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.util.StableList
import org.junit.Assert.*
import org.junit.Test

class ModernHeroSceneCommitTest {
    @Test fun `episode thumbnails stay on their shelf when no title backdrop is available`() {
        val preview = scene("episode").preview!!.copy(backdrop = null, poster = "custom-poster",
            originalPoster = "original-poster", frozenBackdropUrl = null, imageUrl = "episode-thumbnail")
        assertEquals(listOf("original-poster", "custom-poster"), preview.sharpArtworkSources())
        assertTrue(preview.copy(originalPoster = null, poster = null).sharpArtworkSources().isEmpty())
    }

    @Test fun `fullscreen video and settings share the theme default and honor explicit overrides`() {
        assertTrue(effectiveFullscreenHeroBackdrop(null, petrol = true))
        assertFalse(effectiveFullscreenHeroBackdrop(null, petrol = false))
        assertFalse(effectiveFullscreenHeroBackdrop(false, petrol = true))
        assertTrue(effectiveFullscreenHeroBackdrop(true, petrol = false))
    }
    @Test fun `slow image keeps the title and action of the visible picture`() {
        val a = scene("a")
        val b = scene("b").copy(trailerFirstFrameRendered = false)
        assertEquals(a, b.captionForArtwork(a))
        assertEquals(b, b.captionForArtwork(b))
        assertEquals(b, b.captionForArtwork(null))
        val nextEpisode = b.copy(heroBackdrop = a.heroBackdrop)
        assertEquals(a, nextEpisode.captionForArtwork(a))
        assertEquals(nextEpisode, nextEpisode.captionForArtwork(nextEpisode))
        val noArt = b.copy(heroBackdrop = null)
        assertEquals(a, noArt.captionForArtwork(a))
        assertEquals(noArt, noArt.captionForArtwork(null))
        val video = b.copy(trailerFirstFrameRendered = true)
        assertEquals(video, video.captionForArtwork(a))
    }

    @Test fun `late trailer callbacks cannot end or hide a newer preview`() {
        val player = HomeTrailerPlayback()
        var catalogEnds = 0
        player.firstFrame("old", "new")
        assertNull(player.renderedKey)
        player.firstFrame("new", "new")
        player.finish("old", "new", "old") { catalogEnds++ }
        player.leave("old")
        assertEquals("new", player.renderedKey)
        assertNull(player.endedCollectionKey)
        assertEquals(0, catalogEnds)
        player.finish("new", "new", "new") { catalogEnds++ }
        assertNull(player.renderedKey)
        assertEquals("new", player.endedCollectionKey)
        // An ordinary catalog trailer can also fail before rendering any frame.
        player.finish("catalog", "catalog", null) { catalogEnds++ }
        assertEquals(1, catalogEnds)
    }

    @Test fun `control focus holds artwork and metadata together and stops retained playback`() {
        val previous = scene("previous")
        val incoming = scene("incoming").copy(fullScreenBackdrop = false, trailerMuted = false)

        val displayed = commitModernHeroScene(incoming, previous, hold = true)

        assertPair(previous, displayed)
        assertStopped(displayed)
        assertFalse(displayed.fullScreenBackdrop)
        assertFalse(displayed.trailerMuted)
    }

    @Test fun `settled provider artwork title and action can display before enrichment completes`() {
        val previous = scene("previous")
        val pending = scene("incoming").copy(enrichmentActive = true)

        val displayed = commitModernHeroScene(pending, previous, hold = false, allowProviderPreview = true)

        assertPair(pending, displayed)
        assertStopped(displayed)
        assertFalse(displayed.enrichmentActive)
        listOf(null, com.nuvio.tv.domain.model.PLACEHOLDER_IMAGE_URL).forEach { missing ->
            val waiting = commitModernHeroScene(pending.copy(heroBackdrop = missing), previous, false, true)
            assertPair(previous, waiting)
        }
        assertPair(previous, commitModernHeroScene(pending, previous, hold = false))
        val ready = pending.copy(enrichmentActive = false)
        assertEquals(ready, commitModernHeroScene(ready, displayed, hold = false))
    }

    @Test fun `rapid pending selections cannot mix a new title with retained artwork`() {
        val previous = scene("previous")
        val pendingA = scene("pending-a").copy(enrichmentActive = true)
        val pendingB = scene("pending-b").copy(enrichmentActive = true)

        val first = commitModernHeroScene(pendingA, previous, hold = true)
        val second = commitModernHeroScene(pendingB, first, hold = true)

        assertPair(previous, first)
        assertPair(previous, second)
        assertStopped(second)
    }

    @Test fun `initial pending selection shows its own raw preview without starting playback`() {
        val incoming = scene("initial").copy(enrichmentActive = true)

        val displayed = commitModernHeroScene(incoming, previous = null, hold = false)

        assertPair(incoming, displayed)
        assertFalse(displayed.enrichmentActive)
        assertStopped(displayed)
    }

    @Test fun `missing incoming preview keeps the previous pair and a ready selection replaces it`() {
        val previous = scene("previous")
        val missing = scene("other-artwork").copy(preview = null)
        val held = commitModernHeroScene(missing, previous, hold = false)
        assertPair(previous, held)
        assertStopped(held)

        val ready = scene("new-poster")
        assertEquals(ready, commitModernHeroScene(ready, held, hold = false))
    }

    private fun assertPair(expected: ModernHeroSceneState, actual: ModernHeroSceneState) {
        assertEquals(expected.preview, actual.preview)
        assertEquals(expected.heroBackdrop, actual.heroBackdrop)
        assertEquals(expected.actionTarget, actual.actionTarget)
    }

    private fun assertStopped(scene: ModernHeroSceneState) {
        assertFalse(scene.shouldPlayTrailer)
        assertFalse(scene.trailerFirstFrameRendered)
        assertNull(scene.trailerUrl)
        assertNull(scene.trailerAudioUrl)
        assertNull(scene.trailerPlaybackKey)
    }

    private fun scene(id: String) = ModernHeroSceneState(
        heroBackdrop = "$id-backdrop",
        preview = HeroPreview(
            title = "$id-title", logo = "$id-logo", description = "$id-description",
            contentTypeText = "Movie", yearText = "2026", imdbText = null,
            genres = StableList(), poster = "$id-poster", backdrop = "$id-backdrop", imageUrl = "$id-image",
        ),
        enrichmentActive = false,
        shouldPlayTrailer = true,
        trailerFirstFrameRendered = true,
        trailerUrl = "$id-trailer",
        trailerAudioUrl = "$id-audio",
        trailerPlaybackKey = "$id-playback",
        trailerMuted = true,
        fullScreenBackdrop = true,
        actionTarget = ModernPayload.Catalog(id, id, "movie", "", id, null, "movie"),
    )
}
