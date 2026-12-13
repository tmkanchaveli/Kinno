package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class PlayerSourceMetadataTest {
    @Test fun renderedSizeRefinesTheSelectedTrackAndSwitchClearsAllFieldsTogether() {
        val selected = SelectedVideoFormat()
        selected.select("HEVC", 1920, 1080, 4_500_000)
        selected.renderedSize(3840, 2160)
        selected.renderedSize(-1, 0)
        assertEquals(SelectedVideoFormat.Snapshot("HEVC", 3840, 2160, 4_500_000), selected.current)
        selected.clear()
        assertEquals(SelectedVideoFormat.Snapshot(), selected.current)
        selected.select("AV1", -1, -1, -1)
        assertEquals(SelectedVideoFormat.Snapshot(codec = "AV1"), selected.current)
    }

    @Test fun slowEpisodeMetadataCannotRenameTheEpisodeThatIsNowPlaying() {
        val current = PlayerUiState(currentVideoId = "e2", currentSeason = 1, currentEpisode = 2,
            currentEpisodeTitle = "Episode 2", description = "Second")
        assertSame(current, current.withEpisodeMetadata("e1", 1, 1, "Old overview", "Old title"))
        val matching = current.withEpisodeMetadata("e2", 1, 2, null, "Localized")
        assertEquals("Localized", matching.currentEpisodeTitle)
        assertEquals("Second", matching.description)
    }
}
