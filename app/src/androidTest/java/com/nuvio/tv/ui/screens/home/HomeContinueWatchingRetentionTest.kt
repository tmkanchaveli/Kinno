package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the actual resource owner, including independent focus-owned handles. */
@RunWith(AndroidJUnit4::class)
class HomeContinueWatchingRetentionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sameScopeOwnsOneHandleAndLeavingPageReleasesIt() {
        val owner = Owner(); val retain = mutableStateOf(true)
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(retain.value, 2)
        } }
        compose.runOnIdle { assertEquals(1, owner.active); retain.value = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, owner.acquired); retain.value = false }
        compose.runOnIdle { assertEquals(0, owner.active); assertEquals(1, owner.released) }
    }

    @Test fun pinnedNearbyShelfStopsReadingViewportUntilReentry() {
        val owner = Owner()
        val row = mutableStateOf<String?>(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val onScreen = mutableStateOf(false)
        var viewportReads = 0
        val visible = object : State<Boolean> {
            override val value: Boolean get() {
                viewportReads++
                return onScreen.value
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalPinnableContainer provides owner) {
                RetainHomeContinueWatchingRow(true, 2, row, visible)
            }
        }
        compose.runOnIdle {
            assertEquals(1, owner.active)
            viewportReads = 0
            row.value = HOME_NETWORK_ROW_KEY
        }
        compose.runOnIdle { row.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { row.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle {
            assertEquals(0, viewportReads)
            assertEquals(1, owner.acquired)
            row.value = "lower_catalog"
        }
        compose.runOnIdle {
            assertEquals(0, owner.active)
            row.value = HOME_NETWORK_ROW_KEY
        }
        compose.runOnIdle {
            assertTrue(viewportReads > 0)
            assertEquals(0, owner.active)
            onScreen.value = true
        }
        compose.runOnIdle { assertEquals(1, owner.active) }
    }

    @Test fun profileChangesReleaseOldOwnershipBeforeReacquiring() {
        val owner = Owner(); val profile = mutableStateOf(2)
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(true, profile.value)
        } }
        compose.runOnIdle { profile.value = 3 }
        compose.runOnIdle { assertEquals(1, owner.active); assertEquals(2, owner.acquired); assertEquals(1, owner.released) }
    }

    @Test fun containerReplacementAndDisposalReleaseEachOwnedHandleExactlyOnce() {
        val first = Owner(); val second = Owner(); val current = mutableStateOf(first); val mounted = mutableStateOf(true)
        compose.setContent { if (mounted.value) CompositionLocalProvider(LocalPinnableContainer provides current.value) {
            RetainHomeContinueWatchingRow(true, 2)
        } }
        compose.runOnIdle { current.value = second }
        compose.runOnIdle { assertEquals(0, first.active); assertEquals(1, first.released); assertEquals(1, second.active); mounted.value = false }
        compose.runOnIdle { assertEquals(0, second.active); assertEquals(1, second.released) }
    }

    @Test fun ownReleaseDoesNotReleaseAnExistingFocusHandle() {
        val owner = Owner(); val focus = owner.pin(); val retain = mutableStateOf(true)
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(retain.value, 2)
        } }
        compose.runOnIdle { assertEquals(2, owner.active); retain.value = false }
        compose.runOnIdle { assertEquals(1, owner.active); focus.release(); assertEquals(0, owner.active) }
    }

    @Test fun lowerShelvesReleaseRetentionWithoutChurningWithinNearbyRails() {
        val owner = Owner(); val active = mutableStateOf<String?>(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val pageActive = mutableStateOf(true)
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(pageActive.value, 2, active)
        } }
        compose.runOnIdle { assertEquals(1, owner.active); active.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.acquired); active.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.acquired); active.value = "lower_catalog" }
        compose.runOnIdle { assertEquals(0, owner.active); assertEquals(1, owner.released); active.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle { assertEquals(0, owner.active); active.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.active); pageActive.value = false }
        compose.runOnIdle { assertEquals(0, owner.active); assertEquals(2, owner.released) }
    }

    @Test fun realLazyItemRemovalReleasesThePinBeforeFrameworkDisposal() {
        lateinit var state: LazyListState
        val show = mutableStateOf(true)
        compose.setContent {
            state = rememberLazyListState()
            LazyColumn(state = state) {
                if (show.value) item(key = "cw") {
                    RetainHomeContinueWatchingRow(true, 2)
                    Box(Modifier.height(100.dp))
                }
                items(10) { Box(Modifier.height(100.dp)) }
            }
        }
        // This exact Foundation version returns early when releasing an already
        // disposed container. Check real cleanup order, beyond the fake owner tests.
        fun pinnedCount(): Int {
            val field = LazyListState::class.java.getDeclaredField("pinnedItems").apply { isAccessible = true }
            return (field.get(state) as Collection<*>).size
        }
        compose.runOnIdle { assertEquals(1, pinnedCount()); show.value = false }
        compose.runOnIdle { assertEquals(0, pinnedCount()); show.value = true }
        compose.runOnIdle { assertEquals(1, pinnedCount()); show.value = false }
        compose.runOnIdle { assertEquals(0, pinnedCount()) }
    }

    @Test fun prefetchedRailEntryWaitsForCwThenRetainsOneHandleUntilLeavingBand() {
        val owner = Owner(); val row = mutableStateOf<String?>("lower")
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(true, 2, row)
        } }
        compose.runOnIdle { row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { assertEquals(0, owner.acquired); row.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle { assertEquals(0, owner.acquired); row.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.active); row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.acquired); row.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.acquired); row.value = "lower" }
        compose.runOnIdle { assertEquals(0, owner.active); assertEquals(1, owner.released); row.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle { assertEquals(0, owner.active); row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { assertEquals(0, owner.active); row.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.active); assertEquals(2, owner.acquired) }
    }

    @Test fun startupVisibleCwArmsWhileNetflixFocusedButPrefetchedOnlyCwDoesNot() {
        val owner = Owner(); val row = mutableStateOf<String?>(HOME_NETWORK_ROW_KEY)
        val visible = mutableStateOf(true)
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(true, 2, row, visible)
        } }
        compose.runOnIdle { assertEquals(1, owner.active); visible.value = false }
        compose.runOnIdle { assertEquals(1, owner.acquired); row.value = HOME_GENRE_ROW_KEY }
        compose.runOnIdle { assertEquals(1, owner.active); row.value = "lower" }
        compose.runOnIdle { assertEquals(0, owner.active); row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { assertEquals(0, owner.active); visible.value = true }
        compose.runOnIdle { assertEquals(1, owner.active); assertEquals(2, owner.acquired) }
    }

    @Test fun pageExitResetsVisitWithoutReleasingAnIndependentFocusHandle() {
        val owner = Owner(); val focus = owner.pin()
        val row = mutableStateOf<String?>(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val active = mutableStateOf(true)
        compose.setContent { CompositionLocalProvider(LocalPinnableContainer provides owner) {
            RetainHomeContinueWatchingRow(active.value, 2, row)
        } }
        compose.runOnIdle { assertEquals(2, owner.active); row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { active.value = false }
        compose.runOnIdle { assertEquals(1, owner.active); assertEquals(1, owner.released); active.value = true }
        compose.runOnIdle { assertEquals(1, owner.active); row.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { assertEquals(2, owner.active); active.value = false }
        compose.runOnIdle { assertEquals(1, owner.active); focus.release(); assertEquals(0, owner.active) }
    }

    @Test fun profileAndContainerReplacementCannotInheritAnArmedRailVisit() {
        val first = Owner(); val second = Owner(); val current = mutableStateOf(first)
        val row = mutableStateOf<String?>(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val profile = mutableStateOf(2); val mounted = mutableStateOf(true)
        compose.setContent { if (mounted.value) CompositionLocalProvider(LocalPinnableContainer provides current.value) {
            RetainHomeContinueWatchingRow(true, profile.value, row)
        } }
        compose.runOnIdle { row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { assertEquals(1, first.active); profile.value = 3 }
        compose.runOnIdle { assertEquals(0, first.active); row.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { assertEquals(1, first.active); row.value = HOME_NETWORK_ROW_KEY }
        compose.runOnIdle { current.value = second }
        compose.runOnIdle { assertEquals(0, first.active); assertEquals(0, second.active); row.value = MODERN_CONTINUE_WATCHING_ROW_KEY }
        compose.runOnIdle { assertEquals(1, second.active); mounted.value = false }
        compose.runOnIdle { assertEquals(0, second.active); assertEquals(1, second.released) }
    }

    @Test fun realLazyColumnDeepUpKeepsAdjacentShelfInsteadOfJumpingToRetainedCw() {
        val active = mutableStateOf<String?>(MODERN_CONTINUE_WATCHING_ROW_KEY)
        val first = FocusRequester()
        lateinit var state: LazyListState
        val keys = listOf(MODERN_CONTINUE_WATCHING_ROW_KEY, HOME_NETWORK_ROW_KEY, HOME_GENRE_ROW_KEY) +
            (3..12).map { "lower_$it" }
        compose.setContent {
            state = rememberLazyListState()
            // One full shelf per viewport keeps CW genuinely offscreen at rail re-entry.
            LazyColumn(state = state, modifier = Modifier.height(100.dp).width(300.dp)) {
                items(keys.size, key = { keys[it] }) { index ->
                    val key = keys[index]
                    if (index == 0) {
                        val cwVisible = remember(state) {
                            derivedStateOf { state.layoutInfo.visibleItemsInfo.any { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY } }
                        }
                        RetainHomeContinueWatchingRow(true, 2, active, cwVisible)
                    }
                    Box(Modifier.fillMaxWidth().height(100.dp).testTag(key)
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) active.value = key }
                        .focusable())
                }
            }
        }
        compose.runOnIdle { first.requestFocus() }
        repeat(9) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            compose.waitForIdle()
        }
        compose.onNodeWithTag("lower_9").assertIsFocused()
        compose.runOnIdle {
            val field = LazyListState::class.java.getDeclaredField("pinnedItems").apply { isAccessible = true }
            val pinned = field.get(state) as Collection<*>
            assertFalse(pinned.any { item -> item!!::class.java.getMethod("getKey").invoke(item) == MODERN_CONTINUE_WATCHING_ROW_KEY })
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("lower_8").assertIsFocused()
        repeat(6) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            compose.waitForIdle()
        }
        compose.onNodeWithTag(HOME_GENRE_ROW_KEY).assertIsFocused()
        fun cwPinned(): Boolean {
            val field = LazyListState::class.java.getDeclaredField("pinnedItems").apply { isAccessible = true }
            return (field.get(state) as Collection<*>).any { item ->
                item!!::class.java.getMethod("getKey").invoke(item) == MODERN_CONTINUE_WATCHING_ROW_KEY
            }
        }
        compose.runOnIdle {
            assertFalse("CW must be offscreen before checking prefetched-only retention",
                state.layoutInfo.visibleItemsInfo.any { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY })
            assertFalse(cwPinned())
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag(HOME_NETWORK_ROW_KEY).assertIsFocused()
        compose.runOnIdle {
            assertFalse("CW must be offscreen before checking prefetched-only retention",
                state.layoutInfo.visibleItemsInfo.any { it.key == MODERN_CONTINUE_WATCHING_ROW_KEY })
            assertFalse(cwPinned())
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag(MODERN_CONTINUE_WATCHING_ROW_KEY).assertIsFocused()
        compose.runOnIdle { assertTrue(cwPinned()) }
        repeat(2) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            compose.waitForIdle()
            compose.runOnIdle { assertTrue(cwPinned()) }
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("lower_3").assertIsFocused()
        compose.runOnIdle { assertFalse(cwPinned()) }
    }

    private class Owner : PinnableContainer {
        var active = 0; var acquired = 0; var released = 0
        override fun pin(): PinnableContainer.PinnedHandle {
            active++; acquired++
            return object : PinnableContainer.PinnedHandle {
                private var closed = false
                override fun release() { check(!closed); closed = true; active--; released++ }
            }
        }
    }
}
