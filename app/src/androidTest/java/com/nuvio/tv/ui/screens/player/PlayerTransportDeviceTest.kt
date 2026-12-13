package com.nuvio.tv.ui.screens.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.Timeline
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LiveTvSource
import com.nuvio.tv.core.livetv.LiveTvSourceType
import com.nuvio.tv.core.livetv.LiveTvStore
import com.nuvio.tv.ui.screens.livetv.LiveTvViewModel
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in visual check. Inputs are a synthetic file in the test app and two fixed loopback feeds. */
@RunWith(AndroidJUnit4::class)
class PlayerTransportDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private lateinit var output: File

    @Before fun requireFixture() {
        assumeTrue(args.getString("transportFixture") == "true")
        assumeTrue(context.packageName == "app.nuviofork.tv.store.debug" ||
            (Build.HARDWARE == "ranchu" && context.packageName == "app.nuviofork.tv.debug"))
        output = File(context.getExternalFilesDir(null), "transport-review").apply { mkdirs() }
    }

    @Test fun replacingDecodedPlayerRetiresOldCallbacksAndKeepsNewPlayerPaused() {
        val clip = File(context.getExternalFilesDir(null), "transport-review.mp4")
        require(clip.isFile) { "Provide the synthetic transport-review.mp4 in the test app files directory" }
        play(Uri.fromFile(clip).toString(), "Local decoder replacement", "movie") { player ->
            await("first decoder playing rendered video") {
                player.exoPlayer?.isPlaying == true && (player.exoPlayer?.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0
            }
            lateinit var oldPlayer: ExoPlayer
            lateinit var oldCallbacks: ExoDecoderCallbacks
            instrumentation.runOnMainSync {
                oldPlayer = requireNotNull(player.exoPlayer)
                oldCallbacks = requireNotNull(player.controller.exoDecoderCallbacks)
                assertTrue("Original callbacks belong to the playing decoder", oldCallbacks.isActive)
                player.controller.reinitializeCurrentStream(startPaused = true)
            }
            await("replacement owns callbacks and renders a paused frame") {
                val replacement = player.exoPlayer
                val callbacks = player.controller.exoDecoderCallbacks
                replacement != null && replacement !== oldPlayer &&
                    callbacks != null && callbacks !== oldCallbacks && callbacks.isActive && !oldCallbacks.isActive &&
                    replacement.playbackState == Player.STATE_READY && !replacement.playWhenReady &&
                    (replacement.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0
            }
            val paused = position(player)
            SystemClock.sleep(450L)
            assertTrue("Replacement stays paused until a media key resumes it", kotlin.math.abs(position(player) - paused) <= 100L)
            instrumentation.runOnMainSync {
                val replacement = requireNotNull(player.exoPlayer)
                assertTrue("Visible playback state must follow the paused replacement decoder, UI=${player.uiState.value.isPlaying}, native=${replacement.isPlaying}",
                    player.uiState.value.isPlaying == replacement.isPlaying)
            }
            key(KeyEvent.KEYCODE_MEDIA_PLAY)
            await("real remote Play advances only the replacement decoder") {
                val replacement = player.exoPlayer
                replacement != null && replacement !== oldPlayer && replacement.isPlaying &&
                    replacement.currentPosition > paused + 250L && !oldCallbacks.isActive
            }
        }
    }

    @Test fun captionDelayRemoteAndMediaStopOnDecodedVideo() {
        val clip = File(context.getExternalFilesDir(null), "transport-review.mp4")
        require(clip.isFile) { "Provide the synthetic transport-review.mp4 in the test app files directory" }
        play(Uri.fromFile(clip).toString(), "Local caption controls", "movie") { player ->
            await("first decoded frame") { player.controller.hasRenderedFirstFrame && player.uiState.value.isPlaying }
            instrumentation.runOnMainSync { player.onEvent(PlayerEvent.OnShowSubtitleDelayOverlay) }
            val labels = listOf(context.getString(R.string.player_subtitle_delay), context.getString(R.string.player_sync_line))
            await("visible subtitle delay heading and sync action", onMainThread = false) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                root != null && labels.all { root.containsVisibleLabel(it) }
            }
            val initial = player.uiState.value.subtitleDelayMs
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("one positive caption delay step") { player.uiState.value.subtitleDelayMs == initial + SUBTITLE_DELAY_STEP_MS }
            capture("caption-delay-adjusted")

            key(KeyEvent.KEYCODE_DPAD_DOWN)
            val rtl = context.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
            key(if (rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("caption reset without opening sync") {
                player.uiState.value.subtitleDelayMs == 0 &&
                    player.uiState.value.showSubtitleDelayOverlay && !player.uiState.value.showSubtitleTimingDialog
            }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("sync opens and the opening key does not capture a line") {
                player.uiState.value.showSubtitleTimingDialog && player.uiState.value.subtitleAutoSyncCapturedVideoMs == null
            }
            capture("caption-sync")
            key(KeyEvent.KEYCODE_BACK)
            await("Back closes caption sync and retains the decoder") {
                !player.uiState.value.showSubtitleTimingDialog && player.exoPlayer?.isPlaying == true
            }
            key(KeyEvent.KEYCODE_MEDIA_STOP)
            await("Media Stop releases the decoder") { player.exoPlayer == null }
            if (args.getString("checkBack") == "true") {
                await("one player exit callback after Media Stop") {
                    File(output, "back-dispatch.txt").readLines().count { it == "screenExitRequested" } == 1
                }
            }
        }
    }

    @Test fun vodRemoteControlsAndContrast() {
        val clip = File(context.getExternalFilesDir(null), "transport-review.mp4")
        require(clip.isFile && clip.length() > 0L) { "Push the synthetic transport-review.mp4 to the test app files directory" }
        play(Uri.fromFile(clip).toString(), "The Last Kingdom", "movie") { player ->
            await("settled decoded playback") { player.controller.hasRenderedFirstFrame && player.uiState.value.isPlaying &&
                !player.uiState.value.showLoadingOverlay && position(player) >= 1_300L }
            await("hidden controls") { !player.uiState.value.showControls }
            capture("01-video")
            if (args.getString("checkBack") == "true") {
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                await("dock before explicit Back") { player.uiState.value.showControls }
                SystemClock.sleep(250L)
                hold(KeyEvent.KEYCODE_BACK) {
                    if (args.getString("dispatchSystemBack") == "true") {
                        instrumentation.runOnMainSync {
                            val host = requireNotNull(player.controller.currentHostActivity() as? MainActivity)
                            host.onBackPressedDispatcher.onBackPressed()
                            assertTrue("System Back while the remote key is held must preserve playback", player.exoPlayer != null)
                        }
                    }
                }
                await("one Back hides dock and keeps decoder playing") {
                    !player.uiState.value.showControls && player.exoPlayer?.isPlaying == true
                }
                // Give the disappearing dock a frame to return focus before the next remote press.
                instrumentation.waitForIdleSync()
                SystemClock.sleep(200L)
            }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            await("shown controls") { player.uiState.value.showControls }
            key(KeyEvent.KEYCODE_DPAD_UP)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            capture("02-playing")
            key(KeyEvent.KEYCODE_DPAD_UP)
            SystemClock.sleep(200)
            capture("03-focused-timeline")
            val initial = position(player)
            hold(KeyEvent.KEYCODE_DPAD_RIGHT) {
                await("forward seek preview") { player.controller.pendingPreviewSeekPosition != null }
                capture("04-seeking")
            }
            assertTrue("Releasing a VOD hold leaves its preview visible", player.uiState.value.seekBrowseActive)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("forward seek committed") { position(player) > initial + 1_500L }
            val forward = position(player)
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            await("backward seek committed") { position(player) < forward - 1_500L }
            val backward = position(player)
            await("controls hidden again") { !player.uiState.value.showControls }
            await("playing after backward seek") { player.uiState.value.isPlaying && player.exoPlayer?.isPlaying == true }
            hold(KeyEvent.KEYCODE_DPAD_CENTER, repeatsAfterWait = 2) {
                await("one center down pauses the hidden video") { !player.uiState.value.isPlaying }
            }
            await("pause overlay") { player.uiState.value.showPauseOverlay && !player.uiState.value.isPlaying }
            capture("05-paused")
            val paused = position(player)
            hold(KeyEvent.KEYCODE_DPAD_CENTER, repeatsAfterWait = 2) {
                await("one center down resumes from the pause overlay") { player.uiState.value.isPlaying }
            }
            await("resume from pause overlay") { !player.uiState.value.showPauseOverlay && player.uiState.value.isPlaying &&
                position(player) > paused + 250L }
            await("playback without dock") { !player.uiState.value.showControls }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            await("reopened dock") { player.uiState.value.showControls }
            key(KeyEvent.KEYCODE_DPAD_UP)
            SystemClock.sleep(300L)
            while (position(player) < 41_000L) {
                var target = 0L
                hold(KeyEvent.KEYCODE_DPAD_RIGHT) {
                    await("scrubbing toward bright scene") {
                        target = player.controller.pendingPreviewSeekPosition ?: 0L
                        target > 0L
                    }
                }
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                await("bright scene seek committed") {
                    position(player) >= target - 800L && player.uiState.value.isPlaying
                }
            }
            assertTrue("Bright pattern starts at 40 seconds", position(player) in 40_000L..60_000L)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            await("controls over bright artwork") { player.uiState.value.showControls }
            capture("06-bright-frame")
            File(output, "vod.txt").writeText("duration=${player.playbackTimeline.value.duration}\n" +
                "before=$initial\nforward=$forward\nbackward=$backward\npaused=$paused\nbright=${position(player)}\n")
            if (args.getString("checkBack") == "true") {
                await("hidden dock before deliberate exit") { !player.uiState.value.showControls && player.exoPlayer?.isPlaying == true }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(200L)
                key(KeyEvent.KEYCODE_BACK)
                await("a later Back on the unobscured movie exits") { player.exoPlayer == null }
            }
        }
    }

    /** The loopback source supplies eight distinct scenes, with one sprite tile per ten seconds. */
    @Test fun browsingSourceScenesCanCancelWithoutSeekingThePlayingDecoder() {
        val origin = seekFixtureOrigin()
        play("$origin/with-scenes.m3u8", "The Last Kingdom", "movie") { player ->
            await("playing local HLS source with the dock hidden") {
                player.controller.hasRenderedFirstFrame && player.exoPlayer?.isPlaying == true &&
                    !player.uiState.value.showControls && !player.uiState.value.showLoadingOverlay
            }
            val seeks = countDecoderSeeks(player)
            val playingAt = position(player)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("one short press seeks forward immediately") {
                !player.uiState.value.seekBrowseActive && seeks.get() == 1 &&
                    position(player) > playingAt + 8_000L
            }
            hold(KeyEvent.KEYCODE_DPAD_RIGHT) {
                await("held Right enters reversible browse") { player.uiState.value.seekBrowseActive }
            }
            val frozen = position(player)
            try {
                await("released hold still previews the supplied thumbnail", onMainThread = false) {
                    visibleTag("player_seek_thumbnail") != null
                }
                await("seek confirm and cancel hints", onMainThread = false) {
                    visibleTag("player_seek_hints") != null
                }
            } catch (failure: AssertionError) {
                browseCapture("seek-preview-diagnostic", player)
                throw failure
            }
            val first = browseCapture("seek-with-scene", player)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("a short press in browse advances the candidate") {
                (player.controller.pendingPreviewSeekPosition ?: 0) > first + 8_000L
            }
            val second = browseCapture("seek-next-scene", player)
            assertTrue("Tapping in browse changes source tiles", second / 10_000 != first / 10_000)
            assertTrue("Release and exploration leave actual playback frozen", kotlin.math.abs(position(player) - frozen) <= 200)
            assertTrue("Only the initial direct tap sought the decoder", seeks.get() == 1)
            key(KeyEvent.KEYCODE_BACK)
            await("Back continues playing from the original position") {
                !player.uiState.value.seekBrowseActive && player.exoPlayer?.isPlaying == true &&
                    position(player) in (frozen + 100)..(frozen + 2_500)
            }
            assertTrue("Cancel never seeks the actual decoder", seeks.get() == 1)

            hold(KeyEvent.KEYCODE_DPAD_RIGHT, repeatsAfterWait = 2) {
                await("held Right opens a second preview") { player.uiState.value.seekBrowseActive }
            }
            await("thumbnail for the forward preview", onMainThread = false) {
                visibleTag("player_seek_thumbnail") != null
            }
            val forwardDraft = browseCapture("seek-before-reverse", player)
            val decoderBeforeReverse = position(player)
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            await("Left reverses the preview before confirming") {
                (player.controller.pendingPreviewSeekPosition ?: Long.MAX_VALUE) < forwardDraft - 8_000L
            }
            val reverseTarget = requireNotNull(player.controller.pendingPreviewSeekPosition)
            browseCapture("seek-reversed", player)
            await("reversed preview timestamp matches its target", onMainThread = false) {
                instrumentation.uiAutomation.rootInActiveWindow?.containsVisibleLabel(formatTime(reverseTarget)) == true
            }
            assertTrue("Reversing never seeks the decoder", seeks.get() == 1 &&
                kotlin.math.abs(position(player) - decoderBeforeReverse) <= 200)

            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("one OK resumes playback at the reversed target") {
                !player.uiState.value.seekBrowseActive && player.exoPlayer?.isPlaying == true &&
                    position(player) in (reverseTarget - 200L)..(reverseTarget + 2_000L) && seeks.get() == 2
            }
            File(output, "seek-reverse-result.json").writeText(JSONObject()
                .put("forwardDraftMs", forwardDraft).put("reversedTargetMs", reverseTarget)
                .put("previewTimestamp", formatTime(reverseTarget)).put("resumedDecoderMs", position(player))
                .put("decoderSeeksOnConfirm", seeks.get() - 1).toString())
        }
    }

    @Test fun focusedTimelineWithoutArtCanConfirmOnceAndStayPaused() {
        val origin = seekFixtureOrigin()
        play("$origin/no-scenes.m3u8", "The Last Kingdom", "movie") { player ->
            await("decoded local video") {
                player.controller.hasRenderedFirstFrame && player.exoPlayer?.isPlaying == true &&
                    !player.uiState.value.showControls && !player.uiState.value.showLoadingOverlay
            }
            key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            await("paused video") { player.exoPlayer?.playWhenReady == false && !player.uiState.value.isPlaying }
            if (!player.uiState.value.showControls) key(KeyEvent.KEYCODE_DPAD_DOWN)
            val playLabel = context.getString(com.nuvio.tv.R.string.cd_play)
            await("paused dock's Play button has focus", onMainThread = false) {
                instrumentation.uiAutomation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?.containsVisibleLabel(playLabel) == true
            }
            key(KeyEvent.KEYCODE_DPAD_UP)
            val seekLabel = context.getString(com.nuvio.tv.R.string.cd_seek_bar)
            await("timeline focused", onMainThread = false) {
                instrumentation.uiAutomation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?.containsVisibleLabel(seekLabel) == true
            }
            val paused = position(player)
            val seeks = countDecoderSeeks(player)
            hold(KeyEvent.KEYCODE_DPAD_RIGHT, repeatsAfterWait = 2) {
                await("paused timeline enters browse") { player.uiState.value.seekBrowseActive }
            }
            await("timestamp and keyboard hints even without source art", onMainThread = false) {
                visibleTag("player_seek_position") != null && visibleTag("player_seek_hints") != null
            }
            val target = browseCapture("seek-without-scene", player)
            assertTrue("A VOD with no image rendition does not display a thumbnail", visibleTag("player_seek_thumbnail") == null)
            assertTrue("Browse does not perform a seek", seeks.get() == 0 && kotlin.math.abs(position(player) - paused) <= 100)
            hold(KeyEvent.KEYCODE_DPAD_CENTER, repeatsAfterWait = 2) {}
            await("one OK applies the candidate and preserves pause") {
                !player.uiState.value.seekBrowseActive && player.exoPlayer?.playWhenReady == false &&
                    kotlin.math.abs(position(player) - target) <= 200L && seeks.get() == 1
            }
            SystemClock.sleep(350L)
            assertTrue("A held OK stays a single confirm", kotlin.math.abs(position(player) - target) <= 200L && seeks.get() == 1)
        }
    }

    @Test fun reversiblePreviewShowsTheDraftChapterFromARealMatroskaFile() {
        val origin = seekFixtureOrigin()
        play("$origin/chapters.mkv", "The Last Kingdom", "movie") { player ->
            await("playing chaptered video") {
                player.controller.hasRenderedFirstFrame && player.exoPlayer?.isPlaying == true &&
                    !player.uiState.value.showControls && !player.uiState.value.showLoadingOverlay
            }
            val settings = player.controller.playerSettingsDataStore
            val initial = runBlocking { settings.playerSettings.first().exoChaptersEnabled }
            try {
                runBlocking { settings.setExoChaptersEnabled(true) }
                instrumentation.runOnMainSync { player.controller.loadExoChapters() }
                await("all local Matroska chapter names") { player.uiState.value.chapters.size == 8 }
                hold(KeyEvent.KEYCODE_DPAD_RIGHT) {
                    await("browse upcoming chapter") { player.uiState.value.seekBrowseActive }
                }
                val chapters = player.uiState.value.chapters
                val frozenChapter = PlayerChapters.indexAt(chapters, position(player))
                val draftChapter = PlayerChapters.indexAt(chapters, requireNotNull(player.controller.pendingPreviewSeekPosition))
                assertTrue("Preview moved to a different chapter", draftChapter > frozenChapter)
                val wanted = requireNotNull(chapters[draftChapter].title)
                await("draft chapter heading $wanted", onMainThread = false) {
                    instrumentation.uiAutomation.rootInActiveWindow?.containsVisibleLabel(wanted) == true
                }
                assertTrue("No image fabricated for a chaptered file", visibleTag("player_seek_thumbnail") == null)
                browseCapture("seek-chapter-only", player)
                key(KeyEvent.KEYCODE_BACK)
                await("chapter preview cancelled") { !player.uiState.value.seekBrowseActive && player.exoPlayer?.isPlaying == true }
            } finally {
                runBlocking { settings.setExoChaptersEnabled(initial) }
            }
        }
    }

    private fun seekFixtureOrigin(): String {
        val url = args.getString("seekFixtureOrigin").orEmpty()
        assumeTrue(Build.HARDWARE == "ranchu" && url.isNotBlank())
        require(Uri.parse(url).host == "127.0.0.1")
        return url
    }

    private fun countDecoderSeeks(player: PlayerViewModel): AtomicInteger {
        val seeks = AtomicInteger()
        instrumentation.runOnMainSync {
            requireNotNull(player.exoPlayer).addListener(object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) seeks.incrementAndGet()
                }
            })
        }
        return seeks
    }

    private fun visibleTag(tag: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && node.viewIdResourceName?.substringAfterLast('/') == tag) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { find(it)?.let { result -> return result } }
            return null
        }
        return instrumentation.uiAutomation.rootInActiveWindow?.let(::find)
    }

    private fun browseCapture(name: String, player: PlayerViewModel): Long {
        capture(name)
        val target = requireNotNull(player.controller.pendingPreviewSeekPosition)
        val thumb = visibleTag("player_seek_thumbnail")?.let { node ->
            Rect().also { node.getBoundsInScreen(it) }.flattenToString()
        }
        File(output, "$name.json").writeText(JSONObject()
            .put("draftMs", target).put("decoderMs", position(player)).put("thumbnailBounds", thumb ?: JSONObject.NULL).toString())
        return target
    }

    @Test fun downReopensTheDockBeforeItsFocusedButtonLeavesTheScreen() {
        val clip = File(context.getExternalFilesDir(null), "transport-review.mp4")
        require(clip.isFile && clip.length() > 0L)
        play(Uri.fromFile(clip).toString(), "Dock focus fixture", "movie") { player ->
            await("decoded video with the dock hidden") {
                player.controller.hasRenderedFirstFrame && player.uiState.value.isPlaying &&
                    !player.uiState.value.showControls && !player.uiState.value.showLoadingOverlay
            }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            val pause = context.getString(com.nuvio.tv.R.string.cd_pause)
            await("focus on the playing dock's Pause button", onMainThread = false) {
                instrumentation.uiAutomation.rootInActiveWindow
                    ?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.containsVisibleLabel(pause) == true
            }
            instrumentation.runOnMainSync {
                val host = requireNotNull(player.controller.currentHostActivity() as? MainActivity)
                val downTime = SystemClock.uptimeMillis()
                fun dispatch(action: Int, repeat: Int = 0) = host.dispatchKeyEvent(KeyEvent(
                    downTime, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_DPAD_DOWN, repeat,
                    0, -1, 0, 0, InputDevice.SOURCE_DPAD
                ))
                // Auto-hide and a real remote Down can arrive within one display frame.
                player.hideControls()
                assertTrue(!player.uiState.value.showControls)
                dispatch(KeyEvent.ACTION_DOWN)
                assertTrue("A fresh Down reopens the dock before its old button can consume it", player.uiState.value.showControls)
                dispatch(KeyEvent.ACTION_DOWN, repeat = 1)
                dispatch(KeyEvent.ACTION_UP)
                assertTrue("The same held press cannot dismiss the reopened dock", player.uiState.value.showControls)
            }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            await("a new Down dismisses the focused dock") { !player.uiState.value.showControls }
        }
    }

    @Test fun onlyDecodedLiveChannelAppearsInRecentlyWatched() {
        assumeTrue(Build.HARDWARE == "ranchu" && context.packageName == "app.nuviofork.tv.debug")
        val clip = instrumentation.context.assets.open("short-progress-fixture.mp4").use { it.readBytes() }
        val mediaRequested = CountDownLatch(1)
        val allowMedia = CountDownLatch(1)
        val origin = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                if (session.uri == "/guide.m3u") {
                    val m3u = "#EXTM3U\n#EXTINF:-1,Audit broadcast\nhttp://127.0.0.1:$listeningPort/video.mp4\n"
                    return newFixedLengthResponse(Response.Status.OK, "application/x-mpegURL", m3u)
                }
                if (session.uri != "/video.mp4") return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
                mediaRequested.countDown()
                if (!allowMedia.await(15, TimeUnit.SECONDS)) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "")
                val start = session.headers["range"]?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull()
                val offset = (start ?: 0).coerceIn(0, clip.size)
                val status = if (start == null) Response.Status.OK else Response.Status.PARTIAL_CONTENT
                return newFixedLengthResponse(status, "video/mp4", clip.inputStream(offset, clip.size - offset), (clip.size - offset).toLong()).apply {
                    addHeader("Accept-Ranges", "bytes")
                    if (start != null) addHeader("Content-Range", "bytes $offset-${clip.lastIndex}/${clip.size}")
                }
            }
        }
        origin.start()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { host ->
                lateinit var model: LiveTvViewModel
                host.onActivity { model = ViewModelProvider(it)["live-history-fixture", LiveTvViewModel::class.java] }
                await("active live profile") { model.state.value.ready && !model.busy.value }
                val baseline = model.state.value
                val storage = LiveTvStore(context)
                val source = LiveTvSource("loopback-test-${origin.listeningPort}", "Audit broadcast",
                    LiveTvSourceType.M3U_URL, "http://127.0.0.1:${origin.listeningPort}/guide.m3u")
                var channelId: String? = null
                try {
                    host.onActivity { model.saveSource(source) {} }
                    await("loopback playlist") { model.state.value.channels.any { it.sourceId == source.id } && !model.busy.value }
                    val channel = model.state.value.channels.single { it.sourceId == source.id }
                    channelId = channel.id
                    host.onActivity { model.play(channel) }
                    val prepared = runBlocking { withTimeout(8_000L) { model.playback.first() } }
                    check(prepared.channel.id == channel.id && channel.id !in model.state.value.settings.recent)
                    lateinit var player: PlayerViewModel
                    host.onActivity { activity ->
                        // The normal navigation route supplies these SavedStateHandle arguments.
                        // Keep the source and player in one activity, as on the real TV.
                        activity.intent.putExtra("streamUrl", prepared.channel.streamUrl)
                            .putExtra("title", channel.name)
                            .putExtra("contentType", "channel")
                            .putExtra("contentId", "livetv:${channel.id}")
                            .putExtra("videoId", "livetv:${channel.id}")
                            .putExtra("profileId", prepared.profileId.toString())
                        player = ViewModelProvider(activity)["live-history-player", PlayerViewModel::class.java]
                        check(player.controller.contentId == "livetv:${channel.id}")
                        activity.setContent { NuvioTheme { PlayerScreen(viewModel = player, onBackPress = { _, _, _, _, _ -> }) } }
                    }
                    check(mediaRequested.await(10, TimeUnit.SECONDS)) { "Player never requested the channel" }
                    check(channel.id !in model.state.value.settings.recent) { "Channel recorded before any media was delivered" }
                    allowMedia.countDown()
                    await("decoder output and confirmed channel history") {
                        val counters = player.exoPlayer?.videoDecoderCounters
                        counters?.ensureUpdated()
                        val displayed = if (player.exoPlayer == null) player.controller.hasRenderedFirstFrame && position(player) > 0
                            else (counters?.renderedOutputBufferCount ?: 0) > 0
                        displayed && model.state.value.settings.recent.firstOrNull() == channel.id
                    }
                    check(storage.read(prepared.profileId).recent.firstOrNull() == channel.id)
                } finally {
                    allowMedia.countDown()
                    host.onActivity { model.removeSource(source.id) }
                    await("temporary source removed") { model.state.value.settings.sources.none { it.id == source.id } }
                    val saved = storage.read(baseline.profileId)
                    if (channelId != null && saved.recent == (listOf(channelId) + baseline.settings.recent).distinct().take(30)) {
                        storage.write(baseline.profileId, saved.copy(recent = baseline.settings.recent), storage.resetVersion.value)
                    }
                }
            }
        } finally {
            allowMedia.countDown()
            origin.stop()
        }
    }

    @Test fun liveControlsOnLocalBroadcasts() {
        for ((name, path) in listOf("dvr" to "dvr.m3u8", "linear" to "linear.ts")) {
            play("http://127.0.0.1:46582/$path", "North Sea Live", "channel") { player ->
                await("live $name decoder") { player.controller.hasRenderedFirstFrame && player.playbackTimeline.value.isLive }
                if (!player.uiState.value.showControls) key(KeyEvent.KEYCODE_DPAD_DOWN)
                await("visible live $name dock") { player.uiState.value.showControls }
                capture("07-live-$name")
                var decoderInfo = ""
                instrumentation.runOnMainSync {
                    decoderInfo = "decoderSeekable=${player.exoPlayer?.isCurrentMediaItemSeekable}\n" +
                        "decoderLive=${player.exoPlayer?.isCurrentMediaItemLive}\n"
                }
                if (args.getString("verifyDvr") == "true") {
                    await("hidden live dock") { !player.uiState.value.showControls }
                    val start = position(player)
                    if (name == "dvr") {
                        hold(KeyEvent.KEYCODE_DPAD_LEFT) {
                            await("DVR rewind preview") { player.controller.pendingPreviewSeekPosition != null }
                            capture("08-live-rewind")
                        }
                        await("DVR rewind commit") { position(player) < start - 1_500L }
                        val behind = position(player)
                        key(KeyEvent.KEYCODE_DPAD_RIGHT)
                        await("DVR forward commit") { position(player) > behind + 1_500L }
                        decoderInfo += "before=$start\nrewound=$behind\nafterForward=${position(player)}\n"
                    } else {
                        hold(KeyEvent.KEYCODE_DPAD_LEFT) {
                            SystemClock.sleep(150L)
                            assertTrue("Linear broadcast should not offer a seek preview",
                                player.controller.pendingPreviewSeekPosition == null)
                        }
                    }
                }
                File(output, "$name.txt").writeText("live=${player.playbackTimeline.value.isLive}\n" +
                    decoderInfo + "duration=${player.playbackTimeline.value.duration}\n")
            }
        }
    }

    @Test fun expiredRollingHlsWindowRecoversToLiveWithItsPlaybackIntent() {
        val origin = args.getString("rollingHlsFixture").orEmpty()
        assumeTrue(Build.HARDWARE == "ranchu" && origin.isNotEmpty())
        require(java.net.URI(origin).host == "10.0.2.2")
        for (paused in listOf(false, true)) {
            val route = if (paused) "paused" else "playing"
            play("$origin/$route/channel.m3u8", "Rolling local channel", "channel") { model ->
                await("first decoded window") { model.controller.hasRenderedFirstFrame && model.exoPlayer?.isPlaying == true }
                val exo = requireNotNull(model.exoPlayer)
                var expirations = 0
                var recoveryFrames = 0
                var sourceUpdates = 0
                instrumentation.runOnMainSync {
                    exo.addListener(object : Player.Listener {
                        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                            if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) sourceUpdates++
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) expirations++
                        }
                        override fun onRenderedFirstFrame() {
                            if (expirations > 0) recoveryFrames++
                        }
                    })
                    if (paused) exo.pause()
                }
                java.net.URL("$origin/$route/advance").openStream().use { check(it.read() >= 0) }
                var recoveredWhilePaused = false
                if (paused) {
                    instrumentation.runOnMainSync { sourceUpdates = 0 }
                    await("updated playlist while the viewer is paused") { sourceUpdates >= 2 || expirations > 0 }
                    instrumentation.runOnMainSync {
                        assertTrue("A moving playlist must leave paused playback paused", !exo.playWhenReady && !exo.isPlaying)
                        recoveredWhilePaused = expirations > 0
                        // A paused decoder may retain its buffered picture until the next play requests a segment.
                        if (!recoveredWhilePaused) exo.play()
                    }
                }
                await("Media3 to report an expired window") { expirations > 0 }
                await("same player to render the new window") {
                    model.exoPlayer === exo && exo.playerError == null && exo.playbackState == Player.STATE_READY &&
                        recoveryFrames > 0
                }
                instrumentation.runOnMainSync {
                    assertTrue("One recovery per window", expirations == 1)
                    assertTrue("Recovery preserved play/pause", exo.playWhenReady == !recoveredWhilePaused)
                    assertTrue("Recovery stayed inside the live window", exo.currentPosition in 0L..exo.duration)
                    if (recoveredWhilePaused) exo.play()
                }
                await("continued decoded live video") {
                    val counts = exo.videoDecoderCounters
                    counts?.ensureUpdated()
                    exo.isPlaying && (counts?.renderedOutputBufferCount ?: 0) > 5
                }
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun play(url: String, title: String, type: String, inspect: (PlayerViewModel) -> Unit) {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra("streamUrl", url)
            putExtra("title", title)
            putExtra("contentType", type)
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var player: PlayerViewModel
            scenario.onActivity { activity ->
                player = ViewModelProvider(activity)[PlayerViewModel::class.java]
                val checkBack = args.getString("checkBack") == "true" && type == "movie"
                val log = File(output, "back-dispatch.txt")
                if (checkBack) {
                    log.writeText("")
                    val original = activity.window.callback
                    activity.window.callback = object : Window.Callback by original {
                        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                            if (event.keyCode != KeyEvent.KEYCODE_BACK) return original.dispatchKeyEvent(event)
                            val before = player.uiState.value.showControls
                            val consumed = original.dispatchKeyEvent(event)
                            log.appendText("action=${event.action} before=$before after=${player.uiState.value.showControls} " +
                                "consumed=$consumed decoderAlive=${player.exoPlayer != null}\n")
                            return consumed
                        }
                    }
                }
                activity.setContent {
                    NuvioTheme {
                        Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                            PlayerScreen(viewModel = player, onBackPress = { _, _, _, _, _ ->
                                if (checkBack) log.appendText("screenExitRequested\n")
                            })
                        }
                    }
                }
            }
            inspect(player)
        }
    }

    private fun AccessibilityNodeInfo.containsVisibleLabel(label: String): Boolean {
        if (isVisibleToUser && (text?.contains(label) == true || contentDescription?.contains(label) == true)) return true
        return (0 until childCount).any { getChild(it)?.containsVisibleLabel(label) == true }
    }

    private fun await(description: String, onMainThread: Boolean = true, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 22_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var passed = false
            if (onMainThread) instrumentation.runOnMainSync { passed = condition() } else passed = condition()
            if (passed) return
            SystemClock.sleep(60L)
        }
        throw AssertionError("Timed out waiting for $description")
    }

    private fun position(player: PlayerViewModel): Long {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return player.controller.currentPlaybackPositionMs() ?: 0L
        }
        var value = 0L
        instrumentation.runOnMainSync { value = player.controller.currentPlaybackPositionMs() ?: 0L }
        return value
    }

    private fun key(code: Int) = hold(code) {}

    private fun hold(code: Int, repeatsAfterWait: Int = 0, whileDown: () -> Unit) {
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, repeatCount: Int = 0) {
            instrumentation.sendKeySync(KeyEvent(start, SystemClock.uptimeMillis(), action, code,
                repeatCount, 0, -1, 0, 0, InputDevice.SOURCE_DPAD))
        }
        send(KeyEvent.ACTION_DOWN)
        try {
            whileDown()
            repeat(repeatsAfterWait) { send(KeyEvent.ACTION_DOWN, it + 1) }
        } finally { send(KeyEvent.ACTION_UP) }
    }

    private fun capture(name: String) {
        SystemClock.sleep(680L)
        val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(output, "$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
    }
}
