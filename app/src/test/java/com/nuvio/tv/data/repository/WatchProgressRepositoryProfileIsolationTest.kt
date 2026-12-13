package com.nuvio.tv.data.repository

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchProgressSyncService
import com.nuvio.tv.core.sync.WatchStateMutationStore
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.TrackingHistoryWriterRegistry
import com.nuvio.tv.core.tracking.TrackingProgressProviderRegistry
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchProgressRepositoryProfileIsolationTest {
    @Test
    fun `late Home enrichment batch writes only to its originating profile`() = runTest {
        val harness = harness(activeProfileId = 2)
        val progress = listOf(progress("item", position = 2_000L, duration = 10_000L))

        harness.repository.saveProgressBatch(progress, profileId = 1, syncRemote = false)

        coVerify(exactly = 1) { harness.progressPreferences.saveProgressBatch(progress, profileId = 1) }
        coVerify(exactly = 0) { harness.progressPreferences.saveProgressBatch(any(), profileId = 2) }
        coVerify(exactly = 0) { harness.mutationStore.queueProgressUpserts(any(), any()) }
    }

    @Test
    fun `explicit save writes and queues only its playback profile`() = runTest {
        val harness = harness(activeProfileId = 2)
        val progress = progress("item", position = 2_000L, duration = 10_000L)

        harness.repository.saveProgress(progress, profileId = 1, syncRemote = true)

        coVerify(exactly = 1) {
            harness.mutationStore.queueProgressUpserts(mapOf("item" to progress), 1)
        }
        coVerify(exactly = 1) {
            harness.progressPreferences.saveProgress(progress, profileId = 1)
        }
        coVerify(exactly = 0) {
            harness.progressPreferences.saveProgress(progress, profileId = 2)
        }
    }

    @Test
    fun `completion queues progress and watched mutations for one profile`() = runTest {
        val harness = harness(activeProfileId = 2)
        val progress = progress("item", position = 2_000L, duration = 10_000L)

        harness.repository.markAsCompleted(
            progress = progress,
            profileId = 1,
            broadcastTrackingHistory = false
        )

        coVerify(exactly = 1) {
            harness.mutationStore.queueProgressUpserts(
                match { entries ->
                    entries.keys == setOf("item") &&
                        entries.getValue("item").position == 10_000L &&
                        entries.getValue("item").duration == 10_000L
                },
                1
            )
        }
        coVerify(exactly = 1) {
            harness.mutationStore.queueWatchedUpserts(
                match { items -> items.single().contentId == "item" },
                1
            )
        }
        coVerify(exactly = 1) {
            harness.watchedPreferences.markAsWatched(
                match { it.contentId == "item" },
                profileId = 1
            )
        }
    }

    @Test
    fun `profile switch during delete key lookup cannot redirect local deletion`() = runTest {
        val harness = harness(activeProfileId = 1)
        val progress = progress("item", position = 2_000L, duration = 10_000L)
        coEvery { harness.progressPreferences.getAllRawEntries(1) } coAnswers {
            harness.activeProfile.value = 2
            mapOf("item" to progress)
        }

        harness.repository.removeProgress("item")

        coVerify(exactly = 1) {
            harness.mutationStore.queueProgressDeletes(listOf("item"), 1)
        }
        coVerify(exactly = 1) {
            harness.progressPreferences.removeProgress("item", null, null, 1)
        }
        coVerify(exactly = 0) {
            harness.progressPreferences.removeProgress("item", null, null, 2)
        }
    }

    @Test
    fun `series batch completion and removal use their selected profile after switching`() = runTest {
        val harness = harness(activeProfileId = 2)
        val episode = progress("series", 1, 1).copy(contentType = "series", videoId = "series:1:2", season = 1, episode = 2)
        coEvery { harness.progressPreferences.getAllRawEntries(1) } returns emptyMap()
        harness.repository.markAsCompletedBatch(listOf(episode), 1)
        harness.repository.removeFromHistoryBatch("series", null, listOf(Triple(1, 2, episode.videoId)), 1)
        coVerify { harness.progressPreferences.saveProgressBatch(match { it.single().contentId == "series" }, 1) }
        coVerify { harness.progressPreferences.removeProgressBatch("series", listOf(1 to 2), 1) }
        coVerify(exactly = 0) { harness.progressPreferences.saveProgressBatch(any(), 2) }
        coVerify(exactly = 0) { harness.progressPreferences.removeProgressBatch(any(), any(), 2) }
    }

    @Test
    fun `optimistic watched toggle only applies to the profile that made it`() = runTest {
        val harness = harness(activeProfileId = 1)
        every { harness.progressPreferences.observeAllProgress(any()) } returns flowOf(emptyList())
        every { harness.watchedPreferences.observeAllItems(any()) } returns flowOf(emptyList())

        harness.repository.applyOptimisticWatchedMovie(setOf("tt0000001"), add = true)
        assertEquals(setOf("tt0000001"), harness.repository.observeWatchedMovieIds().first())

        harness.activeProfile.value = 2
        assertEquals(emptySet<String>(), harness.repository.observeWatchedMovieIds().first())

        harness.activeProfile.value = 1
        assertEquals(setOf("tt0000001"), harness.repository.observeWatchedMovieIds().first())
    }

    @Test
    fun `finishing an old badge operation cannot clear another profile or a newer same-profile operation`() = runTest {
        val harness = harness(activeProfileId = 1)
        every { harness.progressPreferences.observeAllProgress(any()) } returns flowOf(emptyList())
        every { harness.watchedPreferences.observeAllItems(any()) } returns flowOf(emptyList())
        val ids = setOf("tt0000001")
        val first = harness.repository.applyOptimisticWatchedMovie(ids, add = true)
        val newer = harness.repository.applyOptimisticWatchedMovie(ids, add = true)
        harness.activeProfile.value = 2
        val otherProfile = harness.repository.applyOptimisticWatchedMovie(ids, add = true)
        harness.repository.finishOptimisticWatchedMovie(first)
        assertEquals(ids, harness.repository.observeWatchedMovieIds().first())
        harness.activeProfile.value = 1
        assertEquals(ids, harness.repository.observeWatchedMovieIds().first())
        harness.repository.finishOptimisticWatchedMovie(newer)
        assertEquals(emptySet<String>(), harness.repository.observeWatchedMovieIds().first())
        harness.activeProfile.value = 2
        assertEquals(ids, harness.repository.observeWatchedMovieIds().first())
        harness.repository.finishOptimisticWatchedMovie(otherProfile)
        assertEquals(emptySet<String>(), harness.repository.observeWatchedMovieIds().first())
    }

    @Test
    fun `successful poster action yields to later changes in the saved watched state`() = runTest {
        val harness = harness(activeProfileId = 1)
        val items = MutableStateFlow(emptyList<WatchProgress>())
        every { harness.progressPreferences.observeAllProgress(1) } returns items
        every { harness.watchedPreferences.observeAllItems(1) } returns flowOf(emptyList())
        val ids = setOf("fixture", "tmdb:314")
        val action = harness.repository.applyOptimisticWatchedMovie(ids, add = true, canonicalId = "fixture")
        assertEquals(ids, harness.repository.observeWatchedMovieIds().first())
        items.value = listOf(progress("fixture", 10_000L, 10_000L))
        harness.repository.finishOptimisticWatchedMovie(action)
        assertEquals(ids, harness.repository.observeWatchedMovieIds().first())
        items.value = emptyList()
        assertEquals(emptySet<String>(), harness.repository.observeWatchedMovieIds().first())
    }

    @Test
    fun `reconciliation keeps newer remote forward rewind and deletion and only publishes an unchanged anchor`() = runTest {
        val harness = harness(1)
        val repo = io.mockk.spyk(harness.repository)
        val prefs = harness.progressPreferences
        val owner = com.nuvio.tv.data.local.ProfileStorageOwner(1, 3, 5)
        every { harness.auth.currentUserId } returns "fixture"
        every { harness.auth.authState } returns MutableStateFlow(com.nuvio.tv.domain.model.AuthState.FullAccount("fixture", ""))
        every { harness.profiles.storageOwner(1) } returns owner
        coEvery { harness.profiles.isUnconfirmedRemoteSlot(1) } returns false
        coEvery { harness.profiles.withCurrentStorageOwner<Any?>(owner, any()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery { harness.sync.shouldUseSupabaseWatchProgressSync(1) } returns true
        val old = progress("fixture", 99000, 600000)
        val newer = old.copy(lastWatched = old.lastWatched + 50)
        val record = com.nuvio.tv.domain.repository.OfflineResume(old, old.copy(position = 104000, lastWatched = 200), "trial")
        coEvery { prefs.offlineCheckpoints(1) } returns listOf(record)
        for (remote in listOf(newer.copy(position = 151000), newer.copy(position = 31000), null)) {
            coEvery { prefs.getAllRawEntries(1) } returns (remote?.let { mapOf("fixture" to it) } ?: emptyMap())
            coEvery { harness.sync.pullFromRemote(1, exactProgressKey = "fixture") } returns Result.success(remote?.let { listOf("fixture" to it) }.orEmpty())
            repo.resolveOfflineResumes(1)
        }
        coVerify(exactly = 0) { repo.saveProgress(any(), 1, true) }
        // The full snapshot omitted this title at the row cap. The exact read still knows its anchor.
        coEvery { prefs.getAllRawEntries(1) } returns emptyMap()
        coEvery { harness.sync.pullFromRemote(1, exactProgressKey = "fixture") } returns Result.failure(Exception("offline"))
        repo.resolveOfflineResumes(1)
        coVerify(exactly = 3) { prefs.discardOfflineCheckpoint(record, 1) }
        coEvery { harness.sync.pullFromRemote(1, exactProgressKey = "fixture") } returns Result.success(listOf("fixture" to old))
        coEvery { repo.saveProgress(any(), 1, true) } returns Unit
        repo.resolveOfflineResumes(1)
        coVerify(exactly = 1) { repo.saveProgress(record.sample.copy(lastWatched = old.lastWatched), 1, true) }
    }

    private fun harness(activeProfileId: Int): Harness {
        val activeProfile = MutableStateFlow(activeProfileId)
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns activeProfile

        val progressPreferences = mockk<WatchProgressPreferences>(relaxed = true)
        coEvery { progressPreferences.getAllRawEntries(any()) } returns emptyMap()
        val watchedPreferences = mockk<WatchedItemsPreferences>(relaxed = true)
        val mutationStore = mockk<WatchStateMutationStore>(relaxed = true)
        val authManager = mockk<AuthManager>(relaxed = true)
        every { authManager.isAuthenticated } returns false
        val traktSettings = mockk<TraktSettingsDataStore>(relaxed = true)
        every { traktSettings.watchProgressSource } returns MutableStateFlow(WatchProgressSource.NUVIO_SYNC)

        val sync = mockk<WatchProgressSyncService>(relaxed = true)
        val repository = WatchProgressRepositoryImpl(
            watchProgressPreferences = progressPreferences,
            traktSettingsDataStore = traktSettings,
            layoutPreferenceDataStore = mockk<LayoutPreferenceDataStore>(relaxed = true),
            watchProgressSyncService = sync,
            watchedItemsPreferences = watchedPreferences,
            watchedItemsSyncService = mockk<WatchedItemsSyncService>(relaxed = true),
            authManager = authManager,
            metaRepository = mockk<MetaRepository>(relaxed = true),
            tmdbService = mockk<TmdbService>(relaxed = true),
            profileManager = profileManager,
            trackingProgressProviders = TrackingProgressProviderRegistry(emptySet()),
            trackingHistoryWriters = TrackingHistoryWriterRegistry(emptySet()),
            mutationStore = mutationStore,
            serverWatched = mockk(relaxed = true)
        )
        return Harness(
            auth = authManager, profiles = profileManager, sync = sync,
            repository = repository,
            activeProfile = activeProfile,
            progressPreferences = progressPreferences,
            watchedPreferences = watchedPreferences,
            mutationStore = mutationStore
        )
    }

    private fun progress(contentId: String, position: Long, duration: Long) = WatchProgress(
        contentId = contentId,
        contentType = "movie",
        name = contentId,
        poster = null,
        backdrop = null,
        logo = null,
        videoId = contentId,
        season = null,
        episode = null,
        episodeTitle = null,
        position = position,
        duration = duration,
        lastWatched = 100L
    )

    private data class Harness(
        val auth: AuthManager, val profiles: ProfileManager, val sync: WatchProgressSyncService,
        val repository: WatchProgressRepositoryImpl,
        val activeProfile: MutableStateFlow<Int>,
        val progressPreferences: WatchProgressPreferences,
        val watchedPreferences: WatchedItemsPreferences,
        val mutationStore: WatchStateMutationStore
    )
}
