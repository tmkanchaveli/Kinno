package com.nuvio.tv.ui.screens.home

import android.util.Log
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.memory.MemoryCache
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class HomeCarouselRailAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ltrFocusAnchorsAndLeavingTheRailReleasesOffscreenPosters() = checkRail(LayoutDirection.Ltr)
    @Test fun rtlFocusAnchorsAndLeavingTheRailReleasesOffscreenPosters() = checkRail(LayoutDirection.Rtl)

    private fun checkRail(direction: LayoutDirection) {
        val images = List(12) { index ->
            ModernHomePrefetchImage(ModernHomeCardImage("android.resource://android/${android.R.drawable.ic_media_play}",
                80, 60, emptyList(), index))
        }
        val keys = images.map { MemoryCache.Key(it.memoryCacheKey, it.image.cacheKeyExtras) }
        lateinit var cache: MemoryCache
        lateinit var input: InputModeManager
        var inset = 0f
        val outside = FocusRequester()
        compose.setContent {
            val context = LocalContext.current
            cache = checkNotNull(context.imageLoader.memoryCache)
            input = LocalInputModeManager.current
            inset = with(LocalDensity.current) { 12.dp.toPx() }
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Column {
                    val list = rememberLazyListState()
                    HomeCarouselRail(list, 12.dp, images.size, images::get) { rail ->
                        LazyRow(state = list, modifier = Modifier.width(265.dp).testTag("strip").then(rail),
                            contentPadding = homeCarouselPadding(PaddingValues(horizontal = 12.dp))) {
                            items(images.size) { index ->
                                HomeCarouselCard(index) { card, showArtwork ->
                                    Box(card.size(95.dp, 60.dp).testTag("poster$index").focusable()) {
                                        if (showArtwork) AsyncImage(images[index].request(context), null, Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }
                    Box(Modifier.size(50.dp).focusRequester(outside).focusable())
                }
            }
        }
        compose.runOnIdle {
            assertTrue(input.requestInputMode(InputMode.Keyboard))
        }
        val trace = mutableListOf<String>()
        fun record(stage: String): Set<Int> {
            val strip = compose.onNodeWithTag("strip").fetchSemanticsNode().boundsInRoot
            val visible = compose.onAllNodes(SemanticsMatcher("poster") {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("poster") == true
            }).fetchSemanticsNodes().filter {
                val bounds = it.boundsInRoot
                minOf(strip.right, bounds.right) - maxOf(strip.left, bounds.left) > 0.5f && !bounds.isEmpty
            }.map { it.config[SemanticsProperties.TestTag].removePrefix("poster").toInt() }.toSet()
            val cached = keys.indices.filter { cache[keys[it]] != null }
            trace += "$stage visible=$visible cached=$cached"
            Log.i("HomeCarouselRailTest", "$direction ${trace.last()}")
            return visible
        }
        compose.onNodeWithTag("poster0").performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        val forwards = if (direction == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
        val backwards = if (direction == LayoutDirection.Ltr) Key.DirectionLeft else Key.DirectionRight
        try {
            for (index in 1..6) {
                compose.onRoot().performKeyInput { pressKey(forwards) }
                compose.onNodeWithTag("poster$index").assertIsFocused()
                compose.waitUntil(5000) { cache[keys[index]] != null }
                record("focus=$index")
            }
            compose.onRoot().performKeyInput { pressKey(backwards) }
            val strip = compose.onNodeWithTag("strip").fetchSemanticsNode().boundsInRoot
            val card = compose.onNodeWithTag("poster5").assertIsFocused().fetchSemanticsNode().boundsInRoot
            val actualInset = if (direction == LayoutDirection.Ltr) card.left - strip.left else strip.right - card.right
            assertEquals(inset, actualInset, 2f)
            val visible = record("reverse=5")
            assertFalse("Poster 3 must be entirely offscreen: $trace", 3 in visible)
            assertTrue("Poster 4 peeks into the gutter: $trace", 4 in visible)
            compose.runOnIdle {
                assertNull("Far offscreen poster should be evicted", cache[keys[0]])
                assertNotNull("Recently displayed poster should still be warm: $trace", cache[keys[3]])
                assertTrue(outside.requestFocus())
            }
            record("outside")
            compose.runOnIdle {
                assertNull("Leaving the row should release the offscreen poster: $trace", cache[keys[3]])
                // The anchor has a 12 dp inset and there is no gap. Poster 4 still peeks into view.
                assertNotNull("Keep partially visible neighbors", cache[keys[4]])
                assertNotNull("Leaving the row must retain its visible poster", cache[keys[5]])
            }
        } finally {
            compose.runOnIdle { keys.forEach(cache::remove) }
        }
    }

}
