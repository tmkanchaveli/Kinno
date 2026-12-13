package com.nuvio.tv.ui.screens.player

import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class LiveChannelDeliveryPauseTest {
    @get:Rule val compose = createComposeRule()

    @Test fun decodesAfterAnInterruptedSequentialLiveResponse() {
        assumeTrue(Build.HARDWARE == "ranchu" &&
            InstrumentationRegistry.getArguments().getString("liveDeliveryPause") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = File(context.cacheDir, "live-test-pattern.ts")
        require(fixture.isFile) { "Seed the emulator with verification/tv-polish-20261119/seed-live-fixture.py" }
        val bytes = fixture.readBytes()
        lateinit var surface: SurfaceView
        compose.setContent {
            AndroidView(factory = { SurfaceView(it).also { view -> surface = view } },
                modifier = Modifier.size(160.dp, 90.dp))
        }
        compose.waitUntil(10_000) { surface.holder.surface.isValid }
        val finishResponse = CountDownLatch(1)
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { origin ->
            origin.soTimeout = 15_000
            val response = FutureTask<Unit> {
                origin.accept().use { client ->
                    client.soTimeout = 10_000
                    val request = client.getInputStream().bufferedReader(Charsets.US_ASCII)
                    assertEquals("GET /channel.ts HTTP/1.1", request.readLine())
                    while (true) {
                        val header = request.readLine() ?: error("Incomplete request")
                        if (header.isEmpty()) break
                        assertTrue("Live origin received a byte range", !header.startsWith("Range:", true))
                    }
                    val output = client.getOutputStream()
                    // The 18 s constant-rate transport stream has six seconds available initially.
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    val split = bytes.size / 3 / 188 * 188
                    output.write(bytes, 0, split)
                    output.flush()
                    check(finishResponse.await(30, TimeUnit.SECONDS)) { "Timed out waiting to resume delivery" }
                    output.write(bytes, split, bytes.size - split)
                    output.flush()
                }
            }
            thread(isDaemon = true, name = "live-delivery-fixture") { response.run() }
            lateinit var exo: ExoPlayer
            var started = false
            var rebuffers = 0
            compose.runOnIdle {
                val source = PlayerMediaSourceFactory(context).apply {
                    useParallelConnections = LivePlaybackUiPolicy.useParallelFileRanges("channel", isTorrent = false, enabled = true)
                }.createMediaSource(context, "http://127.0.0.1:${origin.localPort}/channel.ts", emptyMap())
                exo = ExoPlayer.Builder(context).build().apply {
                    setVideoSurfaceView(surface)
                    addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (isPlaying) started = true
                        }
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (started && playbackState == Player.STATE_BUFFERING) rebuffers++
                        }
                    })
                    setMediaSource(source)
                    prepare()
                    play()
                }
            }
            fun sample(): Pair<Long, Int> = compose.runOnIdle {
                exo.playerError?.let { throw AssertionError("Live fixture playback failed", it) }
                val counters = exo.videoDecoderCounters
                counters?.ensureUpdated()
                exo.currentPosition to (counters?.renderedOutputBufferCount ?: 0)
            }
            try {
                await("initial decoded frames") { val (position, frames) = sample(); position > 350 && frames > 2 }
                val (startPosition, _) = sample()
                val holdMs = 8_500L
                SystemClock.sleep(holdMs)
                val (stalledPosition, stalledFrames) = sample()
                finishResponse.countDown()
                response.get(10, TimeUnit.SECONDS)
                await("continued decoded video after delivery resumed") {
                    val (position, frames) = sample()
                    position > stalledPosition + 550 && frames >= stalledFrames + 5
                }
                val (endPosition, endFrames) = sample()
                val count = compose.runOnIdle { rebuffers }
                assertTrue("No reported rebuffer and the clock stalled", count > 0 || stalledPosition - startPosition >= holdMs - 1_000)
                Log.i("KinnoLiveFixture", "holdMs=$holdMs rebuffers=$count beforeMs=$startPosition " +
                    "releaseMs=$stalledPosition afterMs=$endPosition framesAtRelease=$stalledFrames framesAfter=$endFrames")
            } finally {
                finishResponse.countDown()
                compose.runOnIdle { exo.release() }
            }
        }
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $description" }
            SystemClock.sleep(100)
        }
    }
}
