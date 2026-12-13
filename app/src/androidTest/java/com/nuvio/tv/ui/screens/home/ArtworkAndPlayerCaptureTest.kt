package com.nuvio.tv.ui.screens.home

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerScreen
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.currentPlaybackPositionMs
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

// Local material is pushed into the disposable emulator's app-specific files before an opt-in run.
private fun inputFile(name: String): File {
    assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
        InstrumentationRegistry.getArguments().getString("kinnoVisualCapture") == "true")
    return File(instrumentation.targetContext.filesDir, "kinno-visual-inputs-20261203/$name")
        .also { check(it.isFile) { "Missing visual fixture $name" } }
}

private fun saveFrame(name: String, bitmap: Bitmap) {
    val folder = File(instrumentation.targetContext.filesDir, "kinno-visual-output")
    check(folder.isDirectory || folder.mkdirs())
    File(folder, name).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
}

@RunWith(AndroidJUnit4::class)
class ArtworkAndPlayerCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun homeChangesArtworkWhenTheRemoteMovesAcrossCards() {
        val files = listOf("kingdom.jpg", "sintel.jpg", "bunny.jpg").map(::inputFile)
        val titles = listOf("The Last Kingdom", "Sintel", "Big Buck Bunny")
        val synopsis = listOf(
            "A warrior raised by Danes returns to the land of his birth.",
            "A young wanderer searches for the dragon she befriended.",
            "A forest rabbit finds his quiet morning interrupted by three mischievous neighbors.",
        )
        val items = files.mapIndexed { i, file ->
            val art = Uri.fromFile(file).toString()
            MetaPreview(
                id = "capture:$i", type = if (i == 0) ContentType.SERIES else ContentType.MOVIE,
                name = titles[i], posterShape = PosterShape.POSTER,
                // Title two has a failed portrait request. Title three has no portrait URL.
                poster = when (i) {
                    0 -> art
                    1 -> Uri.fromFile(File(file.parentFile, "unavailable-sintel-portrait.jpg")).toString()
                    else -> null
                },
                background = art, logo = null, description = synopsis[i],
                releaseInfo = listOf("2015", "2010", "2008")[i], imdbRating = null,
                genres = listOf(if (i == 0) "Drama" else "Animation"),
            )
        }
        val catalog = CatalogRow("capture", "Cinema", "", "films", "Featured", ContentType.MOVIE,
            items = items, hasMore = false)
        val row = HeroCarouselRow("capture:films", catalog.catalogName, 0, items.map {
            buildCatalogItem(it, catalog, false, 0)
        }.asStable())
        val presentation = ModernHomePresentationState(listOf(row).asStable(), buildCarouselRowLookups(listOf(row)))
        val ui = HomeUiState(catalogRows = listOf(catalog), isLoading = false, layoutPreferencesReady = true,
            modernHeroFullScreenBackdropEnabled = false, modernHomePresentation = presentation)
        val handoff = HomeDetailArtwork()
        val enriching = mutableStateOf<String?>(null)
        val enriched = mutableStateOf<Map<String, MetaPreview>>(emptyMap())
        val failed = mutableStateOf<Set<String>>(emptySet())
        val entry = FocusRequester()
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NuvioTheme {
                CompositionLocalProvider(LocalHomeDetailArtwork provides handoff, LocalContentFocusRequester provides entry) {
                    ModernHomeContent(ui, modernPresentation = presentation, focusState = HomeScreenFocusState(),
                        enrichingItemId = enriching, enrichedPreviews = enriched, failedEnrichmentIds = failed,
                        onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                        onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _, _ -> },
                        onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> })
                }
            }
        }
        fun card(index: Int) = compose.onNode(hasContentDescription(titles[index]) and isFocusable())
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        card(0).performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        for (index in items.indices) {
            if (index > 0) card(index - 1).performKeyInput { pressKey(Key.DirectionRight) }
            card(index).assertIsFocused()
            compose.waitUntil(12_000) {
                handoff.forDetail(items[index].id, items[index].apiType, "") != null
            }
            compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            saveFrame("home-$index.png", compose.onRoot().captureToImage().asAndroidBitmap())
        }
    }
}

@RunWith(AndroidJUnit4::class)
class PlayerBarCaptureTest {
    @Test fun captureControlsOverTheDecodedTrailer() {
        val clip = inputFile("bunny.mp4")
        val context = instrumentation.targetContext
        // No catalog identity, provider, tracker or cloud-progress token is attached to this local clip.
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra("streamUrl", Uri.fromFile(clip).toString())
            putExtra("title", "Big Buck Bunny")
            putExtra("contentType", "movie")
            putExtra("filename", "Big Buck Bunny - Trailer.mp4")
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var player: PlayerViewModel
            scenario.onActivity { activity ->
                player = ViewModelProvider(activity)[PlayerViewModel::class.java]
                activity.setContent {
                    NuvioTheme {
                        PlayerScreen(viewModel = player, onBackPress = { _, _, _, _, _ -> },
                            onPlaybackEnded = { _, _, _, _ -> })
                    }
                }
            }
            fun await(description: String, condition: () -> Boolean) {
                val deadline = SystemClock.elapsedRealtime() + 25_000
                do {
                    var ready = false
                    scenario.onActivity { ready = condition() }
                    if (ready) return
                    SystemClock.sleep(80)
                } while (SystemClock.elapsedRealtime() < deadline)
                error("Timed out waiting for $description")
            }
            await("decoded moving video") {
                player.controller.hasRenderedFirstFrame && player.uiState.value.isPlaying
            }
            scenario.onActivity { player.onEvent(PlayerEvent.OnSeekTo(15_200)) }
            await("trailer frame") { (player.controller.currentPlaybackPositionMs() ?: 0) in 14_800..19_000 }
            // Exercise the same normal remote path as a viewer opening the dock during playback.
            scenario.onActivity { if (player.uiState.value.showControls) player.hideControls() }
            await("hidden controls") { !player.uiState.value.showControls }
            if (!player.uiState.value.showControls) instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            await("playing transport dock") { player.uiState.value.showControls && player.uiState.value.isPlaying }
            val seek = context.getString(R.string.cd_seek_bar)
            val deadline = SystemClock.elapsedRealtime() + 8_000
            fun containsSeek(node: AccessibilityNodeInfo): Boolean {
                if (node.isVisibleToUser && (node.contentDescription?.contains(seek) == true ||
                        node.text?.contains(seek) == true)) return true
                return (0 until node.childCount).any { node.getChild(it)?.let(::containsSeek) == true }
            }
            fun seekVisible() = instrumentation.uiAutomation.rootInActiveWindow?.let(::containsSeek) == true
            while (!seekVisible() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(80)
            assertTrue("Seek control is exposed over the decoded frame", seekVisible())
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)
            saveFrame("player.png", checkNotNull(instrumentation.uiAutomation.takeScreenshot()))
        }
    }
}
