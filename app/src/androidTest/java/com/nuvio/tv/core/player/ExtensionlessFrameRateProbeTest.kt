package com.nuvio.tv.core.player

import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class ExtensionlessFrameRateProbeTest {
    @Test
    fun readsIntegerAndFractionalRatesFromAndroidTrackMetadata() {
        val format = MediaFormat()
        assertNull(FrameRateUtils.declaredTrackFrameRate(format))
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 24)
        assertEquals(24, FrameRateUtils.declaredTrackFrameRate(format))
        format.setFloat(MediaFormat.KEY_FRAME_RATE, 23.976f)
        assertEquals(23.976f, FrameRateUtils.declaredTrackFrameRate(format))
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 0)
        assertNull(FrameRateUtils.declaredTrackFrameRate(format))
        format.setString(MediaFormat.KEY_FRAME_RATE, "unknown")
        assertNull(FrameRateUtils.declaredTrackFrameRate(format))
    }

    @Test
    fun detectsFrameRateAndDimensionsFromBytesWithoutMimeOrFilenameHints() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val movie = instrumentation.context.assets.open("short-progress-fixture.mp4").use { it.readBytes() }
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val requests = FutureTask {
                List(2) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val range = headers.single { it.startsWith("Range:", ignoreCase = true) }
                            .substringAfter(':').trim()
                        val bounds = requireNotNull(Regex("bytes=(\\d+)-(\\d+)").matchEntire(range))
                        val start = bounds.groupValues[1].toInt()
                        val end = bounds.groupValues[2].toInt().coerceAtMost(movie.lastIndex)
                        require(start in 0..end)
                        val length = end - start + 1
                        val response = "HTTP/1.1 206 Partial Content\r\n" +
                            "Content-Range: bytes $start-$end/${movie.size}\r\n" +
                            "Content-Type: application/octet-stream\r\n" +
                            "Content-Length: $length\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(response.toByteArray(Charsets.US_ASCII))
                            write(movie, start, length)
                            flush()
                        }
                        headers.first() to range
                    }
                }
            }
            thread(isDaemon = true, name = "fixture-frame-rate") { requests.run() }

            val detection = FrameRateUtils.detectFrameRateWithOkHttpProbe(
                instrumentation.targetContext, "http://127.0.0.1:${server.localPort}/item"
            )
            assertEquals(listOf(
                "GET /item HTTP/1.1" to "bytes=0-262143",
                "GET /item HTTP/1.1" to "bytes=0-4194303",
            ), requests.get(12, TimeUnit.SECONDS))
            val result = requireNotNull(detection) { "The extensionless MP4 did not produce a frame rate" }
            assertEquals(12f, result.raw, 0.01f)
            assertEquals(160, result.videoWidth)
            assertEquals(90, result.videoHeight)
        }
    }
}
