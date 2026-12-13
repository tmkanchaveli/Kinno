package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.data.local.ProfileStorageOwner
import com.nuvio.tv.domain.model.NextToWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetaDetailsSessionStateTest {
    @Test
    fun `next to watch cache normalizes content keys`() {
        val state = MetaDetailsSessionState()
        val nextToWatch = nextToWatch("Resume S1E2")

        state.putNextToWatch(
            owner = ProfileStorageOwner(2, 0, 0),
            progressSource = "trakt",
            contentId = " TT123 ",
            contentType = "Series",
            nextToWatch = nextToWatch
        )

        assertEquals(
            nextToWatch,
            state.getNextToWatch(
                owner = ProfileStorageOwner(2, 0, 0),
                progressSource = "TRAKT",
                contentId = "tt123",
                contentType = "series"
            )
        )
    }

    @Test
    fun `next to watch cache is isolated by profile and source`() {
        val state = MetaDetailsSessionState()

        state.putNextToWatch(
            owner = ProfileStorageOwner(1, 0, 0),
            progressSource = "TRAKT",
            contentId = "tt123",
            contentType = "series",
            nextToWatch = nextToWatch("Play S1E1")
        )

        assertNull(state.getNextToWatch(ProfileStorageOwner(2, 0, 0), "TRAKT", "tt123", "series"))
        assertNull(state.getNextToWatch(ProfileStorageOwner(1, 0, 0), "SIMKL", "tt123", "series"))
    }

    @Test
    fun `a late result from a previous owner cannot overwrite a replacement slot or account`() {
        val state = MetaDetailsSessionState()
        val original = ProfileStorageOwner(1, 0, 0)
        val replacement = original.copy(slotGeneration = 1)
        val otherAccount = original.copy(accountGeneration = 2)
        val old = nextToWatch("Resume S2E7")
        val current = nextToWatch("Play S1E1")

        state.putNextToWatch(original, "LOCAL", "show", "series", old)
        assertNull(state.getNextToWatch(replacement, "LOCAL", "show", "series"))
        assertNull(state.getNextToWatch(otherAccount, "LOCAL", "show", "series"))
        state.putNextToWatch(replacement, "LOCAL", "show", "series", current)
        state.putNextToWatch(original, "LOCAL", "show", "series", old)
        assertEquals(current, state.getNextToWatch(replacement, "LOCAL", "show", "series"))
    }

    private fun nextToWatch(label: String) = NextToWatch(
        watchProgress = null,
        isResume = false,
        nextVideoId = "tt123:1:2",
        nextSeason = 1,
        nextEpisode = 2,
        displayText = label
    )
}
