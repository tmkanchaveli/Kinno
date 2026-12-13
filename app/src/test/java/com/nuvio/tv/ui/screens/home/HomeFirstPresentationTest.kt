package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.Collection
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFirstPresentationTest {
    @Test fun persistedLayoutAppearsImmediatelyThenPreferenceChangesCoalesce() = runTest {
        val source = MutableSharedFlow<String>()
        val received = mutableListOf<String>()
        backgroundScope.launch { source.debounceAfterFirstReady({ true }, { 300L }).toList(received) }
        runCurrent()
        assertTrue(received.isEmpty())
        source.emit("persisted")
        runCurrent()
        assertEquals(listOf("persisted"), received)
        source.emit("changed")
        advanceTimeBy(200)
        source.emit("latest")
        advanceTimeBy(299)
        assertEquals(listOf("persisted"), received)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("persisted", "latest"), received)
    }

    @Test fun firstRealRowBypassesPendingSkeletonAndBothLaterDebounceWindowsStillApply() = runTest {
        val source = MutableSharedFlow<ModernHomePresentationInput>()
        val received = mutableListOf<ModernHomePresentationInput>()
        var catalogLoading = true
        backgroundScope.launch {
            source.debounceAfterFirstReady(ModernHomePresentationInput::hasDisplayableRow) {
                if (catalogLoading) 300L else 80L
            }.toList(received)
        }
        runCurrent()
        val empty = ModernHomePresentationInput(emptyList(), emptyList(), emptyList(), emptyList(),
            useLandscapePosters = false, showCatalogTypeSuffix = true, showFullReleaseDate = false,
            showImdbRatings = false, localeTag = "en")
        val placeholder = HomeRow.PlaceholderCatalog("slot", "slot", "addon", "test", "https://example.test",
            "movies", "Movies", "movie", "Movies")
        val skeleton = empty.copy(homeRows = listOf(placeholder, HomeRow.CollectionRow(Collection("id", "Empty"))))
        val cached = empty.copy(continueWatchingItems = listOf(mockk<ContinueWatchingItem.InProgress>()))
        assertFalse(skeleton.hasDisplayableRow())
        source.emit(skeleton)
        advanceTimeBy(40)
        source.emit(cached)
        runCurrent()
        assertEquals(listOf(cached), received)
        source.emit(cached.copy(showFullReleaseDate = true))
        advanceTimeBy(120)
        val newest = cached.copy(showImdbRatings = true)
        source.emit(newest)
        advanceTimeBy(299)
        assertEquals(listOf(cached), received)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(cached, newest), received)
        catalogLoading = false
        source.emit(empty)
        advanceTimeBy(79)
        assertEquals(2, received.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(cached, newest, empty), received)
    }
}
