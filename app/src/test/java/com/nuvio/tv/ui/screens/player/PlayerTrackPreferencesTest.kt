package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController.RememberedSubtitleSelection
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController.RememberedTrackSelection
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController.TrackPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTrackPreferencesTest {
    private val english = RememberedSubtitleSelection.Internal(RememberedTrackSelection("en", "English"))
    private val french = RememberedSubtitleSelection.Internal(RememberedTrackSelection("fr", "Français"))
    private val audio = RememberedTrackSelection("de", "Deutsch")
    private val saved = TrackPreference(audio = audio, subtitle = english)

    @Test fun savedSnapshotSurvivesRestoreAndLaterSingleTrackEdits() {
        val prefs = PlayerTrackPreferences()
        prefs.acceptLoad(prefs.revision, saved)
        val first = requireNotNull(prefs.beginRestore("file"))
        assertTrue(prefs.finishRestore(first, saved.copy(audio = null)))
        val pending = requireNotNull(prefs.beginRestore("file"))
        assertNull(pending.preference.audio)
        assertTrue(prefs.finishRestore(pending, null))
        assertNull(prefs.beginRestore("file"))
        assertEquals(saved, prefs.forPersistence)
        prefs.rememberSubtitle("file", french)
        assertEquals(saved.copy(subtitle = french), prefs.forPersistence)
        prefs.rememberAudio(audio.copy(name = "Commentary"))
        assertEquals(french, prefs.forPersistence.subtitle)
    }

    @Test fun handoffRetainsUnappliedPartsAndStopsAtAnotherStream() {
        val prefs = PlayerTrackPreferences()
        prefs.acceptLoad(prefs.revision, saved)
        val handoff = TrackPreference(audio = audio, subtitle = french)
        prefs.captureHandoff("first", InternalPlayerEngine.EXOPLAYER, handoff)
        prefs.beginEngine()
        assertTrue(prefs.handoffFrom("first", InternalPlayerEngine.EXOPLAYER))
        val ticket = requireNotNull(prefs.beginRestore("first"))
        assertEquals(handoff, ticket.preference)
        assertTrue(prefs.finishRestore(ticket, handoff.copy(subtitle = null)))
        assertEquals(audio, prefs.beginRestore("first")?.preference?.audio)
        val other = requireNotNull(prefs.beginRestore("second"))
        assertNull(other.sourceEngine)
        assertEquals(saved, other.preference)
        assertFalse(prefs.handoffFrom("first", InternalPlayerEngine.EXOPLAYER))
    }

    @Test fun explicitOffDefeatsLateStorageTrackAndRendererCallbacks() {
        val prefs = PlayerTrackPreferences()
        val loadRevision = prefs.revision
        prefs.captureHandoff("file", InternalPlayerEngine.MVP_PLAYER, saved)
        val oldRestore = requireNotNull(prefs.beginRestore("file"))
        prefs.rememberSubtitle("file", RememberedSubtitleSelection.Disabled)
        prefs.acceptLoad(loadRevision, saved)
        assertFalse(prefs.finishRestore(oldRestore, saved))
        prefs.observedSubtitle("file", english)
        assertEquals(RememberedSubtitleSelection.Disabled, prefs.subtitleForHandoff("file", english))
        prefs.keepForRebuild("file", english)
        assertEquals(RememberedSubtitleSelection.Disabled, prefs.beginRestore("file")?.preference?.subtitle)
        assertTrue(prefs.refreshEpisodeSubtitles())
        assertTrue(prefs.retainsRestoredSubtitle)
    }

    @Test fun engineFallbackUsesCurrentStreamAndExplicitChoiceWhenItsTracksAreIncomplete() {
        val prefs = PlayerTrackPreferences()
        prefs.rememberSubtitle("file", english)
        prefs.observedSubtitle("file", french)
        assertEquals(french, prefs.subtitleForHandoff("file", null))
        assertEquals(english, prefs.subtitleForHandoff("other", null))
        assertEquals(english, prefs.subtitleForHandoff("file", english))
        prefs.switchSource(newEpisode = true)
        assertNull(prefs.pendingSaved)
        assertFalse(prefs.retainsRestoredSubtitle)
    }

    @Test fun subtitleListFromAnOlderEpisodeOrRequestCannotRestoreAnUnrelatedTrack() {
        val prefs = PlayerTrackPreferences()
        val first = prefs.beginAddonRequest("same-url", "episode-1")
        assertFalse(prefs.acceptsAddonRequest(first, "same-url", "episode-2"))
        assertFalse(prefs.acceptsAddonRequest(first, "other-url", "episode-1"))
        val refresh = prefs.beginAddonRequest("same-url", "episode-1")
        assertFalse(prefs.acceptsAddonRequest(first, "same-url", "episode-1"))
        assertTrue(prefs.acceptsAddonRequest(refresh, "same-url", "episode-1"))
        prefs.switchSource(newEpisode = true)
        assertFalse(prefs.acceptsAddonRequest(refresh, "same-url", "episode-1"))
    }
}
