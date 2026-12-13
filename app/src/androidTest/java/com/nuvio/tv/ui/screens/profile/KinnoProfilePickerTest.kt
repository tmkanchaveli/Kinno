@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Actual production picker with synthetic profiles; no account/store, avatar network or device settings. */
@RunWith(AndroidJUnit4::class)
class KinnoProfilePickerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun activeProfileGetsInitialFocusAndDpadSelectionDoesNotChangeTileGeometry() {
        val state = fixture()
        awaitFocused("profile_card_2")
        writePickerCapture("three-profiles")
        val initial = compose.onNodeWithTag("profile_card_3").getUnclippedBoundsInRoot()
        compose.runOnIdle { assertTrue(state.selected.isEmpty()); assertTrue(state.managed.isEmpty()) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithTag("profile_card_3").assertIsFocused()
        compose.mainClock.advanceTimeBy(200)
        assertEquals(initial, compose.onNodeWithTag("profile_card_3").getUnclippedBoundsInRoot())
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(3), state.selected) }
        compose.onNodeWithTag("profile_add").assertHeightIsAtLeast(48.dp)
    }

    @Test fun sixProfilesRemainReachableInRtl() {
        val names = listOf("Ana", "Leila", "Alexandra Kim", "Nora", "Terry", "Noor")
        val colors = listOf("#CA6763", "#488384", "#AD825A", "#976B8D", "#789666", "#657BAC")
        val profiles = names.mapIndexed { i, name -> UserProfile(i + 1, name, colors[i]) }
        val state = fixture(suppliedProfiles = profiles, direction = LayoutDirection.Rtl)
        awaitFocused("profile_card_2")
        val titleLayout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("profile_picker_title").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(titleLayout) }
        val title = titleLayout.single()
        assertTrue("Fallback English keeps its question mark after the title in RTL",
            title.getBoundingBox(title.layoutInput.text.lastIndex).left > title.getBoundingBox(0).left)
        writePickerCapture("six-profiles-rtl")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        awaitFocused("profile_card_1")
        for (id in 2..6) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
            awaitFocused("profile_card_$id")
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        awaitFocused("profile_manage")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        awaitFocused("profile_card_6")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(6), state.selected) }
        compose.onNodeWithTag("profile_add").assertDoesNotExist()
    }

    @Test fun addIsASeparateActionAndUpReturnsToThePreviouslyFocusedPortrait() {
        val state = fixture()
        awaitFocused("profile_card_2")
        compose.onNodeWithText("Hold OK to manage").assertIsDisplayed()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionDown) }
        awaitFocused("profile_manage")
        compose.onNodeWithText("Hold OK to manage").assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, state.addRequests) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        awaitFocused("profile_card_3")
        compose.onNodeWithText("Hold OK to manage").assertIsDisplayed()
    }

    @Test fun visibleManageDoneUsesExistingManagementActionAndRestoresActiveFocus() {
        val state = fixture()
        awaitFocused("profile_card_2")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("profile_manage").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        awaitFocused("profile_card_2")
        compose.onNodeWithTag("profile_manage").assertTextEquals("Done")
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(2), state.managed); assertTrue(state.selected.isEmpty()) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        awaitFocused("profile_card_2")
        compose.onNodeWithTag("profile_manage").assertTextEquals("Manage Profiles")
        compose.runOnIdle { assertFalse(state.management) }
    }

    @Test fun lockedStateAndOptionsDelegateThroughExistingCallbacks() {
        val state = fixture()
        awaitFocused("profile_card_2")
        compose.onNodeWithTag("profile_card_1").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Primary, PIN protected"))
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(1), state.unlockRequests); assertTrue(state.selected.isEmpty()) }
        compose.onNodeWithTag("profile_card_1").performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        compose.runOnIdle { assertEquals(listOf(1), state.managed); assertTrue(state.selected.isEmpty()) }
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.runOnIdle { assertEquals(listOf(1, 1), state.managed); assertTrue(state.selected.isEmpty()) }
        assertEquals("AK", profilePickerInitials("  Ana   Kim  "))
        assertEquals("?", profilePickerInitials(" "))
    }

    @Test fun focusedPickerSettlesWithIdenticalPixelsAndReadableFallbackInitials() {
        fixture()
        awaitFocused("profile_card_2")
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        // The missing local avatar must retain initials instead of the former empty colored circle.
        val avatar = compose.onNodeWithTag("profile_avatar_3", useUnmergedTree = true).captureToImage().asAndroidBitmap()
        val pixels = IntArray(avatar.width * avatar.height)
        avatar.getPixels(pixels, 0, avatar.width, 0, 0, avatar.width, avatar.height)
        assertTrue("Missing avatar retains visible ivory initials", pixels.count {
            android.graphics.Color.red(it) > 210 && android.graphics.Color.green(it) > 210 && android.graphics.Color.blue(it) > 190
        } > 20)
        val first = compose.onRoot().captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val second = compose.onRoot().captureToImage().asAndroidBitmap()
        assertTrue("Settled picker must not animate a background or change pixels", first.sameAs(second))
    }

    @Test fun menuCanReopenAfterOptionsDialogConsumesItsRelease() {
        val state = fixture(withOptionsDialog = true)
        awaitFocused("profile_card_2")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        repeat(2) {
            instrumentation.sendKeySync(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MENU))
            awaitFocused("profile_options_close")
            instrumentation.sendKeySync(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MENU))
            compose.onNodeWithTag("profile_options_close").performClick()
            awaitFocused("profile_card_2")
        }
        compose.runOnIdle { assertEquals(listOf(2, 2), state.managed); assertTrue(state.selected.isEmpty()) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(2), state.selected) }
    }

    @Test fun accountUploadWinsOverCatalogAvatarAndArtwork() {
        val upload = avatarFixtureFile("upload", android.graphics.Color.CYAN)
        val catalog = avatarFixtureFile("catalog", android.graphics.Color.MAGENTA)
        fixture(suppliedProfiles = listOf(UserProfile(2, "Account profile", "#839C63",
            avatarId = "remote-avatar", avatarUrl = upload)), avatarUrls = mapOf("remote-avatar" to catalog))
        awaitAvatarColor(2, android.graphics.Color.CYAN)
    }

    @Test fun portraitFillsItsCircleAndFooterUsesQuietMaterialWithIvoryFocus() {
        val upload = avatarFixtureFile("glass-center", android.graphics.Color.MAGENTA)
        fixture(suppliedProfiles = listOf(UserProfile(2, "Current", "#518173"),
            UserProfile(3, "Portrait", "#8A6E98", avatarUrl = upload)))
        awaitFocused("profile_card_2")
        awaitAvatarColor(3, android.graphics.Color.MAGENTA)
        val portraitNode = compose.onNodeWithTag("profile_portrait_3", useUnmergedTree = true)
        val avatarNode = compose.onNodeWithTag("profile_avatar_3", useUnmergedTree = true)
        assertEquals(portraitNode.getUnclippedBoundsInRoot(), avatarNode.getUnclippedBoundsInRoot())
        val portrait = portraitNode.captureToImage().asAndroidBitmap()
        fun brightness(image: android.graphics.Bitmap, x: Int, y: Int): Int {
            val pixel = image.getPixel(x, y)
            return (android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) * 2 +
                android.graphics.Color.blue(pixel)) / 4
        }
        for (degrees in 0 until 360 step 30) {
            val angle = Math.toRadians(degrees.toDouble())
            for (percent in listOf(50, 87, 97)) {
                val radius = (portrait.width - 1) / 2.0 * percent / 100
                val x = (portrait.width / 2.0 + kotlin.math.cos(angle) * radius).toInt()
                val y = (portrait.height / 2.0 + kotlin.math.sin(angle) * radius).toInt()
                assertEquals("Unfocused artwork fills the portrait at $degrees degrees and $percent% radius",
                    android.graphics.Color.MAGENTA, portrait.getPixel(x, y))
            }
        }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        awaitFocused("profile_card_3")
        val focused = portraitNode.captureToImage().asAndroidBitmap()
        val focusIvory = android.graphics.Color.rgb(244, 239, 228)
        assertEquals("Portrait focus uses Kinno ivory", focusIvory, focused.getPixel(focused.width / 2, 1))
        assertEquals(android.graphics.Color.MAGENTA, focused.getPixel(focused.width / 2, focused.height / 8))
        val pill = compose.onNodeWithTag("profile_manage").captureToImage().asAndroidBitmap()
        val top = brightness(pill, pill.width / 2, pill.height / 4)
        val bottom = brightness(pill, pill.width / 2, pill.height * 3 / 4)
        assertTrue("Footer uses a subtle darkening fill", top in bottom..(bottom + 25))
        val currentLabel = InstrumentationRegistry.getInstrumentation().targetContext.getString(com.nuvio.tv.R.string.kinno_profile_current)
        compose.onNodeWithTag("profile_card_2").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, currentLabel))
        compose.onNodeWithTag("profile_card_3").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ""))
        for ((key, tag) in listOf(Key.DirectionDown to "profile_manage", Key.DirectionRight to "profile_add")) {
            compose.onRoot().performKeyInput { pressKey(key) }
            awaitFocused(tag)
            val action = compose.onNodeWithTag(tag)
            action.assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            val frame = action.captureToImage().asAndroidBitmap()
            assertTrue("$tag has an ivory focus ring around its visual plate", (0 until frame.height / 4).any {
                frame.getPixel(frame.width / 2, it) == focusIvory
            })
        }
        assertTrue("Portrait loses only its focus outline", portrait.sameAs(portraitNode.captureToImage().asAndroidBitmap()))
    }

    @Test fun accountCatalogAvatarIsUsedWhenNoUploadIsAssigned() {
        val catalog = avatarFixtureFile("catalog-only", android.graphics.Color.MAGENTA)
        fixture(suppliedProfiles = listOf(UserProfile(2, "Account profile", "#839C63",
            avatarId = "remote-avatar")), avatarUrls = mapOf("remote-avatar" to catalog))
        awaitAvatarColor(2, android.graphics.Color.MAGENTA)
    }

    @Test fun profileNamesAndStatusFitAtDefaultScale() = assertTextFits(1f)
    @Test fun profileNamesAndStatusFitAtLargerScale() = assertTextFits(1.3f)
    @Test fun profileNamesAndStatusFitAtMaximumScale() = assertTextFits(2f)

    private fun assertTextFits(scale: Float) {
        fixture(fontScale = scale, suppliedProfiles = listOf(UserProfile(2, "Alexandra Kim", "#839C63")))
        awaitFocused("profile_card_2")
        val card = compose.onNodeWithTag("profile_card_2").getUnclippedBoundsInRoot()
        listOf("profile_name_2", "profile_status_2").forEach { tag ->
            val text = compose.onNodeWithTag(tag, useUnmergedTree = true)
            val results = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            assertTrue("$tag has complete text at $scale", results.isNotEmpty() && results.none { it.hasVisualOverflow })
            val bounds = text.getUnclippedBoundsInRoot()
            assertTrue("$tag stays inside its tile at $scale", bounds.left >= card.left &&
                bounds.right <= card.right && bounds.top >= card.top && bounds.bottom <= card.bottom)
        }
        val add = compose.onNodeWithTag("profile_add").getUnclippedBoundsInRoot()
        assertTrue("Add belongs to the footer, below the portraits", add.top >= card.bottom)
        compose.onNodeWithTag("profile_add").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("profile_manage").assertHeightIsAtLeast(48.dp)
    }

    private fun writePickerCapture(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.io.File(context.cacheDir, "profile-picker-proof").apply { mkdirs() }
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.File(directory, "$name.png").outputStream().use {
            assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun avatarFixtureFile(name: String, color: Int): String {
        val file = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "kinno-avatar-$name.png")
        val bitmap = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file.toURI().toString()
    }

    private fun awaitAvatarColor(id: Int, color: Int) {
        compose.waitUntil(5_000) {
            val bitmap = compose.onNodeWithTag("profile_avatar_$id", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            // Centre is unaffected by the inset edge and fallback initials.
            bitmap.getPixel(bitmap.width / 2, bitmap.height / 2) == color
        }
    }

    private class Fixture {
        var management by mutableStateOf(false)
        val selected = mutableListOf<Int>()
        val managed = mutableListOf<Int>()
        val unlockRequests = mutableListOf<Int>()
        var addRequests = 0
        var showOptions by mutableStateOf(false)
    }

    private fun fixture(withOptionsDialog: Boolean = false, fontScale: Float = 1f,
        suppliedProfiles: List<UserProfile>? = null, avatarUrls: Map<String, String> = emptyMap(),
        direction: LayoutDirection = LayoutDirection.Ltr): Fixture {
        val state = Fixture()
        val profiles = suppliedProfiles ?: listOf(UserProfile(1, "Ana Kim", "#E9154A"), UserProfile(2, "Terry", "#839C63"),
            UserProfile(3, "Nora", "#CF75C7", avatarUrl = "file:///data/local/tmp/kinno-missing-avatar-fixture.png"))
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            val actualDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(actualDensity, fontScale),
                LocalLayoutDirection provides direction) {
            NuvioTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().kinnoProfileBackdrop())
                    ProfileSelectionMainContent(if (state.management) "Manage Profiles" else "Who's watching?",
                        "Select a profile to continue", "Hold OK to manage", state.management,
                        profiles, activeProfileId = 2, canAddProfile = profiles.size < 6,
                        profilePinEnabled = mapOf(1 to true), avatarImageUrlsById = avatarUrls,
                        onManageProfilesClick = { state.management = !state.management }, onProfileFocused = {},
                        onProfileSelected = { profile ->
                            when {
                                state.management -> state.managed += profile.id
                                profile.id == 1 -> state.unlockRequests += profile.id
                                else -> state.selected += profile.id
                            }
                        }, onProfileLongPress = {
                            state.managed += it.id
                            if (withOptionsDialog) state.showOptions = true
                        }, onAddProfileClick = { state.addRequests++ })
                    if (state.showOptions) Dialog(onDismissRequest = { state.showOptions = false }) {
                        val optionsFocus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { withFrameNanos { }; optionsFocus.requestFocus() }
                        Text("Close options", modifier = Modifier.testTag("profile_options_close")
                            .focusRequester(optionsFocus)
                            .onPreviewKeyEvent { it.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP }
                            .clickable { state.showOptions = false })
                    }
                }
            }
        }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        return state
    }

    private fun awaitFocused(tag: String) {
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithTag(tag).assertIsFocused(); true }.getOrDefault(false)
        }
    }
}
