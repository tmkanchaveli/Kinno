@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.detail

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class KinnoDetailPresentationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun returningWithoutInstallingFocusesPlaybackSetup() = verifySetupReturn(installed = false)
    @Test fun returningWithANewSourceFocusesPlay() = verifySetupReturn(installed = true)

    @Test fun secondEpisodeRestoresItsOwnActionWhenSourcesChange() {
        val episodes = (1..3).map { Video("test:1:$it", "Part $it", "2020-01-01", null,
            season = 1, episode = it, overview = null) }
        val action = androidx.compose.runtime.mutableStateOf(DetailPlaybackAction.SETUP)
        var requested: Video? = null
        val up = FocusRequester()
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            val current = action.value
            EpisodesRow(
                episodes = episodes, onEpisodeClick = { requested = it }, playbackAction = { current },
                onToggleEpisodeWatched = {}, upFocusRequester = up,
                restoreEpisodeId = episodes[1].id, restoreFocusToken = 1
            )
        } }
        val selected = compose.onNodeWithTag("episode_card_1_2")
        selected.assertIsFocused()
        compose.onNodeWithTag("episode_action_1_2", useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals("Set up playback")
        compose.onNodeWithTag("episode_play_cue_1_2", useUnmergedTree = true).assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(episodes[1], requested)
            action.value = DetailPlaybackAction.PLAY
        }
        selected.assertIsFocused()
        compose.onNodeWithTag("episode_action_1_2", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("episode_play_cue_1_2", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun longProductionCreditsStayBelowTheSynopsisAndAboveTheActions() {
        compose.setContent { NuvioTheme {
            HeroContentSection(
                meta = meta(ContentType.MOVIE).copy(country = "United Kingdom, Canada, Belgium, Norway, Germany, Italy"),
                nextEpisode = null, nextToWatch = null, onPlayClick = {}, isInLibrary = false,
                onToggleLibrary = {}, onLibraryLongPress = {}, isMovieWatched = false,
                isMovieWatchedPending = false, onToggleMovieWatched = {}
            )
        } }
        val story = compose.onNodeWithTag("detail_synopsis").getUnclippedBoundsInRoot()
        val credits = compose.onNodeWithTag("detail_credits")
            .assertTextContains("United Kingdom", substring = true).getUnclippedBoundsInRoot()
        val action = compose.onNodeWithContentDescription("Add to library").getUnclippedBoundsInRoot()
        assertTrue(story.bottom <= credits.top && credits.bottom <= action.top)
    }

    private fun verifySetupReturn(installed: Boolean) {
        val ready = androidx.compose.runtime.mutableStateOf(false)
        val playFocus = FocusRequester()
        val otherFocus = FocusRequester()
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            Row {
                PlayButton("Other", onClick = {}, focusRequester = otherFocus, modifier = Modifier.testTag("other"))
                PlayButton(
                    text = if (installed) "Play" else "Set up playback",
                    setupAction = !installed, enabled = ready.value, onClick = {},
                    focusRequester = playFocus.takeIf { ready.value }, restoreFocusToken = 1,
                    modifier = Modifier.testTag("primary")
                )
            }
        } }
        compose.runOnIdle { otherFocus.requestFocus() }
        compose.onNodeWithTag("other").assertIsFocused()
        // The owner has already issued the navigation return while availability is still loading.
        compose.runOnIdle { ready.value = true }
        compose.onNodeWithTag("primary").assertIsFocused()
    }

    @Test fun titleInkChangesOnlyForDarkTransparentWordmarks() {
        val bitmap = android.graphics.Bitmap.createBitmap(96, 32, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.TRANSPARENT)
            val canvas = android.graphics.Canvas(bitmap)
            val paint = android.graphics.Paint().apply { color = Color.rgb(165, 10, 25) }
            canvas.drawRect(8f, 5f, 88f, 27f, paint)
            assertTrue(com.nuvio.tv.ui.components.needsReadableTitleInk(bitmap))
            paint.color = Color.rgb(255, 218, 95)
            canvas.drawRect(8f, 5f, 88f, 27f, paint)
            assertFalse(com.nuvio.tv.ui.components.needsReadableTitleInk(bitmap))
            bitmap.eraseColor(Color.BLACK)
            assertFalse(com.nuvio.tv.ui.components.needsReadableTitleInk(bitmap))
        } finally {
            bitmap.recycle()
        }
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun largeTextEpisodeMenuStartsOnPlayAndOffersSourceNext() {
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val play = ctx.getString(com.nuvio.tv.R.string.episodes_play)
        val chooseSource = ctx.getString(com.nuvio.tv.R.string.kinno_choose_source)
        val episode = Video("episode", "Test episode", null, null, season = 2, episode = 4, overview = null)
        compose.setContent {
            NuvioTheme {
                val original = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(original.density, 1.5f)) {
                    EpisodeOptionsOverlay(episode, isWatched = false, isPending = false, hasPreviousEpisodes = true,
                        hasProgress = true, onDismiss = {}, onPlay = {}, onToggleWatched = {}, showPlayManually = true)
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(play) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(play).performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText(chooseSource).assertIsFocused().assertIsDisplayed()
    }

    @Test fun loadingUsesNeutralSurfaceWithNoRetainedTitleOrArtwork() {
        compose.setContent { NuvioTheme { KinnoDetailLoadingSurface() } }
        val bitmap = compose.onNodeWithTag("detail_loading").captureToImage().asAndroidBitmap()
        assertEquals(Color.rgb(11, 15, 20), bitmap.getPixel(bitmap.width - 2, bitmap.height - 2))
        compose.onAllNodes(hasAnyAncestor(hasTestTag("detail_loading")) and hasContentDescription("old show"))
            .assertCountEquals(0)
    }

    @Test fun normalMovieHeroLeavesRoomForFollowingContent() = heroFits(1f, ContentType.MOVIE)

    @Test fun onlyTheMatchingCatalogTitleCanPaintTheFirstDetailFrame() {
        val source = com.nuvio.tv.ui.screens.home.HomeDetailArtwork()
        val title = com.nuvio.tv.ui.screens.home.ModernPayload.Catalog("row-key", "movie-a", "movie",
            "provider-a", "Movie A", null, "movie")
        val color = androidx.compose.ui.graphics.Color.Green
        val picture = androidx.compose.ui.graphics.painter.ColorPainter(color)
        source.shown(title, com.nuvio.tv.ui.screens.home.HomeDetailStill(picture, null))
        assertNull(source.forDetail("movie-b", "movie", "provider-a"))
        assertNull(source.forDetail("movie-a", "series", "provider-a"))
        assertNull(source.forDetail("movie-a", "movie", "provider-b"))
        val seed = source.forDetail("movie-a", "movie", "provider-a")
        assertSame(picture, seed?.painter)
        compose.setContent { NuvioTheme { KinnoDetailLoadingSurface(seed) } }
        val frame = compose.onNodeWithTag("detail_loading").captureToImage().asAndroidBitmap()
        val pixel = frame.getPixel(frame.width - 2, frame.height / 2)
        assertTrue(Color.green(pixel) > 245 && Color.red(pixel) < 5)
        source.shown(null, null)
        assertNull(source.forDetail("movie-a", "movie", "provider-a"))
    }
    @Test fun seriesHeroAndActionsAdaptToLargerText() = heroFits(1.3f, ContentType.SERIES)
    @Test fun maximumTextUsesNaturalHeightInsteadOfClippingActions() = heroFits(2f, ContentType.SERIES)

    @Test fun seriesStartIsDistinctFromSetupResumeAndOtherSeasons() {
        val first = Video("show:1:1", "Pilot", null, null, season = 1, episode = 1, overview = null)
        val start = NextToWatch(null, false, first.id, 1, 1, "Play S1 E1")
        val next = androidx.compose.runtime.mutableStateOf(start)
        val season = androidx.compose.runtime.mutableIntStateOf(1)
        val ready = androidx.compose.runtime.mutableStateOf(false)
        val shuffle = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { NuvioTheme {
            HeroContentSection(
                meta = meta(ContentType.SERIES), nextEpisode = first, nextToWatch = next.value,
                selectedSeason = season.intValue, isPlayEnabled = ready.value, onPlaybackSetup = {},
                episodeShuffle = EpisodeShuffleSettings(enabled = shuffle.value),
                onPlayClick = {}, isInLibrary = false, onToggleLibrary = {}, onLibraryLongPress = {},
                isMovieWatched = false, isMovieWatchedPending = false, onToggleMovieWatched = {}
            )
        } }
        compose.onNodeWithText("Set up playback").assertIsDisplayed()
        compose.runOnIdle { ready.value = true }
        compose.onNodeWithText("Start from episode 1").assertIsDisplayed()
        compose.runOnIdle { season.intValue = 2 }
        compose.onNodeWithText("Play S1 E1").assertIsDisplayed()
        compose.runOnIdle { season.intValue = 1; shuffle.value = true }
        compose.onNodeWithText("Play S1 E1").assertIsDisplayed()
        compose.runOnIdle {
            shuffle.value = false
            next.value = start.copy(isResume = true, displayText = "Resume S1 E1")
        }
        compose.onNodeWithText("Resume S1 E1").assertIsDisplayed()
    }

    @Test fun movieAndSeriesSynopsisInkHasContrastWithoutShadingTheEmptyPartOfTheLine() {
        val direction = androidx.compose.runtime.mutableStateOf(LayoutDirection.Ltr)
        val background = androidx.compose.runtime.mutableStateOf(androidx.compose.ui.graphics.Color.White)
        val type = androidx.compose.runtime.mutableStateOf(ContentType.MOVIE)
        compose.setContent { NuvioTheme {
            CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                Box(Modifier.fillMaxSize().background(background.value).testTag("art")) {
                    HeroContentSection(meta = meta(type.value).copy(description = "Synopsis"),
                        nextEpisode = null, nextToWatch = null, onPlayClick = {}, isInLibrary = false,
                        onToggleLibrary = {}, onLibraryLongPress = {}, isMovieWatched = false,
                        isMovieWatchedPending = false, onToggleMovieWatched = {})
                }
            }
        } }
        for (layout in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for (photo in listOf(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.graphics.Color.Black)) {
                compose.runOnIdle {
                    direction.value = layout
                    background.value = photo
                    type.value = if (layout == LayoutDirection.Ltr) ContentType.MOVIE else ContentType.SERIES
                }
                val block = compose.onNodeWithTag("detail_synopsis").fetchSemanticsNode().boundsInRoot
                val art = compose.onNodeWithTag("art")
                val bounds = art.fetchSemanticsNode().boundsInRoot
                val pixels = art.captureToImage().toPixelMap()
                val midY = (block.center.y - bounds.top).toInt()
                for (fraction in listOf(.50f, .70f, .92f)) {
                    val fromLeft = if (layout == LayoutDirection.Ltr) fraction else 1f - fraction
                    val x = (block.left - bounds.left + block.width * fromLeft).toInt()
                    assertEquals("Artwork between text and edge in $layout", photo.luminance(), pixels[x, midY].luminance(), .01f)
                }
                val reach = with(compose.density) { 2.dp.toPx().roundToInt().coerceAtLeast(1) }
                for ((label, foreground) in listOf("Synopsis" to KinnoPetrol.Ivory, "2024" to KinnoPetrol.SecondaryText)) {
                    val text = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    var legibleInk = 0
                    for (y in (text.top - bounds.top).toInt() until (text.bottom - bounds.top).toInt()) {
                        for (x in (text.left - bounds.left).toInt() until (text.right - bounds.left).toInt()) {
                            val ink = pixels[x, y].luminance()
                            if (abs(ink - foreground.luminance()) < .035f && (-reach..reach).any { dx ->
                                    (ink + .05f) / (pixels[(x + dx).coerceIn(0, pixels.width - 1), y].luminance() + .05f) >= 4.5f
                                }) legibleInk++
                        }
                    }
                    assertTrue("$label has contrasting ink over $photo in $layout ($legibleInk pixels)", legibleInk >= 8)
                }
            }
        }
    }

    @Test fun compactOverviewKeepsFullDescriptionActionWithoutAnExtraLabelRow() {
        var opened = 0
        val focus = FocusRequester()
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            com.nuvio.tv.ui.components.SynopsisDescription(
                description = "A long synthetic overview keeps the full description available while leaving room for episodes. ".repeat(6),
                onShowFullDescription = { opened++ }, maxLines = 2, compact = true, onArtwork = true, focusRequester = focus,
                modifier = Modifier.width(400.dp).testTag("compact_synopsis"))
        } }
        val bounds = compose.onNodeWithTag("compact_synopsis").getUnclippedBoundsInRoot()
        assertTrue("Two-line synopsis keeps a compact target", bounds.bottom - bounds.top <= 64.dp)
        compose.onAllNodesWithText("Read more").assertCountEquals(0)
        compose.runOnIdle { focus.requestFocus() }
        compose.onNodeWithContentDescription("Read more").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, opened) }
    }

    private fun heroFits(scale: Float, type: ContentType) {
        var plays = 0
        val playFocus = FocusRequester()
        val episode = if (type == ContentType.SERIES)
            Video("tt26598805:1:1", "Pilot", null, null, season = 1, episode = 1, overview = null)
        else null
        val label = if (episode == null) "Play" else "Start from episode 1"
        compose.setContent { NuvioTheme {
            val density = LocalDensity.current.density
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                LazyColumn(Modifier.fillMaxSize()) { item {
                    HeroContentSection(meta = meta(type), nextEpisode = episode, nextToWatch = NextToWatch(
                        null, false, episode?.id, episode?.season, episode?.episode, if (episode == null) "Play" else "Play S1 E1"),
                        onPlayClick = { plays++ }, isInLibrary = false, onToggleLibrary = {},
                        onLibraryLongPress = {}, isMovieWatched = false, isMovieWatchedPending = false,
                        onToggleMovieWatched = {}, trailerAvailable = true, playButtonFocusRequester = playFocus)
                } }
            }
        } }
        compose.runOnIdle { playFocus.requestFocus() }
        compose.onNodeWithText(label).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, plays) }
        val hero = compose.onNodeWithTag("detail_hero").getUnclippedBoundsInRoot()
        val button = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
        val library = compose.onNodeWithContentDescription("Add to library").getUnclippedBoundsInRoot()
        assertEquals("Primary and circular hero actions keep matching heights with larger text",
            (button.bottom - button.top).value, (library.bottom - library.top).value, .6f)
        assertEquals("Utility action stays circular", (library.right - library.left).value,
            (library.bottom - library.top).value, .6f)
        val synopsis = compose.onNodeWithTag("detail_synopsis").getUnclippedBoundsInRoot()
        assertTrue("Preferred hero puts the synopsis above the action row", synopsis.bottom <= button.top)
        assertTrue("Actions remain inside the naturally measured hero", button.bottom <= hero.bottom)
        if (scale == 1f) assertTrue("Hero no longer reserves an entire 540dp screen", hero.bottom - hero.top < 540.dp)
    }

    @Test fun ratingsIdentifyImdbAndKeepUnratedEpisodesHonest() {
        compose.setContent { NuvioTheme {
            EpisodeRatingsSection(episodes = listOf(
                Video(id = "tt26598805:1:1", title = "First", released = null, thumbnail = null, overview = null, season = 1, episode = 1),
                Video(id = "tt26598805:1:2", title = "Second", released = null, thumbnail = null, overview = null, season = 1, episode = 2)),
                ratings = mapOf((1 to 1) to 7.5), isLoading = false, error = null)
        } }
        compose.onNodeWithContentDescription("IMDb, S1E1, 7.5").assertIsDisplayed()
        compose.onNodeWithContentDescription("IMDb, S1E2, —").assertIsDisplayed()
    }

    private fun meta(type: ContentType) = Meta(id = "tt26598805", type = type, name = "Black Doves",
        poster = null, posterShape = PosterShape.POSTER, background = null, logo = null,
        description = "Helen follows a new lead as the investigation unfolds across London.",
        releaseInfo = "2024", imdbRating = 7.5f, genres = listOf("Drama", "Crime"), runtime = "53m",
        director = listOf("Creator Name"), cast = emptyList(), videos = emptyList(), country = "United Kingdom",
        awards = null, language = "en", links = emptyList(), ageRating = "TV-MA")
}
