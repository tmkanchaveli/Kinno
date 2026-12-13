package com.nuvio.tv.ui.screens.home

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.NavigationTab
import com.nuvio.tv.core.tmdb.TmdbEntityRailPageResult
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Home owner survives; its lazy genre rail is destroyed before Home receives ON_PAUSE. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class HomeGenreRailRecreationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun browseBackRestoresControllerOwnedComedyRequestAfterFullRailRecreation() {
        lateinit var owner: ControlledLifecycleOwner
        lateinit var controller: HomeGenreRailController
        lateinit var scope: CoroutineScope
        lateinit var input: InputModeManager
        val header = FocusRequester()
        val showRail = mutableStateOf(true)
        val chromeOwnsFocus = mutableStateOf(false)
        val activeRow = mutableStateOf(true)
        val consumed = mutableListOf<Long>()
        var disposed = 0
        var browseCalls = 0
        var backCalls = 0
        var requestedWhileAbsent = false
        compose.runOnUiThread {
            owner = ControlledLifecycleOwner().apply { moveTo(Lifecycle.State.RESUMED) }
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            controller = HomeGenreRailController(scope) { _, _, _ ->
                TmdbEntityRailPageResult(emptyList(), hasMore = false)
            }
            controller.configure(HomeGenreContext(1, "en-US", 1L, ready = true, configured = true))
        }
        compose.setContent {
            input = LocalInputModeManager.current
            // This belongs to the visible synthetic Browse destination, not the paused Home owner.
            BackHandler(enabled = !showRail.value) {
                backCalls++
                requestedWhileAbsent = !showRail.value
                controller.requestReturnFocus()
                showRail.value = true
            }
            NuvioTheme {
                Column(Modifier.requiredWidth(960.dp)) {
                    NavigationTab("Home header", false, {}, Modifier.focusRequester(header),
                        tag = "recreation_header", onFocus = { chromeOwnsFocus.value = it })
                    if (showRail.value) {
                        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                            DisposableEffect(Unit) {
                                controller.setVisible(true)
                                onDispose { disposed++; controller.setVisible(false) }
                            }
                            val state by controller.state.collectAsState()
                            val binding = HomeGenreRailBinding(
                                state, controller::setVisible, controller::select, controller::retry,
                                controller::position,
                                { id, position -> controller.rememberPosition(state.profileId, id, position) }, {},
                                focusSelect = controller::focusSelect,
                                viewAll = { selected ->
                                    assertEquals(35, selected.id)
                                    browseCalls++
                                    showRail.value = false
                                    activeRow.value = false
                                    header.requestFocus()
                                },
                                onReturnFocusConsumed = { request ->
                                    consumed += request
                                    controller.consumeReturnFocus(request)
                                },
                            )
                            val row = addHomeGenreRow(ModernHomePresentationState(), state,
                                "Browse by genre", false, false).rows.list.single()
                            HomeNetworkRail(binding.asTabRailBinding(), row, remember { FocusRequester() },
                                isActiveRow = { activeRow.value }, pendingFocus = { false },
                                onPendingFocusCleared = {}, onHeaderFocus = { activeRow.value = true },
                                onItemFocus = { _, _ -> }, onNavigateToDetail = { _, _, _ -> },
                                cardWidth = 110.dp, cardHeight = 165.dp, cornerRadius = 12.dp,
                                landscape = false, showLabels = true, tabs = HOME_GENRE_TABS,
                                title = "Browse by genre", tagPrefix = "genre", activateOnComposition = false,
                                canRestoreFocus = !chromeOwnsFocus.value, browseActionLabel = "Browse Genres")
                        }
                    }
                }
            }
        }
        try {
            compose.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
            compose.onNodeWithTag("genre_tab_35").performTouchInput { click() }
            compose.onNodeWithTag("genre_tab_35").assertIsSelected()
            compose.onNodeWithText("Browse Genres").performTouchInput { click() }
            compose.onNodeWithTag("genre_tabs").assertDoesNotExist()
            compose.onNodeWithTag("recreation_header").assertIsFocused()
            compose.runOnIdle {
                assertEquals(1, disposed)
                assertEquals(1, browseCalls)
                assertEquals("The rail must be destroyed before the lifecycle pause", Lifecycle.State.RESUMED, owner.lifecycle.currentState)
                assertEquals(0L, controller.state.value.returnFocusRequest)
                owner.moveTo(Lifecycle.State.CREATED)
                assertTrue(input.requestInputMode(InputMode.Keyboard))
                owner.moveTo(Lifecycle.State.STARTED)
                compose.activity.onBackPressedDispatcher.onBackPressed()
            }
            compose.onNodeWithTag("genre_tab_35").assertIsSelected().assertIsNotFocused()
            compose.onNodeWithTag("recreation_header").assertIsFocused()
            compose.runOnIdle {
                assertEquals(1, backCalls)
                assertTrue(requestedWhileAbsent)
                assertTrue(chromeOwnsFocus.value)
                assertTrue("The removed row has not regained ownership during STARTED", !activeRow.value)
                assertTrue(controller.state.value.returnFocusRequest > 0L)
                assertTrue("STARTED must not consume the request or steal chrome focus", consumed.isEmpty())
                owner.moveTo(Lifecycle.State.RESUMED)
            }
            compose.waitUntil(5_000) {
                runCatching { compose.onNodeWithTag("genre_tab_35").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Focused] }.getOrDefault(false)
            }
            compose.onNodeWithTag("genre_tab_35").assertIsSelected().assertIsFocused()
            compose.runOnIdle {
                assertEquals(1, consumed.size)
                assertTrue(activeRow.value)
                assertTrue("Only actual focus transfer may release chrome ownership", !chromeOwnsFocus.value)
                assertEquals(0L, controller.state.value.returnFocusRequest)
                assertTrue(header.requestFocus())
            }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithTag("recreation_header").assertIsFocused()
            compose.onNodeWithTag("genre_tab_35").assertIsSelected().assertIsNotFocused()
            compose.runOnIdle { assertEquals("A consumed return request must never steal focus again", 1, consumed.size) }
        } finally {
            compose.runOnUiThread { owner.moveTo(Lifecycle.State.DESTROYED); scope.cancel() }
        }
    }

    private class ControlledLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) { registry.currentState = state }
    }
}
