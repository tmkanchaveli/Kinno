@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.home

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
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
import com.nuvio.tv.NavigationTab
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.navigation.RetainedPrimaryHost
import com.nuvio.tv.ui.navigation.LocalPrimaryPreloadInput
import com.nuvio.tv.ui.navigation.PrimaryPreloadInput
import com.nuvio.tv.ui.navigation.observePrimaryPreloadInput
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Full production Home content/row restorers; only navigation destinations and metadata are synthetic. */
@RunWith(AndroidJUnit4::class)
class HomeGenericDetailReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun coldShelfTakesDefaultFocusAndAcceptsFirstRightBeforeBackdropLoads() =
        assertColdShelfEntry(viewerUsedHeader = false)

    @Test fun coldShelfRespectsAHeaderTheViewerAlreadyUsed() =
        assertColdShelfEntry(viewerUsedHeader = true)

    @Test fun focusedPlaceholderBecomesAReadyPosterWithoutASecondFocusGain() {
        val fixture = Fixture()
        val first = fixture.row.items.list.first()
        val placeholder = first.copy(key = "placeholder", payload = (first.payload as ModernPayload.Catalog)
            .copy(itemId = "__placeholder_first", focusKey = "placeholder"))
        val initialRow = fixture.row.copy(items = listOf(placeholder).asStable(), isLoading = true)
        val populated = fixture.presentation
        fixture.showRows(listOf(initialRow))
        fixture.startupPending.value = true
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.runOnIdle { fixture.input.requestInputMode(InputMode.Keyboard) }
        poster(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        poster(0).assertIsFocused()
        compose.runOnIdle { assertTrue(fixture.startupPending.value) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { fixture.presentation = populated }
            compose.mainClock.advanceTimeBy(192)
            compose.runOnIdle { assertFalse("The mounted poster should release loading", fixture.startupPending.value) }
            poster(0).assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeByFrame()
            poster(1).assertIsFocused()
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun shelfInsertedDuringStartupKeepsTheCardTheViewerNavigatedTo() {
        val fixture = Fixture()
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.runOnIdle { fixture.input.requestInputMode(InputMode.Keyboard) }
        poster(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        poster(1).assertIsFocused()
        val fresh = fixture.items.first().copy(id = "fresh", name = "Late-arriving title")
        val first = fixture.row.copy(key = "late-first-row", title = "New shelf", items =
            listOf(buildCatalogItem(fresh, fixture.catalog, false, 0)).asStable())
        compose.runOnIdle {
            fixture.startupPending.value = true
            fixture.showRows(listOf(first, fixture.row))
        }
        compose.waitUntil(5_000) { !fixture.startupPending.value }
        poster(1).assertIsFocused()
    }

    private fun assertColdShelfEntry(viewerUsedHeader: Boolean) {
        val fixture = Fixture(listOf("file:///missing-kinno-startup-backdrop.png"))
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.runOnIdle {
            fixture.input.requestInputMode(InputMode.Keyboard)
            assertTrue(fixture.header.requestFocus())
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        if (viewerUsedHeader) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithTag(HEADER).assertIsFocused()
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { fixture.startupPending.value = true }
            compose.mainClock.advanceTimeBy(192)
            compose.runOnIdle {
                assertFalse("Readiness must not wait on the missing backdrop", fixture.startupPending.value)
                assertEquals(null, fixture.artwork.forDetail("tmdb:301", "movie", ""))
            }
            if (viewerUsedHeader) {
                compose.onNodeWithTag(HEADER).assertIsFocused()
            } else {
                poster(0).assertIsFocused()
                compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
                compose.mainClock.advanceTimeByFrame()
                poster(1).assertIsFocused()
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun shortHorizontalTapWaitsForStableFocusBeforePublishingResidentArt() =
        assertResidentArtworkWaitsForFocus(switchTabs = false)

    @Test fun restoredCatalogRowWaitsForStableFocusBeforeChangingItsArtwork() =
        assertResidentArtworkWaitsForFocus(switchTabs = true)

    @Test fun heldDirectionUsesTheSameDebounceAsAReleasedTap() =
        assertResidentArtworkWaitsForFocus(switchTabs = false, holdKey = true)

    private fun assertResidentArtworkWaitsForFocus(switchTabs: Boolean, holdKey: Boolean = false) {
        val directory = java.io.File(compose.activity.cacheDir, "hero-tap-${System.nanoTime()}").apply { mkdirs() }
        val images = listOf(android.graphics.Color.GREEN, android.graphics.Color.BLUE).mapIndexed { i, color ->
            val file = java.io.File(directory, "$i.png")
            file.outputStream().use { output ->
                val image = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
                try {
                    image.eraseColor(color)
                    image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                } finally { image.recycle() }
            }
            android.net.Uri.fromFile(file).toString()
        }
        val fixture = Fixture(images)
        compose.setContent { FixtureContent(fixture) }
        try {
            compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
            compose.runOnIdle { fixture.input.requestInputMode(InputMode.Keyboard) }
            poster(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            compose.waitUntil(5_000) { HeroBackdropState.currentHeroBackdropUrl == images[0] }
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitUntil(5_000) { HeroBackdropState.currentHeroBackdropUrl == images[1] }
            if (switchTabs) {
                compose.runOnIdle { fixture.nav.navigate(LIVE) { launchSingleTop = true } }
                compose.waitUntil(5_000) { fixture.route == LIVE && fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED }
                compose.runOnIdle { assertTrue(fixture.nav.popBackStack()) }
                compose.waitUntil(5_000) { fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
                poster(1).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
                poster(1).assertIsFocused()
                compose.waitUntil(5_000) {
                    fixture.selectedIndex == 1 && fixture.artwork.forDetail("tmdb:302", "movie", "") != null
                }
                compose.runOnIdle {
                    assertEquals(1, fixture.homeMounts)
                    assertEquals(0, fixture.homeDisposals)
                }
            }
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            fun send(down: Long, action: Int) = compose.activity.dispatchKeyEvent(android.view.KeyEvent(
                down, android.os.SystemClock.uptimeMillis(), action, android.view.KeyEvent.KEYCODE_DPAD_LEFT, 0))
            val down = compose.runOnIdle {
                android.os.SystemClock.uptimeMillis().also {
                    send(it, android.view.KeyEvent.ACTION_DOWN)
                    if (!holdKey) send(it, android.view.KeyEvent.ACTION_UP)
                }
            }
            compose.mainClock.advanceTimeBy(160)
            poster(0).assertIsFocused()
            compose.runOnIdle {
                assertEquals("The new card receives focus immediately", 0, fixture.selectedIndex)
                assertEquals("The previous sharp artwork remains during the debounce", images[1], HeroBackdropState.currentHeroBackdropUrl)
                assertTrue(fixture.artwork.forDetail("tmdb:302", "movie", "") != null)
                assertTrue(fixture.artwork.forDetail("tmdb:301", "movie", "") == null)
            }
            compose.mainClock.advanceTimeBy(80)
            compose.mainClock.autoAdvance = true
            compose.waitUntil(5_000) { HeroBackdropState.currentHeroBackdropUrl == images[0] }
            compose.runOnIdle {
                assertEquals("A publishes after the settled focus has loaded its artwork", images[0], HeroBackdropState.currentHeroBackdropUrl)
                assertTrue(fixture.artwork.forDetail("tmdb:301", "movie", "") != null)
                assertTrue(fixture.artwork.forDetail("tmdb:302", "movie", "") == null)
                if (holdKey) send(down, android.view.KeyEvent.ACTION_UP)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            directory.listFiles()?.forEach { it.delete() }
            directory.delete()
        }
    }

    @Test fun aSlowColdBackdropLeavesTheDarkSurfaceWithoutAnyDetailsOwner() =
        assertGatedColdTap(waitForDark = true)

    @Test fun aReleasedTapStartsTheColdRequestOnlyAfterStableFocus() =
        assertGatedColdTap(waitForDark = false)

    private fun assertGatedColdTap(waitForDark: Boolean) {
        val file = java.io.File.createTempFile("home-previous", ".png", compose.activity.cacheDir)
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val requestReceived = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val cyan = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
        cyan.eraseColor(android.graphics.Color.CYAN)
        val response = java.io.ByteArrayOutputStream().use { out ->
            cyan.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        cyan.recycle()
        val reader = kotlin.concurrent.thread(isDaemon = true) {
            try {
                server.accept().use { socket ->
                    val headers = socket.getInputStream().bufferedReader()
                    while (!headers.readLine().isNullOrEmpty()) Unit
                    requestReceived.countDown()
                    release.await(8, java.util.concurrent.TimeUnit.SECONDS)
                    val output = socket.getOutputStream()
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    output.write(response)
                    output.flush()
                }
            } catch (_: java.net.SocketException) { /* Test cleanup closed the listener. */ }
        }
        try {
            file.outputStream().use { output ->
                val image = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
                image.eraseColor(android.graphics.Color.MAGENTA)
                image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                image.recycle()
            }
            val first = android.net.Uri.fromFile(file).toString()
            val second = "http://127.0.0.1:${server.localPort}/pending.png"
            // A is decoded magenta. B has a genuinely unavailable card thumbnail, so none
            // of B's own artwork may be handed to Details before its gated cyan HTTP reply.
            // Reusing A's thumbnail URL for B would make that image legitimate B artwork.
            val missing = android.net.Uri.fromFile(java.io.File(file.parentFile, file.name + ".missing")).toString()
            val fixture = Fixture(listOf(first, missing))
            compose.setContent { FixtureContent(fixture) }
            compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
            compose.runOnIdle { fixture.input.requestInputMode(InputMode.Keyboard) }
            poster(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            compose.waitUntil(5_000) { fixture.artwork.forDetail("tmdb:301", "movie", "") != null }
            compose.runOnIdle {
                val neighbor = fixture.items[1]
                fixture.enriched.value = mapOf(neighbor.id to neighbor.copy(background = second))
            }
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
            assertEquals("The second title's hero must be uncached and unrequested", 1L, requestReceived.count)
            compose.mainClock.autoAdvance = false
            compose.runOnIdle {
                val at = android.os.SystemClock.uptimeMillis()
                val key = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                compose.activity.dispatchKeyEvent(android.view.KeyEvent(at, at, android.view.KeyEvent.ACTION_DOWN, key, 0))
                compose.activity.dispatchKeyEvent(android.view.KeyEvent(at, at, android.view.KeyEvent.ACTION_UP, key, 0))
            }
            compose.mainClock.advanceTimeBy(160)
            poster(1).assertIsFocused()
            // Hold the Compose clock at 160 ms while giving an erroneously eager Coil request
            // enough wall-clock time to reach the loopback HTTP server.
            assertFalse("No cold hero fetch may start during the debounce",
                requestReceived.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))
            compose.runOnIdle {
                assertEquals(first, HeroBackdropState.currentHeroBackdropUrl)
                assertTrue(fixture.artwork.forDetail("tmdb:302", "movie", "") == null)
            }
            compose.mainClock.advanceTimeBy(80)
            assertTrue("The selected hero should begin loading after its 180 ms debounce",
                requestReceived.await(2, java.util.concurrent.TimeUnit.SECONDS))
            fun heroPixel() = compose.onRoot().captureToImage().toPixelMap().let { pixels ->
                pixels[pixels.width * 3 / 4, pixels.height / 5]
            }
            val previous = heroPixel()
            assertTrue("Magenta A remains visible while B is loading: $previous", previous.red > previous.green + .1f)
            compose.runOnIdle {
                assertEquals(first, HeroBackdropState.currentHeroBackdropUrl)
                assertTrue(fixture.artwork.forDetail("tmdb:301", "movie", "") != null)
                assertTrue(fixture.artwork.forDetail("tmdb:302", "movie", "") == null)
            }
            if (waitForDark) {
                // The unresolved request keeps its last sharp frame for 250 ms, then fades to
                // the ground over 150 ms. Leave frame quantization margin for the final callback.
                compose.mainClock.advanceTimeBy(448)
                val dark = heroPixel()
                assertTrue("The previous magenta art has faded to the dark ground: $dark",
                    dark.red < .16f && dark.green < .16f && dark.blue < .16f)
                compose.runOnIdle {
                    assertTrue("The old title no longer has visible art", fixture.artwork.forDetail("tmdb:301", "movie", "") == null)
                    assertTrue("The wrong image cannot open the new title", fixture.artwork.forDetail("tmdb:302", "movie", "") == null)
                }
            }
            release.countDown()
            compose.mainClock.autoAdvance = true
            compose.waitUntil(5_000) { fixture.artwork.forDetail("tmdb:302", "movie", "") != null }
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
            val current = heroPixel()
            assertTrue("Cyan B is displayed after its response: $current", current.green > current.red + .1f)
            compose.runOnIdle {
                assertEquals(second, HeroBackdropState.currentHeroBackdropUrl)
                assertTrue(fixture.artwork.forDetail("tmdb:301", "movie", "") == null)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            release.countDown()
            server.close()
            reader.join(1_000)
            file.delete()
        }
    }

    @Test fun settledSecondTitleSharingTheFirstBackdropOwnsTheDetailsHandoff() {
        val file = java.io.File.createTempFile("home-shared", ".png", compose.activity.cacheDir)
        try {
            file.outputStream().use { output ->
                val image = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
                image.eraseColor(android.graphics.Color.GREEN)
                image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                image.recycle()
            }
            val shared = android.net.Uri.fromFile(file).toString()
            val fixture = Fixture(listOf(shared, shared))
            compose.setContent { FixtureContent(fixture) }
            compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
            compose.runOnIdle { fixture.input.requestInputMode(InputMode.Keyboard) }
            poster(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            compose.waitUntil(5_000) { fixture.artwork.forDetail("tmdb:301", "movie", "") != null }
            compose.mainClock.advanceTimeBy(400)
            compose.mainClock.autoAdvance = false
            val before = compose.mainClock.currentTime
            compose.runOnIdle {
                val at = android.os.SystemClock.uptimeMillis()
                val key = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                compose.activity.dispatchKeyEvent(android.view.KeyEvent(at, at, android.view.KeyEvent.ACTION_DOWN, key, 0))
                compose.activity.dispatchKeyEvent(android.view.KeyEvent(at, at, android.view.KeyEvent.ACTION_UP, key, 0))
            }
            poster(1).assertIsFocused()
            assertEquals("Input dispatch must not advance the paused animation clock", before, compose.mainClock.currentTime)
            compose.mainClock.advanceTimeBy(160)
            compose.runOnIdle {
                val a = fixture.artwork.forDetail("tmdb:301", "movie", "") != null
                val b = fixture.artwork.forDetail("tmdb:302", "movie", "") != null
                val elapsed = compose.mainClock.currentTime - before
                android.util.Log.i("KinnoArtProbe", "sharedBackdrop inputToSampleMs=$elapsed first=$a second=$b")
                assertTrue("Shared image at +$elapsed ms: first=$a second=$b", a && !b)
            }
            compose.mainClock.advanceTimeBy(80)
            compose.runOnIdle {
                assertEquals(1, fixture.selectedIndex)
                assertEquals(shared, HeroBackdropState.currentHeroBackdropUrl)
                assertTrue("B should carry the same already-visible still into its own Details",
                    fixture.artwork.forDetail("tmdb:302", "movie", "") != null)
                assertTrue(fixture.artwork.forDetail("tmdb:301", "movie", "") == null)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            file.delete()
        }
    }

    @Test fun secondCuratedPosterReturnsOnceThenBackReachesHeaderAndPrimaryTabReturnKeepsIt() {
        val fixture = Fixture()
        compose.setContent { FixtureContent(fixture) }
        compose.waitUntil(5_000) { fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED }
        compose.runOnIdle {
            assertTrue(fixture.input.requestInputMode(InputMode.Keyboard))
            assertTrue(fixture.header.requestFocus())
        }
        poster(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        poster(0).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        poster(1).assertIsFocused()
        compose.waitUntil(5_000) { fixture.selectedIndex == 1 }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitUntil(5_000) {
            fixture.route == DETAIL && fixture.chromeFocused.value && fixture.detailReturn.ready &&
                fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle {
            assertEquals(listOf("tmdb:302"), fixture.openedDetails)
            assertEquals(1, fixture.detailReturn.target!!.itemIndex)
            assertEquals(fixture.row.items.list[1].key, fixture.detailReturn.target!!.itemKey)
            assertEquals(listOf(false, true), fixture.requestTransitions)
            assertEquals(1, fixture.homeMounts)
            assertEquals(0, fixture.homeDisposals)
        }

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        try {
            compose.waitUntil(5_000) {
                fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED &&
                    !fixture.detailReturn.requested
            }
        } catch (failure: Throwable) {
            // Read-only failure evidence: distinguish navigation/lifecycle from focus acknowledgement.
            val focusedNodes = runCatching {
                compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
                    val config = node.config
                    val description = if (config.contains(SemanticsProperties.ContentDescription)) {
                        config[SemanticsProperties.ContentDescription].joinToString()
                    } else "<none>"
                    val tag = if (config.contains(SemanticsProperties.TestTag)) {
                        config[SemanticsProperties.TestTag]
                    } else "<none>"
                    "description=$description, tag=$tag"
                }
            }.getOrElse { listOf("unavailable:${it::class.simpleName}") }
            throw AssertionError(
                "Generic return timeout: route=${fixture.route}, " +
                    "lifecycle=${fixture.homeLifecycle?.currentState}, " +
                    "focused=$focusedNodes, logicalIndex=${fixture.selectedIndex}, " +
                    "lastFocusedId=${fixture.lastFocusedId}, " +
                    "requested=${fixture.detailReturn.requested}, ready=${fixture.detailReturn.ready}, " +
                    "target=${fixture.detailReturn.target}, transitions=${fixture.requestTransitions}, " +
                    "detailBacks=${fixture.detailBacks}, headerBacks=${fixture.headerBacks}",
                failure,
            )
        }
        poster(1).assertIsFocused()
        compose.waitUntil(5_000) { fixture.selectedIndex == 1 && fixture.lastFocusedId == "tmdb:302" }
        compose.runOnIdle {
            assertEquals(1, fixture.detailBacks)
            assertEquals(listOf(false, true, false), fixture.requestTransitions)
            assertEquals(null, fixture.detailReturn.target)
        }

        // Production Home intentionally returns to the first item before yielding Back to chrome.
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { fixture.selectedIndex == 0 }
        poster(0).assertIsFocused()
        compose.runOnIdle { assertEquals(0, fixture.headerBacks) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { fixture.chromeFocused.value }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle { assertEquals(1, fixture.headerBacks) }

        compose.runOnIdle { fixture.nav.navigate(LIVE) { launchSingleTop = true } }
        compose.waitUntil(5_000) {
            fixture.route == LIVE && fixture.homeLifecycle?.currentState == Lifecycle.State.CREATED
        }
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle { assertTrue(fixture.nav.popBackStack()) }
        compose.waitUntil(5_000) {
            fixture.route == HOME && fixture.homeLifecycle?.currentState == Lifecycle.State.RESUMED
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithTag(HEADER).assertIsFocused()
        compose.runOnIdle {
            assertFalse(fixture.detailReturn.ready)
            assertEquals(listOf(false, true, false), fixture.requestTransitions)
            assertEquals(listOf("tmdb:302"), fixture.openedDetails)
            assertEquals(1, fixture.homeMounts)
            assertEquals(0, fixture.homeDisposals)
        }
    }

    private fun poster(index: Int) = compose.onNode(
        hasContentDescription("Synthetic curated poster ${301 + index}") and isFocusable(),
    )

    @Composable
    private fun FixtureContent(fixture: Fixture) {
        val nav = rememberNavController()
        val current by nav.currentBackStackEntryAsState()
        val anchor = current?.let { runCatching { nav.getBackStackEntry(HOME) }.getOrNull() }
        val input = LocalInputModeManager.current
        SideEffect { fixture.nav = nav; fixture.input = input; fixture.route = current?.destination?.route }
        LaunchedEffect(fixture.detailReturn) {
            snapshotFlow { fixture.detailReturn.requested }.collect { fixture.requestTransitions += it }
        }
        NuvioTheme {
            CompositionLocalProvider(
                LocalHomeDetailArtwork provides fixture.artwork,
                LocalSidebarExpanded provides fixture.chromeFocused.value,
                LocalContentFocusRequester provides fixture.contentEntry,
                LocalHomeDetailReturn provides fixture.detailReturn,
                LocalPrimaryPreloadInput provides fixture.preloadInput,
            ) {
                Column(Modifier.fillMaxSize().observePrimaryPreloadInput(fixture.preloadInput)) {
                    NavigationTab("Home", false, {}, Modifier.focusRequester(fixture.header), tag = HEADER,
                        onFocus = { fixture.chromeFocused.value = it })
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        NavHost(nav, startDestination = HOME, modifier = Modifier.fillMaxSize(),
                            enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                            popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
                            composable(HOME) { Box(Modifier.fillMaxSize()) }
                            composable(LIVE) { Box(Modifier.fillMaxSize()) }
                            composable(DETAIL) {
                                BasicText("Synthetic detail")
                                LaunchedEffect(Unit) { withFrameNanos { }; fixture.header.requestFocus() }
                                BackHandler { fixture.detailBacks++; nav.popBackStack() }
                            }
                        }
                        if (anchor != null) RetainedPrimaryHost(anchor, current, setOf(HOME, LIVE)) { route ->
                            if (route == HOME) HomePage(fixture) else BasicText("Synthetic Live TV")
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun HomePage(fixture: Fixture) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        SideEffect { fixture.homeLifecycle = lifecycle }
        DisposableEffect(Unit) { fixture.homeMounts++; onDispose { fixture.homeDisposals++ } }
        // Host fallback is registered first; the real content's index>0 handler must win initially.
        BackHandler(enabled = !fixture.chromeFocused.value) {
            fixture.headerBacks++
            check(fixture.header.requestFocus())
        }
        ModernHomeContent(
            uiState = fixture.uiState,
            modernPresentation = fixture.presentation,
            focusState = HomeScreenFocusState(),
            enrichingItemId = fixture.enriching,
            enrichedPreviews = fixture.enriched,
            failedEnrichmentIds = fixture.failed,
            onNavigateToDetail = { id, _, _ ->
                fixture.detailReturn.arm()
                fixture.openedDetails += id
                fixture.nav.navigate(DETAIL)
            },
            onContinueWatchingClick = {},
            onRequestTrailerPreview = { _, _, _, _ -> },
            onLoadMoreCatalog = { _, _, _, _ -> },
            onRemoveContinueWatching = { _, _, _, _ -> },
            onSaveFocusState = { _, _, _, _, _, _, _, _ -> },
            onItemFocus = { fixture.lastFocusedId = it.id },
            onStartupShelfReady = if (fixture.startupPending.value) {
                { fixture.startupPending.value = false }
            } else null,
            onRowItemFocusedCallback = { key, index, _ ->
                assertEquals(fixture.row.key, key)
                fixture.selectedIndex = index
            },
        )
    }

    private class Fixture(backdrops: List<String> = emptyList()) {
        val artwork = HomeDetailArtwork()
        val startupPending = mutableStateOf(false)
        val preloadInput = PrimaryPreloadInput()
        val items = listOf(301, 302, 303).map { id ->
            MetaPreview("tmdb:$id", ContentType.MOVIE, name = "Synthetic curated poster $id",
                poster = null, posterShape = PosterShape.POSTER, background = backdrops.getOrNull(id-301), logo = null,
                description = null, releaseInfo = "2020", imdbRating = null, genres = emptyList())
        }
        val catalog = CatalogRow("kinno_public_catalogs", "Synthetic", "", "trending_movies",
            "Trending in Movies", ContentType.MOVIE, items = items, hasMore = false)
        val row = HeroCarouselRow("kinno_curated:trending_movies", "Trending in Movies", 0,
            items.map { buildCatalogItem(it, catalog, false, 0) }.asStable())
        var presentation by mutableStateOf(ModernHomePresentationState(listOf(row).asStable(), buildCarouselRowLookups(listOf(row))))
        fun showRows(rows: List<HeroCarouselRow>) {
            presentation = ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
        }
        val uiState = HomeUiState(catalogRows = listOf(catalog), isLoading = false,
            modernHeroFullScreenBackdropEnabled = true.takeIf { backdrops.isNotEmpty() },
            layoutPreferencesReady = true, modernHomePresentation = presentation)
        val enriching = mutableStateOf<String?>(null)
        val enriched = mutableStateOf<Map<String, MetaPreview>>(emptyMap())
        val failed = mutableStateOf<Set<String>>(emptySet())
        val detailReturn = HomeDetailReturnState()
        val requestTransitions = mutableListOf<Boolean>()
        val header = FocusRequester()
        val contentEntry = FocusRequester()
        val chromeFocused = mutableStateOf(false)
        lateinit var nav: NavHostController
        lateinit var input: InputModeManager
        var route: String? = null
        var homeLifecycle: Lifecycle? = null
        var selectedIndex = -1
        var lastFocusedId: String? = null
        val openedDetails = mutableListOf<String>()
        var detailBacks = 0
        var headerBacks = 0
        var homeMounts = 0
        var homeDisposals = 0
    }

    private companion object {
        const val HOME = "home"
        const val LIVE = "live_tv"
        const val DETAIL = "detail"
        const val HEADER = "generic_detail_return_header"
    }
}
