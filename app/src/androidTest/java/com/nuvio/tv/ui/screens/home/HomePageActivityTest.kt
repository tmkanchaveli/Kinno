package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.theme.kinnoBackdropSource
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomePageActivityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun hiddenPageCancelsEffectAndResumesWithoutRecreatingRememberedContent() {
        val active = mutableStateOf(true)
        val tokens = mutableListOf<Any>()
        var starts = 0
        var stops = 0
        compose.setContent {
            CompositionLocalProvider(LocalPrimaryPageActive provides active.value) {
                val token = remember { Any() }
                SideEffect { tokens.add(token) }
                HomePageLaunchedEffect(Unit) {
                    starts++
                    try { awaitCancellation() } finally { stops++ }
                }
            }
        }
        compose.runOnIdle { assertEquals(1, starts); active.value = false }
        compose.runOnIdle { assertEquals(1, stops); assertEquals(1, starts); active.value = true }
        compose.runOnIdle {
            assertEquals(2, starts)
            assertTrue(tokens.all { it === tokens.first() })
        }
    }

    @Test fun delayedFocusJobCannotFireAfterHideAndScopeCanBeUsedOnReturn() {
        val active = mutableStateOf(true)
        val gate = CompletableDeferred<Unit>()
        lateinit var scope: CoroutineScope
        var entered = false
        var focused = 0
        compose.setContent {
            CompositionLocalProvider(LocalPrimaryPageActive provides active.value) {
                scope = rememberHomePageCoroutineScope()
            }
        }
        compose.runOnIdle { scope.launch { entered = true; gate.await(); focused++ } }
        compose.waitUntil { entered }
        compose.runOnIdle { active.value = false }
        compose.runOnIdle { gate.complete(Unit) }
        compose.runOnIdle { assertEquals(0, focused); active.value = true }
        compose.runOnIdle { scope.launch { focused++ } }
        compose.runOnIdle { assertEquals(1, focused) }
    }

    @Test fun exitSnapshotUsesLatestValueOncePerActiveVisitIncludingDispose() {
        val active = mutableStateOf(true)
        val mounted = mutableStateOf(true)
        val selected = mutableStateOf("first")
        val saved = mutableListOf<String>()
        compose.setContent {
            if (mounted.value) CompositionLocalProvider(LocalPrimaryPageActive provides active.value) {
                val current = selected.value
                HomePageOnExitEffect { saved.add(current) }
            }
        }
        compose.runOnIdle { selected.value = "selected" }
        compose.runOnIdle { active.value = false }
        compose.runOnIdle { assertEquals(listOf("selected"), saved); active.value = true }
        compose.runOnIdle { selected.value = "returned" }
        compose.runOnIdle { mounted.value = false }
        compose.runOnIdle { assertEquals(listOf("selected", "returned"), saved) }
    }

    @Test fun hiddenSourceDetachesWithoutChangingLayoutAndReturnsOnce() {
        val active = mutableStateOf(true)
        val haze = HazeState()
        compose.setContent {
            Box(Modifier.size(160.dp, 90.dp).testTag("source")
                .kinnoBackdropSource(haze, 12.dp, enabled = active.value))
        }
        compose.onNodeWithTag("source").assertWidthIsEqualTo(160.dp).assertHeightIsEqualTo(90.dp)
        compose.runOnIdle { assertEquals(1, haze.areas.size); active.value = false }
        compose.runOnIdle { assertTrue(haze.areas.isEmpty()) }
        compose.onNodeWithTag("source").assertHeightIsEqualTo(90.dp)
        compose.runOnIdle { active.value = true }
        compose.runOnIdle { assertEquals(1, haze.areas.size) }
    }
}
