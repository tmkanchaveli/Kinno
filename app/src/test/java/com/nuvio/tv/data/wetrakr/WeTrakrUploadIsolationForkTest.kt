package com.nuvio.tv.data.wetrakr

import com.nuvio.tv.data.local.LibraryPreferences
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.SavedLibraryItem
import com.nuvio.tv.domain.model.WatchedItem
import io.mockk.coEvery
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.fail
import org.junit.Assert.assertEquals
import org.junit.Test

class WeTrakrUploadIsolationForkTest {
    @Test
    fun `history upload excludes saved and watched live channels even with movie ids`() {
        val watched = listOf(
            WatchedItem("tt0000001", "CHANNEL", "Channel with external id", season = 1, episode = 1, watchedAt = 1L),
            WatchedItem("livetv:tt0000002", "movie", "Legacy channel", watchedAt = 1L),
            WatchedItem("tt0000003", "movie", "Film", watchedAt = 1L)
        )
        fun saved(id: String, type: String) = SavedLibraryItem(
            id = id, type = type, name = id, poster = null, posterShape = PosterShape.POSTER, background = null,
            description = null, releaseInfo = null, imdbRating = null, genres = emptyList(), addonBaseUrl = null
        )
        val plan = weTrakrUploadPlan(watched, listOf(saved("tt0000004", "channel"), saved("livetv:tt0000005", "movie"), saved("tt0000006", "movie")), null)
        assertEquals(listOf("tt0000003"), plan.watched.map { it.first.ids.imdb })
        assertEquals(listOf("tt0000006"), plan.library.map { it.ids.imdb })
    }

    @Test
    fun `a prepared upload cannot be sent after switching profile or reconnecting an account`() = runTest {
        val sync = mockk<WeTrakrSyncRepository>()
        val api = mockk<WeTrakrApiClient>()
        coEvery { sync.ensureLoaded() } returns null
        val upload = WeTrakrHistoryUpload(mockk(), mockk(), api, sync)
        val plan = WeTrakrUploadPlan(emptyList(), emptyList(), WeTrakrAuthScope(1, 1))
        for (current in listOf(WeTrakrAuthScope(2, 2), WeTrakrAuthScope(1, 3))) {
            every { sync.currentScope() } returns current
            try {
                upload.send(plan)
                fail("Expected stale upload rejection")
            } catch (_: WeTrakrAccountChangedException) {
            }
        }
        verify { api wasNot Called }
    }

    @Test
    fun `a profile switch while reading local history does not produce an upload plan`() = runTest {
        val sync = mockk<WeTrakrSyncRepository>()
        val api = mockk<WeTrakrApiClient>()
        val watched = mockk<WatchedItemsPreferences>()
        val library = mockk<LibraryPreferences>()
        var scope = WeTrakrAuthScope(1, 1)
        coEvery { sync.ensureLoaded() } returns null
        every { sync.currentScope() } answers { scope }
        every { sync.currentSnapshot() } returns null
        coEvery { watched.getAllItems(1) } coAnswers {
            scope = WeTrakrAuthScope(2, 2)
            emptyList()
        }
        coEvery { library.getAllItems(1) } returns emptyList()
        try {
            WeTrakrHistoryUpload(watched, library, api, sync).plan()
            fail("Expected profile change rejection")
        } catch (_: WeTrakrAccountChangedException) {
        }
        verify { api wasNot Called }
    }
}
