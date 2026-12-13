package com.nuvio.tv.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicLong

/** Synthetic page preparation through the real retained host; no app data, images or providers. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class PrimaryPagePreloadTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstRightMovesHomeFocusBeforeLiveBecomesAvailable() {
        val fixture = launch()
        compose.runOnIdle { assertTrue(fixture.contentEntry.requestFocus()) }
        compose.onNodeWithTag("entry_$HOME").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionRight)
        }
        compose.onNodeWithTag(SECOND_CARD).assertIsFocused()
        val live = fixture.probe(LIVE, 1)
        compose.runOnIdle {
            assertEquals(0, live.mounts)
            fixture.request.value = fixture.newRequest()
        }
        compose.waitUntil(5_000) { live.mounts == 1 }
        compose.onNodeWithTag(SECOND_CARD).assertIsFocused()
        compose.runOnIdle {
            assertEquals(Lifecycle.State.CREATED, live.lifecycle!!.currentState)
            assertEquals(0, live.activeCommits)
            assertEquals(0, live.draws)
        }
        navigate(fixture, LIVE)
        compose.runOnIdle { assertTrue(live.activeCommits > 0) }
    }

    @Test fun completedPreloadStaysHiddenAndFirstActivationAdoptsTheSameCommittedPage() {
        val fixture = launch()
        compose.runOnIdle { fixture.request.value = fixture.newRequest() }
        val prepared = fixture.probe(LIVE, 1)
        compose.waitUntil(5_000) { prepared.mounts == 1 }
        compose.runOnIdle {
            assertEquals(Lifecycle.State.CREATED, prepared.lifecycle!!.currentState)
            assertEquals(0, prepared.measures)
            assertEquals(0, prepared.placements)
            assertEquals(0, prepared.draws)
            assertFalse("An unplaced preloaded child cannot claim focus",
                runCatching { prepared.focus.requestFocus() }.getOrDefault(false))
            prepared.paint.intValue++
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.onAllNodesWithTag("page_$LIVE").assertCountEquals(0)
        compose.onAllNodesWithTag("entry_$LIVE").assertCountEquals(0)
        compose.onNodeWithTag("page_$HOME").captureToImage()
        val token = compose.runOnIdle {
            assertEquals("Even hidden draw invalidation must not draw the prepared page", 0, prepared.draws)
            assertEquals(0, prepared.measures)
            assertEquals(0, prepared.placements)
            checkNotNull(prepared.token)
        }

        navigate(fixture, LIVE)
        compose.onNodeWithTag("page_$LIVE").captureToImage()
        compose.runOnIdle {
            assertEquals(1, prepared.mounts)
            assertEquals(0, prepared.disposals)
            assertSame(token, prepared.token)
            assertTrue(prepared.measures > 0)
            assertTrue(prepared.placements > 0)
            assertTrue(prepared.draws > 0)
            assertEquals(Lifecycle.State.RESUMED, prepared.lifecycle!!.currentState)
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        navigate(fixture, HOME)
        navigate(fixture, LIVE)
        compose.runOnIdle {
            assertEquals(1, prepared.mounts)
            assertEquals(0, prepared.disposals)
            assertSame(token, prepared.token)
        }
    }

    @Test fun canceledProfilePreparationCannotBeAdoptedByTheNextProfile() {
        val fixture = launch()
        compose.runOnIdle { fixture.request.value = fixture.newRequest() }
        val first = fixture.probe(LIVE, 1)
        compose.waitUntil(5_000) { first.mounts == 1 }
        val oldToken = compose.runOnIdle { checkNotNull(first.token) }
        compose.runOnIdle {
            fixture.generation.intValue = 2
            fixture.request.value = null
        }
        compose.waitUntil(5_000) { first.disposals == 1 }
        compose.runOnIdle {
            assertEquals(0, first.measures)
            assertEquals(0, first.placements)
            assertEquals(0, first.draws)
            fixture.request.value = fixture.newRequest()
        }
        val second = fixture.probe(LIVE, 2)
        compose.waitUntil(5_000) { second.mounts == 1 }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.onAllNodesWithTag("entry_$LIVE").assertCountEquals(0)
        navigate(fixture, LIVE)
        compose.onNodeWithTag("page_$LIVE").captureToImage()
        compose.runOnIdle {
            assertEquals(1, first.mounts)
            assertEquals(1, first.disposals)
            assertEquals(0, first.measures)
            assertEquals(0, first.draws)
            assertEquals(1, second.mounts)
            assertEquals(0, second.disposals)
            assertNotSame(oldToken, second.token)
            assertEquals(Lifecycle.State.RESUMED, second.lifecycle!!.currentState)
        }
    }

    @Test fun activationDuringPausedCompositionAdoptsItsExistingRememberedStateOnce() {
        val fixture = launch(pauseDuringPreparation = true)
        val requestStartedAt = compose.runOnIdle {
            fixture.request.value = fixture.newRequest()
            compose.mainClock.currentTime
        }
        val prepared = fixture.probe(LIVE, 1)
        compose.waitUntil(5_000) { prepared.enteredWhileHidden }
        // Idling APIs can advance the virtual coroutine clock to the production expiry. Freeze
        // immediately on entry so this test activates a live partial slot, not an expired attempt.
        compose.mainClock.autoAdvance = false
        val partial = try {
            val snapshot = compose.runOnUiThread {
                val diagnostic = preloadClockDiagnostic(fixture, requestStartedAt)
                assertTrue("Activate before preload expiry: $diagnostic",
                    compose.mainClock.currentTime - requestStartedAt < PRIMARY_PRELOAD_EXPIRY_MILLIS)
                assertFalse("Input must remain nonquiet: $diagnostic", fixture.preloadInput.isQuiet())
                assertEquals("Composition has begun but its side effects must not yet be applied", 0, prepared.mounts)
                assertEquals(diagnostic, 1, prepared.createdTokens.size)
                assertTrue("The input checkpoint must really pause before all child groups compose",
                    prepared.tailCompositions < TAIL_GROUPS)
                assertEquals(0, prepared.measures)
                assertEquals(0, prepared.placements)
                assertEquals(0, prepared.draws)
                prepared.createdTokens.single() to diagnostic
            }
            compose.onNodeWithTag(HEADER).assertIsFocused()
            compose.onAllNodesWithTag("entry_$LIVE").assertCountEquals(0)
            // Visibility, not another quiet slice, adopts it. Do not idle before navigation.
            compose.runOnUiThread {
                assertTrue(fixture.header.requestFocus())
                fixture.nav.navigate(LIVE) {
                    popUpTo(HOME) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
            snapshot
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitUntil(5_000) {
            fixture.route == LIVE && prepared.lifecycle?.currentState == Lifecycle.State.RESUMED
        }
        compose.onNodeWithTag("page_$LIVE").captureToImage()
        compose.runOnIdle {
            assertEquals("Activation snapshot: ${partial.second}; after: ${preloadClockDiagnostic(fixture, requestStartedAt)}",
                1, prepared.createdTokens.size)
            assertSame(partial.first, prepared.token)
            assertEquals(1, prepared.mounts)
            assertEquals(0, prepared.disposals)
            assertEquals(TAIL_GROUPS, prepared.tailCompositions)
            assertTrue(prepared.measures > 0)
            assertTrue(prepared.draws > 0)
            assertEquals(Lifecycle.State.RESUMED, prepared.lifecycle!!.currentState)
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
    }

    @Test fun profileChangeAndActivationInTheSameFrameNeverAdoptTheOldPartialSlot() {
        val fixture = launch(pauseDuringPreparation = true)
        val requestStartedAt = compose.runOnIdle {
            fixture.request.value = fixture.newRequest()
            compose.mainClock.currentTime
        }
        val stale = fixture.probe(LIVE, 1)
        compose.waitUntil(5_000) { stale.enteredWhileHidden }
        compose.mainClock.autoAdvance = false
        val staleToken = try {
            compose.runOnUiThread {
                val diagnostic = preloadClockDiagnostic(fixture, requestStartedAt)
                assertTrue("Invalidate a live partial slot before expiry: $diagnostic",
                    compose.mainClock.currentTime - requestStartedAt < PRIMARY_PRELOAD_EXPIRY_MILLIS)
                assertFalse("Input must remain nonquiet: $diagnostic", fixture.preloadInput.isQuiet())
                assertEquals(0, stale.mounts)
                assertEquals(diagnostic, 1, stale.createdTokens.size)
                assertTrue(stale.tailCompositions < TAIL_GROUPS)
                val token = stale.createdTokens.single()
                // One UI event: no cleanup coroutine between invalidation and activation.
                fixture.generation.intValue = 2
                fixture.request.value = fixture.newRequest()
                fixture.nav.navigate(LIVE) {
                    popUpTo(HOME) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
                token
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val current = fixture.probe(LIVE, 2)
        compose.waitUntil(5_000) {
            fixture.route == LIVE && current.lifecycle?.currentState == Lifecycle.State.RESUMED
        }
        compose.onNodeWithTag("page_$LIVE").captureToImage()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle {
            assertEquals("Stale paused content must never commit side effects", 0, stale.mounts)
            assertEquals(0, stale.disposals)
            assertEquals(0, stale.measures)
            assertEquals(0, stale.placements)
            assertEquals(0, stale.draws)
            assertEquals(0, stale.clicks)
            assertEquals(1, current.createdTokens.size)
            assertNotSame(staleToken, current.token)
            assertEquals(1, current.mounts)
            assertEquals(0, current.disposals)
            assertEquals(TAIL_GROUPS, current.tailCompositions)
            assertTrue(current.measures > 0)
            assertTrue(current.draws > 0)
        }
    }

    private fun preloadClockDiagnostic(fixture: Fixture, requestStartedAt: Long): String =
        "mainClock=${compose.mainClock.currentTime}ms, elapsed=${compose.mainClock.currentTime - requestStartedAt}ms, " +
            "fakeInputClock=${fixture.preloadClock.get()}ms, quiet=${fixture.preloadInput.isQuiet()}"

    private fun launch(pauseDuringPreparation: Boolean = false): Fixture {
        val fixture = Fixture(pauseDuringPreparation)
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) {
            fixture.route == HOME && fixture.probe(HOME, 1).lifecycle?.currentState == Lifecycle.State.RESUMED
        }
        compose.runOnIdle {
            assertTrue(fixture.input.requestInputMode(InputMode.Keyboard))
            assertTrue(fixture.header.requestFocus())
            fixture.preloadClock.addAndGet(PRIMARY_PRELOAD_QUIET_MILLIS + 1)
        }
        return fixture
    }

    private fun navigate(fixture: Fixture, route: String) {
        compose.runOnIdle {
            assertTrue(fixture.header.requestFocus())
            fixture.nav.navigate(route) {
                popUpTo(HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        compose.waitUntil(5_000) {
            fixture.route == route &&
                fixture.probe(route, fixture.generation.intValue).lifecycle?.currentState == Lifecycle.State.RESUMED
        }
        compose.waitForIdle()
    }

    @Composable
    private fun FixtureContent(fixture: Fixture) {
        val nav = rememberNavController()
        val current by nav.currentBackStackEntryAsState()
        val anchor = current?.let { runCatching { nav.getBackStackEntry(HOME) }.getOrNull() }
        val input = LocalInputModeManager.current
        val chromeFocused = remember { mutableStateOf(false) }
        SideEffect { fixture.nav = nav; fixture.input = input; fixture.route = current?.destination?.route }
        CompositionLocalProvider(LocalSidebarExpanded provides chromeFocused.value,
            LocalContentFocusRequester provides fixture.contentEntry,
            LocalPrimaryPreloadInput provides fixture.preloadInput) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(48.dp).testTag(HEADER)
                    .focusRequester(fixture.header).onFocusChanged { chromeFocused.value = it.isFocused }
                    .clickable {}) { BasicText("Header") }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    NavHost(nav, startDestination = HOME, modifier = Modifier.fillMaxSize(),
                        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                        popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
                        listOf(HOME, LIVE).forEach { route -> composable(route) { Box(Modifier.fillMaxSize()) } }
                    }
                    if (anchor != null) RetainedPrimaryHost(anchor, current, setOf(HOME, LIVE),
                        preloadRoute = LIVE, preloadRequest = fixture.request.value) { route ->
                        ProbePage(fixture, route)
                    }
                }
            }
        }
    }

    @Composable
    private fun ProbePage(fixture: Fixture, route: String) {
        val generation = fixture.generation.intValue
        val probe = fixture.probe(route, generation)
        // Plain test counters observe composition work separately from committed side effects.
        val token = remember { Any().also { probe.createdTokens += it } }
        if (route == LIVE && fixture.pauseDuringPreparation && !LocalPrimaryPageActive.current) {
            remember {
                fixture.preloadInput.record()
                probe.enteredWhileHidden = true
                Unit
            }
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val entry = LocalContentFocusRequester.current
        val active = LocalPrimaryPageActive.current
        SideEffect {
            probe.token = token
            probe.lifecycle = lifecycle
            if (active) probe.activeCommits++
        }
        DisposableEffect(probe) { probe.mounts++; onDispose { probe.disposals++ } }
        Box(Modifier.fillMaxSize().testTag("page_$route")
            .layout { measurable, constraints ->
                probe.measures++
                val child = measurable.measure(constraints)
                layout(child.width, child.height) { probe.placements++; child.placeRelative(0, 0) }
            }.drawBehind {
                probe.draws++
                drawRect(if (probe.paint.intValue % 2 == 0) Color.DarkGray else Color.Blue)
            }) {
            if (route == LIVE && fixture.pauseDuringPreparation) {
                repeat(TAIL_GROUPS) { PreparationTail(probe) }
            }
            Row {
                Box(Modifier.size(180.dp, 48.dp).testTag("entry_$route")
                    .focusRequester(entry).focusRequester(probe.focus).clickable { probe.clicks++ }) {
                    BasicText("$route generation $generation")
                }
                if (route == HOME) {
                    Box(Modifier.size(180.dp, 48.dp).testTag(SECOND_CARD).clickable {}) {
                        BasicText("Second movie")
                    }
                }
            }
        }
    }

    @Composable
    private fun PreparationTail(probe: Probe) {
        remember { probe.tailCompositions++; Unit }
        BasicText("", Modifier.size(1.dp))
    }

    private class Fixture(val pauseDuringPreparation: Boolean) {
        val generation = mutableIntStateOf(1)
        val request = mutableStateOf<PrimaryPagePreloadRequest?>(null)
        val header = FocusRequester()
        val contentEntry = FocusRequester()
        val preloadClock = AtomicLong(0)
        val preloadInput = PrimaryPreloadInput { preloadClock.get() }
        val probes = mutableMapOf<Pair<String, Int>, Probe>()
        lateinit var nav: NavHostController
        lateinit var input: InputModeManager
        var route: String? = null
        fun probe(route: String, generation: Int) = probes.getOrPut(route to generation) { Probe() }
        fun newRequest(): PrimaryPagePreloadRequest {
            val expected = generation.intValue
            return PrimaryPagePreloadRequest(LIVE, expected) { generation.intValue == expected }
        }
    }

    private class Probe {
        val focus = FocusRequester()
        val paint = mutableIntStateOf(0)
        var token: Any? = null
        var lifecycle: Lifecycle? = null
        var mounts = 0
        var activeCommits = 0
        var disposals = 0
        var measures = 0
        var placements = 0
        var draws = 0
        var clicks = 0
        val createdTokens = mutableListOf<Any>()
        var enteredWhileHidden = false
        var tailCompositions = 0
    }

    private companion object {
        const val HOME = "home"
        const val LIVE = "live_tv"
        const val HEADER = "preload_header"
        const val SECOND_CARD = "home_second_card"
        const val TAIL_GROUPS = 12
    }
}
