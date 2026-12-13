package com.nuvio.tv.ui.screens.player

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.MainActivity
import com.nuvio.tv.core.cloud.CloudLibraryFile
import com.nuvio.tv.core.cloud.CloudLibraryItem
import com.nuvio.tv.core.cloud.CloudLibraryItemType
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackContext
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackProgressStore
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackSessionStore
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with -e shortPlaybackFixture true on a disposable TV emulator. The clip is test-only. */
@RunWith(AndroidJUnit4::class)
class ShortPlaybackDeviceTest {
    @Test fun realShortVideoResumesAndCompletesWhileIdenticalProviderNoticeIsIgnored() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(Build.HARDWARE == "ranchu" &&
            InstrumentationRegistry.getArguments().getString("shortPlaybackFixture") == "true")
        val engine = if (InstrumentationRegistry.getArguments().getString("shortPlaybackEngine") == "mpv") {
            InternalPlayerEngine.MVP_PLAYER
        } else InternalPlayerEngine.EXOPLAYER
        val context = instrumentation.targetContext
        val progress = CloudLibraryPlaybackProgressStore(context)
        val sessions = CloudLibraryPlaybackSessionStore(context, progress)
        val profileId = 1_690_002
        val folder = File(context.cacheDir, "short-progress-fixture").apply { mkdirs() }
        val bytes = instrumentation.context.assets.open("short-progress-fixture.mp4").use { it.readBytes() }
        try {
            for (notice in listOf(false, true)) {
                val clip = File(folder, if (notice) "videos/failed_rar_v1.mp4" else "clip.mp4")
                clip.parentFile!!.mkdirs()
                clip.writeBytes(bytes)
                val file = CloudLibraryFile(clip.name, clip.name)
                val item = CloudLibraryItem("fixture", "Fixture", clip.name, CloudLibraryItemType.File,
                    clip.name, files = listOf(file))
                val playback = requireNotNull(CloudLibraryPlaybackContext.create(item, file, sessions.ownerFor(profileId)))
                val token = requireNotNull(sessions.create(playback))
                val intent = Intent(context, MainActivity::class.java).apply {
                    putExtra("streamUrl", Uri.fromFile(clip).toString())
                    putExtra("title", "Short playback fixture")
                    putExtra("contentId", item.stableKey)
                    putExtra("contentType", "cloud")
                    putExtra("videoId", playback.videoId(file))
                    putExtra("filename", file.name)
                    putExtra("profileId", profileId.toString())
                    putExtra("cloudSessionToken", token)
                }
                var savedPosition = 0L
                if (!notice) {
                    var exitCount = 0
                    play(intent, engine, onExit = { exitCount++ }) { scenario, player, _ ->
                        await(scenario, "initial decoded playback") {
                            player.controller.hasRenderedFirstFrame && player.controller.currentMediaSession != null &&
                                (player.controller.currentPlaybackPositionMs() ?: 0L) >= 3_000L
                        }
                        scenario.onActivity { assertEquals(engine, player.uiState.value.internalPlayerEngine) }
                        val beforeStop = SystemClock.elapsedRealtime()
                        val downTime = SystemClock.uptimeMillis()
                        for ((action, repeatCount) in listOf(KeyEvent.ACTION_DOWN to 0, KeyEvent.ACTION_DOWN to 1, KeyEvent.ACTION_UP to 0)) {
                            instrumentation.sendKeySync(KeyEvent(downTime, SystemClock.uptimeMillis(), action,
                                KeyEvent.KEYCODE_MEDIA_STOP, repeatCount, 0, -1, 0, 0, InputDevice.SOURCE_DPAD))
                        }
                        await(scenario, "Media Stop exits once and releases the session and decoder") {
                            exitCount == 1 && player.controller.currentMediaSession == null && player.exoPlayer == null &&
                                player.controller.mpvView?.isPlayingNow() != true &&
                                (player.controller.lastDecoderReleaseElapsedMs ?: 0L) >= beforeStop
                        }
                    }
                    savedPosition = requireNotNull(progress.load(playback, file)).resumePositionMs
                    assertTrue("Short clip stopped at $savedPosition", savedPosition in 2_500L..9_000L)
                }
                play(intent, engine) { scenario, player, completed ->
                    await(scenario, "rendered first frame") { player.controller.hasRenderedFirstFrame }
                    scenario.onActivity {
                        assertEquals(notice, player.controller.providerStatusVideo)
                        assertEquals(engine, player.uiState.value.internalPlayerEngine)
                        val position = requireNotNull(player.controller.currentPlaybackPositionMs())
                        assertTrue("Expected resume near $savedPosition, observed $position",
                            notice || position in (savedPosition - 600L)..(savedPosition + 2_000L))
                    }
                    if (notice) {
                        await(scenario, "provider clip reaching decoder EOF") {
                            player.exoPlayer?.playbackState == Player.STATE_ENDED ||
                                player.controller.mpvView?.isEofReached() == true
                        }
                        scenario.onActivity { assertFalse(completed() || player.uiState.value.playbackEnded) }
                    } else {
                        // The screen releases the decoder as soon as it dispatches the natural-end callback.
                        await(scenario, "player screen dispatching natural completion", completed)
                    }
                }
                val saved = progress.load(playback, file)
                if (notice) {
                    assertNull(saved)
                } else {
                    assertTrue(requireNotNull(saved).completed)
                    assertFalse(saved.isInProgress)
                    assertEquals(0L, saved.resumePositionMs)
                }
            }
        } finally {
            sessions.removeProfile(profileId)
            folder.deleteRecursively()
        }
    }

    private fun play(intent: Intent, engine: InternalPlayerEngine,
                     onExit: () -> Unit = {},
                     inspect: (ActivityScenario<MainActivity>, PlayerViewModel, () -> Boolean) -> Unit) {
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var player: PlayerViewModel
            scenario.onActivity { activity ->
                player = ViewModelProvider(activity)[PlayerViewModel::class.java]
            }
            val settings = player.controller.playerSettingsDataStore
            val previous = runBlocking { settings.playerSettings.first().internalPlayerEngine }
            var completed = false
            try {
                runBlocking { settings.setInternalPlayerEngine(engine) }
                scenario.onActivity { activity ->
                    activity.setContent {
                        NuvioTheme {
                            PlayerScreen(viewModel = player, onBackPress = { _, _, _, _, _ -> onExit() },
                                onPlaybackEnded = { _, _, _, reason -> completed = reason == null })
                        }
                    }
                }
                inspect(scenario, player) { completed }
            } finally {
                runBlocking { settings.setInternalPlayerEngine(previous) }
            }
        }
    }

    private fun await(scenario: ActivityScenario<MainActivity>, description: String, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var reached = false
            scenario.onActivity { reached = ready() }
            if (reached) return
            SystemClock.sleep(80L)
        }
        throw AssertionError("Timed out waiting for $description")
    }
}
