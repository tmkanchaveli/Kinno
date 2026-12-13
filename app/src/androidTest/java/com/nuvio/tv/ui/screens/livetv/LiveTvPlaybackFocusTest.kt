package com.nuvio.tv.ui.screens.livetv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.*
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the real listing, navigation keys and playback preparation with an in-memory playlist. */
@RunWith(AndroidJUnit4::class)
class LiveTvPlaybackFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun sourceEditorReturnsToItsOriginalRowAfterBackCancelAndSave() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val storage = object : LiveTvStorage {
            override val resetVersion = MutableStateFlow(0L)
            var settings = LiveTvSettings(sources = (1..10).map {
                LiveTvSource("s$it", "Station $it", LiveTvSourceType.M3U_URL, "https://example.invalid/$it", enabled = false)
            })
            override fun read(profileId: Int) = settings
            override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) {
                this.settings = settings
            }
        }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
                error("Disabled sources do not fetch")
        }
        val model = LiveTvViewModel(LiveTvRepository(flowOf(1), storage, http, { error("No files") }, scope))
        try {
            lateinit var inputMode: InputModeManager
            compose.setContent {
                inputMode = LocalInputModeManager.current
                NuvioTheme { LiveTvSourcesScreen(onBack = { error("Editor should handle Back") }, viewModel = model) }
            }
            compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
            val list = compose.onNodeWithTag("source_manager_list")
            val key = "source:s9"
            val entry = compose.onNodeWithTag("source_entry_$key")
            val title = compose.onNodeWithText(compose.activity.getString(R.string.livetv_edit_source))
            compose.waitUntil(5_000) { model.state.value.ready }
            list.performScrollToKey(key)
            for (action in listOf(null, R.string.livetv_cancel, R.string.livetv_save)) {
                entry.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
                entry.performKeyInput { pressKey(Key.DirectionCenter) }
                title.assertExists()
                if (action == R.string.livetv_save) {
                    compose.onNode(hasSetTextAction() and hasText("Station 9")).performTextReplacement("Updated station")
                }
                if (action == null) compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
                else compose.onNodeWithText(compose.activity.getString(action)).performScrollTo().performClick()
                compose.waitUntil(5_000) {
                    runCatching { title.assertDoesNotExist(); entry.assertIsFocused(); true }.getOrDefault(false)
                }
            }
            assertEquals("Updated station", model.state.value.settings.sources.single { it.id == "s9" }.name)
        } finally {
            model.viewModelScope.cancel()
            scope.cancel()
        }
    }

    @Test fun recreatedScreenReturnsToTheChannelAtItsOriginalViewportPosition() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val source = LiveTvSource("fixture", "Local", LiveTvSourceType.M3U_FILE, "content://fixture/list")
        val storage = object : LiveTvStorage {
            override val resetVersion = MutableStateFlow(3L)
            var settings = LiveTvSettings(sources = listOf(source))
            override fun read(profileId: Int) = settings
            override fun write(profileId: Int, settings: LiveTvSettings, expectedResetVersion: Long) {
                this.settings = settings
            }
        }
        val http = object : LiveTvHttp {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): LiveTvHttpResponse =
                error("This fixture uses a local playlist")
        }
        fun stationName(group: String, number: Int) = "$group station ${number.toString().padStart(2, '0')}"
        val playlist = buildString {
            appendLine("#EXTM3U")
            for (group in listOf("Films", "Kids")) for (i in 0..19) {
                appendLine("#EXTINF:-1 group-title=\"$group\",${stationName(group, i)}")
                appendLine("https://fixture.invalid/$group/$i")
            }
        }
        val model = LiveTvViewModel(LiveTvRepository(flowOf(2), storage, http, { playlist }, scope))
        lateinit var input: InputModeManager
        var launches = 0
        try {
            compose.setContent {
                input = LocalInputModeManager.current
                var playing by remember { mutableStateOf(false) }
                var saved by remember { mutableStateOf<String?>(null) }
                var returning by remember { mutableStateOf<LiveTvPlaybackBookmark?>(null) }
                NuvioTheme {
                    CompositionLocalProvider(LocalContentFocusRequester provides remember { FocusRequester() }) {
                        if (playing) {
                            BasicText("Back", Modifier.testTag("fixture-player").clickable {
                                returning = LiveTvPlaybackBookmark.decode(saved)
                                playing = false
                            })
                        } else LiveTvScreen({}, { _, _ -> launches++; playing = true }, viewModel = model,
                            playbackReturn = returning, onLeaveForPlayback = { saved = it.encode() },
                            onPlaybackReturnHandled = { returning = null })
                    }
                }
            }
            compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
            val group = compose.onNodeWithTag("livetv_group_group:Kids")
            compose.waitUntil(5_000) { runCatching { group.assertExists(); true }.getOrDefault(false) }
            group.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            group.assertIsSelected()
            group.performKeyInput { pressKey(Key.DirectionRight) }
            fun station(i: Int) = compose.onNode(hasContentDescription(stationName("Kids", i) + ".", substring = true))
            fun waitForStation(i: Int) = compose.waitUntil(5_000) {
                runCatching { station(i).assertIsFocused(); true }.getOrDefault(false)
            }
            for (i in 0 until 8) {
                waitForStation(i)
                station(i).performKeyInput { pressKey(Key.DirectionDown) }
            }
            waitForStation(8)
            val initial = station(8).getUnclippedBoundsInRoot()
            station(8).performKeyInput { pressKey(Key.DirectionCenter) }
            val player = compose.onNodeWithTag("fixture-player")
            compose.waitUntil(5_000) { runCatching { player.assertExists(); true }.getOrDefault(false) }
            player.performClick()
            waitForStation(8)
            group.assertIsSelected()
            assertEquals(initial.top.value, station(8).getUnclippedBoundsInRoot().top.value, 2f)
            assertEquals(1, launches)
        } finally {
            model.viewModelScope.cancel()
            scope.cancel()
        }
    }
}
