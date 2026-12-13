package com.nuvio.tv.ui.screens.home

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeFocusedContinueMetadataTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun focusedUnairedEpisodeAdoptsFirstSharpBackdropAndKeepsItThroughLaterMetadata() {
        val files = mutableListOf<File>()
        fun artworkFile(color: Int, width: Int, height: Int): String {
            val file = File.createTempFile("home-next-up-", ".png", compose.activity.cacheDir)
            files.add(file)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(color)
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            return Uri.fromFile(file).toString()
        }

        try {
            val initial = NextUpInfo(contentId = "series:fixture", contentType = "series", name = "Coastal Observatory",
                poster = null, backdrop = null, logo = null, videoId = "series:fixture:2:6", season = 2, episode = 6,
                episodeTitle = null, thumbnail = artworkFile(Color.RED, 24, 36), hasAired = false,
                lastWatched = 1L, sortTimestamp = 1L)
            val first = initial.copy(releaseInfo = "2031", backdrop = artworkFile(Color.BLUE, 1920, 1080))
            val later = first.copy(releaseInfo = "2032", backdrop = artworkFile(Color.GREEN, 1920, 1080))
            val info = mutableStateOf(initial)
            val handoff = HomeDetailArtwork()
            val entry = FocusRequester()
            val focus = HomeScreenFocusState()
            val enriching = mutableStateOf<String?>(null)
            val enriched = mutableStateOf<Map<String, MetaPreview>>(emptyMap())
            val failed = mutableStateOf<Set<String>>(emptySet())
            lateinit var input: InputModeManager
            compose.setContent {
                input = LocalInputModeManager.current
                val item = ContinueWatchingItem.NextUp(info.value)
                val ui = remember(item) {
                    val card = buildContinueWatchingItem(item, useLandscapePosters = false, showImdbRatings = true,
                        airsDateTemplate = "Airs %s", upcomingLabel = "Upcoming", context = compose.activity)
                    val rows = listOf(HeroCarouselRow(MODERN_CONTINUE_WATCHING_ROW_KEY, "Continue Watching", -1,
                        listOf(card).asStable()))
                    val presentation = ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
                    HomeUiState(continueWatchingItems = listOf(item), isLoading = false, layoutPreferencesReady = true,
                        modernHeroFullScreenBackdropEnabled = true, modernHomePresentation = presentation)
                }
                NuvioTheme {
                    CompositionLocalProvider(LocalContentFocusRequester provides entry, LocalHomeDetailArtwork provides handoff) {
                        ModernHomeContent(ui, modernPresentation = ui.modernHomePresentation, focusState = focus,
                            enrichingItemId = enriching, enrichedPreviews = enriched, failedEnrichmentIds = failed,
                            onNavigateToDetail = { _, _, _ -> }, onContinueWatchingClick = {},
                            onRequestTrailerPreview = { _, _, _, _ -> }, onLoadMoreCatalog = { _, _, _, _ -> },
                            onRemoveContinueWatching = { _, _, _, _ -> }, onSaveFocusState = { _, _, _, _, _, _, _, _ -> })
                    }
                }
            }
            fun ownedStill() = handoff.forDetail(initial.contentId, initial.contentType, "")
            fun heroPixel(): Int = compose.onRoot().captureToImage().asAndroidBitmap().let {
                it.getPixel(it.width * 4 / 5, it.height / 5)
            }
            fun isBlue(pixel: Int) = Color.blue(pixel) > 120 && Color.blue(pixel) > maxOf(Color.red(pixel), Color.green(pixel)) + 80
            val card = compose.onNode(isFocusable() and
                (hasContentDescription(initial.name, substring = true) or hasText(initial.name)))
            compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
            card.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            card.assertIsFocused()
            compose.mainClock.advanceTimeBy(650)
            compose.runOnIdle { assertNull("The thumbnail cannot open Details as a sharp still", ownedStill()) }
            val empty = heroPixel()
            assertTrue("The red shelf thumbnail must never fill the hero", Color.red(empty) < Color.green(empty) + 35)

            compose.runOnIdle { info.value = first }
            compose.waitUntil(8_000) { ownedStill()?.bitmap != null }
            compose.mainClock.advanceTimeBy(600)
            compose.onNode(hasText("2031", substring = true)).assertIsDisplayed()
            card.assertIsFocused()
            assertTrue("The first full-size blue backdrop should fill the hero", isBlue(heroPixel()))
            val firstStill = compose.runOnIdle {
                assertNull(handoff.forDetail("series:other", "series", ""))
                assertNull(handoff.forDetail(initial.contentId, "movie", ""))
                requireNotNull(ownedStill()?.bitmap).also { assertTrue(it.width > 100 && it.height > 100) }
            }

            compose.runOnIdle { info.value = later }
            compose.onNode(hasText("2032", substring = true)).assertIsDisplayed()
            // Sample through the full debounce and dissolve window with the remote untouched.
            for (sample in 1..8) {
                compose.mainClock.advanceTimeBy(80)
                assertTrue("A second valid enrichment must keep the blue picture (sample $sample)", isBlue(heroPixel()))
            }
            card.assertIsFocused()
            compose.runOnIdle {
                assertSame("The matching Details handoff retains the very same sharp bitmap", firstStill, ownedStill()?.bitmap)
                assertEquals(first.backdrop, HeroBackdropState.currentHeroBackdropUrl)
            }
        } finally {
            files.forEach { it.delete() }
        }
    }
}
