@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
package com.nuvio.tv.ui.screens.detail

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.foundation.text.BasicText
import androidx.tv.material3.Button
import com.nuvio.tv.domain.model.MetaCastMember
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Real tabs and gallery with a test-owned local portrait; no HTTP or playback. */
@RunWith(AndroidJUnit4::class)
class DetailStarringNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val tabs = DetailSection.entries.associateWith { FocusRequester() }
    private val gallery = FocusRequester()
    private var selected by mutableStateOf(DetailSection.EPISODES)
    private var visible by mutableStateOf(true)
    private var restoreId by mutableStateOf<Int?>(null)
    private var token by mutableIntStateOf(0)
    private var lastKey by mutableStateOf<String?>(null)
    private var suppliedCredits by mutableStateOf<List<MetaCastMember>>(emptyList())
    private var missing by mutableIntStateOf(0)
    private var clicked: Int? = null
    private var restored by mutableIntStateOf(0)
    private var portrait: File? = null
    private var returnPending by mutableStateOf(false)

    private fun show(initial: DetailSection = DetailSection.EPISODES, availabilityTimeout: Long = 100) {
        selected = initial
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "kinno-starring-native-${UUID.randomUUID()}.png")
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(AndroidColor.MAGENTA)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
        portrait = file
        suppliedCredits = listOf(MetaCastMember("Writer", "Writer", tmdbId = 201),
            MetaCastMember("Actor One", "Lead", file.toURI().toString(), 101), MetaCastMember("Actor Two", "Friend", tmdbId = 102))
        compose.setContent { NuvioTheme {
            LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)
            val list = rememberLazyListState()
            val hero = remember { FocusRequester() }
            LaunchedEffect(Unit) { hero.requestFocus() }
            val credits = castWithActorsFirst(suppliedCredits)
            val waiting = token > 0 && restoreId != null && credits.none { it.tmdbId == restoreId }
            ObserveCastReturnAvailability(restoreId, token, credits, visible, timeoutMillis = availabilityTimeout,
                onMissingTarget = { missing++; restoreId = null; token = 0; returnPending = false })
            Column {
                Button(onClick = {}, modifier = Modifier.focusRequester(hero)) { BasicText("Watch") }
                DetailSectionTabs(listOf(DetailSection.EPISODES, DetailSection.STARRING, DetailSection.RATINGS, DetailSection.TRAILER),
                    selected, tabs, { selected = it; returnPending = false; restoreId = null; token = 0 },
                    downFocusRequester = if (selected == DetailSection.STARRING) gallery else null,
                    autoSelectOnFocus = !returnPending)
                if (selected == DetailSection.STARRING && visible) CastSection(
                    cast = credits, listState = list, title = "", sectionFocusRequester = gallery,
                    upFocusRequester = tabs.getValue(DetailSection.STARRING),
                    restorePersonId = restoreId.takeUnless { waiting }, restoreFocusToken = if (waiting) 0 else token,
                    blockDefaultRestore = waiting,
                    lastFocusedPersonKey = lastKey, onLastFocusedPersonKeyChange = { lastKey = it },
                    onRestoreFocusHandled = { restored++; token = 0; returnPending = false }, windowResetKey = "fixture",
                    onCastMemberClick = { clicked = it.tmdbId; returnPending = true })
                else BasicText("Panel ${selected.name}")
            }
        } }
        compose.waitForIdle()
    }
    @After fun removeOnlyOwnedPortrait() {
        portrait?.let { file ->
            val root = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.canonicalFile
            check(file.canonicalFile.parentFile == root && file.name.startsWith("kinno-starring-native-"))
            file.delete()
        }
    }

    @Test fun starringActivationEntersActorsAndUpReturnsToSelectedTab() {
        show()
        compose.runOnIdle { tabs.getValue(DetailSection.STARRING).requestFocus() }
        compose.onNodeWithTag("detail_tab_starring").assertIsSelected().assertIsFocused()
        compose.onNodeWithText("Actor One").assertIsDisplayed()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("Actor One, Lead").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("Actor Two, Friend").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithTag("detail_tab_starring").assertIsFocused().assertIsSelected()
    }

    @Test fun localPortraitIsActuallyDrawnAndActorNamesRolesAndFallbackRemainVisible() {
        show(DetailSection.STARRING)
        val card = compose.onNodeWithContentDescription("Actor One, Lead")
        compose.waitUntil(5_000) {
            runCatching {
                val pixels = card.captureToImage().toPixelMap(); val color = pixels[pixels.width / 2, pixels.height / 2]
                color.red > .85f && color.blue > .85f && color.green < .15f
            }.getOrDefault(false)
        }
        compose.onNodeWithText("Actor One").assertIsDisplayed()
        compose.onNodeWithText("Lead").assertIsDisplayed()
        compose.onNodeWithContentDescription("Actor Two, Friend").assertExists()
        compose.onNodeWithText("Actor Two").assertIsDisplayed()
    }

    @Test fun actorActivationUsesCorrectPersonAndRecreatedGalleryRestoresSameActor() {
        show(DetailSection.STARRING)
        compose.runOnIdle { gallery.requestFocus() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("Actor Two, Friend").assertIsFocused()
        val bounds = compose.onNodeWithContentDescription("Actor Two, Friend").getUnclippedBoundsInRoot()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(102, clicked); visible = false }
        compose.waitForIdle()
        compose.runOnIdle { restoreId = 102; token = 1; visible = true }
        compose.onNodeWithContentDescription("Actor Two, Friend").assertIsFocused()
        assertEquals(bounds, compose.onNodeWithContentDescription("Actor Two, Friend").getUnclippedBoundsInRoot())
        compose.waitUntil(5_000) { restored == 1 }
        compose.runOnIdle { assertEquals(1, restored) }
    }

    @Test fun arrivingPortraitUpdatesTheFocusedActorWithoutMovingFocusOrBounds() {
        show(DetailSection.STARRING)
        compose.runOnIdle { gallery.requestFocus() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        val actor = compose.onNodeWithContentDescription("Actor Two, Friend")
        actor.assertIsFocused()
        val bounds = actor.getUnclippedBoundsInRoot()
        compose.runOnIdle {
            suppliedCredits = suppliedCredits.map {
                if (it.tmdbId == 102) it.copy(photo = portrait!!.toURI().toString()) else it
            }
        }
        compose.waitUntil(5_000) {
            runCatching {
                val pixels = actor.captureToImage().toPixelMap()
                val color = pixels[pixels.width / 2, pixels.height / 2]
                color.red > .85f && color.blue > .85f && color.green < .15f
            }.getOrDefault(false)
        }
        actor.assertIsFocused()
        assertEquals(bounds, actor.getUnclippedBoundsInRoot())
    }
    @Test fun permanentlyMissingActorReleasesBlockedEntryWithoutManualTabActivation() {
        show(DetailSection.STARRING)
        compose.runOnIdle { tabs.getValue(DetailSection.STARRING).requestFocus(); restoreId = 999; token = 1 }
        compose.waitUntil(5_000) { missing == 1 }
        compose.onNodeWithTag("detail_tab_starring").assertIsFocused().assertIsSelected()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("Actor One, Lead").assertIsFocused()
        compose.runOnIdle { assertNull(restoreId); assertEquals(0, token); assertEquals(1, missing) }
    }

    @Test fun lateActorMetadataRestoresTargetAndDoesNotUseMissingFallback() {
        show(DetailSection.STARRING, availabilityTimeout = 5_000)
        compose.runOnIdle { tabs.getValue(DetailSection.STARRING).requestFocus(); restoreId = 333; token = 1 }
        compose.runOnIdle { suppliedCredits = suppliedCredits + MetaCastMember("Late Actor", "New role", tmdbId = 333) }
        compose.onNodeWithContentDescription("Late Actor, New role").assertIsFocused()
        compose.waitUntil(5_000) { restored == 1 }
        compose.runOnIdle { assertEquals(0, missing) }
    }

    @Test fun hiddenGalleryCancelsPendingAvailabilityFallback() {
        show(DetailSection.STARRING, availabilityTimeout = 5_000)
        compose.runOnIdle { tabs.getValue(DetailSection.STARRING).requestFocus(); restoreId = 999; token = 1 }
        compose.runOnIdle { visible = false }
        compose.mainClock.advanceTimeBy(6_000)
        compose.runOnIdle { assertEquals(0, missing) }
    }

    @Test fun removingInitiallyAvailableTargetStartsTheBoundedFallback() {
        suppliedCredits = listOf(MetaCastMember("Removed actor", tmdbId = 333))
        compose.setContent { NuvioTheme {
            ObserveCastReturnAvailability(333, 1, suppliedCredits, true, timeoutMillis = 100,
                onMissingTarget = { missing++ })
            BasicText("Availability")
        } }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, missing); suppliedCredits = emptyList() }
        compose.waitUntil(5_000) { missing == 1 }
    }

}
