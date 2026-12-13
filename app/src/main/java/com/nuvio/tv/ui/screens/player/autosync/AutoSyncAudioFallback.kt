package com.nuvio.tv.ui.screens.player.autosync

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import com.konovalov.vad.webrtc.VadWebRTC
import com.konovalov.vad.webrtc.config.FrameSize
import com.konovalov.vad.webrtc.config.Mode
import com.konovalov.vad.webrtc.config.SampleRate
import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads brief audio samples off the playback path and aligns only well-supported timing shifts. */
internal object AutoSyncAudioFallback {
    const val ALIGNMENT_SOURCE = "audio-speech"
    private const val ANALYSIS_MS = 16_000L
    private const val WINDOW_MS = 34_000L
    private const val SAMPLE_RATE = 16_000
    private const val FRAME_SAMPLES = 320
    private const val MICROS_PER_SECOND = 1_000_000L
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    suspend fun align(
        source: String,
        headers: Map<String, String>,
        audioLanguage: String?,
        target: List<SubtitleSyncCue>,
    ): AutoSyncTimelineRetimeResult? = withContext(dispatcher) {
        val url = source.toHttpUrlOrNull() ?: return@withContext null
        if (target.size < 5 || url.encodedPath.endsWith(".m3u8", true) ||
            url.encodedPath.endsWith(".mpd", true)
        ) return@withContext null

        val context = currentCoroutineContext()
        val deadline = SystemClock.elapsedRealtime() + ANALYSIS_MS
        val checkActive = {
            context.ensureActive()
            if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Audio sample deadline")
        }
        val data = AutoSyncAudioDataSource(url, headers, deadline, checkActive)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(data)
            val tracks = (0 until extractor.trackCount).map { it to extractor.getTrackFormat(it) }
            val audio = tracks.filter { (_, format) -> format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            val matchingLanguage = audio.filter { (_, format) ->
                val language = format.getString(MediaFormat.KEY_LANGUAGE)
                !language.isNullOrBlank() && !audioLanguage.isNullOrBlank() &&
                    SubtitleLanguageMatching.matchesLanguageCode(language, audioLanguage)
            }
            val (track, format) = audio.singleOrNull() ?: matchingLanguage.singleOrNull()
                ?: return@withContext null
            val durationMs = tracks.maxOf { (_, candidate) ->
                if (candidate.containsKey(MediaFormat.KEY_DURATION)) candidate.getLong(MediaFormat.KEY_DURATION) / 1_000L else 0L
            }
            if (durationMs < 22_000L) return@withContext null
            val sampleLength = minOf(WINDOW_MS, durationMs - 400L) / SPEECH_FRAME_MS * SPEECH_FRAME_MS
            val lastStart = (durationMs - sampleLength - 200L).coerceAtLeast(0L)
            val longMedia = durationMs >= WINDOW_MS * 2 + 8_000L
            val earlyEnd = if (longMedia) minOf(100_000L, durationMs / 2 - sampleLength) else lastStart
            val early = windowStart(0L, earlyEnd, sampleLength, target) ?: return@withContext null
            val starts = if (longMedia) {
                val laterStart = minOf(durationMs / 2, lastStart)
                val later = windowStart(laterStart, minOf(laterStart + 90_000L, lastStart), sampleLength, target)
                    ?: return@withContext null
                listOf(early, later)
            } else {
                listOf(early)
            }

            extractor.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            val windows = starts.mapNotNull { start ->
                readSpeech(extractor, mime, format, start, sampleLength, checkActive)
            }
            val alignment = AutoSyncSpeechAlignment.findOffset(windows, target, starts.size, checkActive)
                ?: return@withContext null
            Log.i("KinnoSubtitleSync", "Audio alignment offsetMs=${alignment.offsetMs.toLong()} windows=${alignment.segmentsPassed}")
            AutoSyncTimelineRetimer.buildDelayOnlyTimeline(target, alignment).copy(alignmentSource = ALIGNMENT_SOURCE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            context.ensureActive()
            null
        } catch (_: LinkageError) {
            null
        } finally {
            extractor.release()
            data.close()
        }
    }

    private fun windowStart(
        from: Long,
        to: Long,
        length: Long,
        captions: List<SubtitleSyncCue>,
    ): Long? {
        val block = (from / SPEECH_FRAME_MS * SPEECH_FRAME_MS..to step 8_000L).maxByOrNull { start ->
            captions.count { it.startTimeMs in start until start + length }
        } ?: return null
        return block.takeIf { start -> captions.count { it.startTimeMs in start until start + length } >= 5 }
    }

    private fun readSpeech(
        extractor: MediaExtractor,
        mime: String,
        format: MediaFormat,
        startMs: Long,
        lengthMs: Long,
        checkActive: () -> Unit,
    ): AutoSyncSpeechWindow? {
        val pcm = ShortArray((lengthMs / SPEECH_FRAME_MS).toInt() * FRAME_SAMPLES)
        val startUs = startMs * 1_000L
        val endUs = (startMs + lengthMs) * 1_000L
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val codec = MediaCodec.createDecoderByType(mime)
        var filled = 0
        try {
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            codec.configure(format, null, null, 0)
            codec.start()
            var inputDone = false
            var outputDone = false
            val outputInfo = MediaCodec.BufferInfo()
            while (!outputDone && filled < pcm.size) {
                checkActive()
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(0)
                    if (index >= 0) {
                        val time = extractor.sampleTime
                        val input = checkNotNull(codec.getInputBuffer(index))
                        val count = if (time in 0 until endUs) extractor.readSampleData(input, 0) else -1
                        inputDone = count < 0
                        if (inputDone) {
                            codec.queueInputBuffer(index, 0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            codec.queueInputBuffer(index, 0, count, time, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(outputInfo, 5_000)
                if (index >= 0) {
                    if (outputInfo.size > 0) {
                        val outputFormat = codec.getOutputFormat(index)
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                        ) return null
                        val output = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                        filled = copyPcm(
                            output, outputInfo, startUs, pcm, filled,
                            outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                        )
                    }
                    outputDone = outputInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(index, false)
                }
            }
        } finally {
            codec.release()
        }
        if (filled < pcm.size * 97 / 100) return null

        val frame = ShortArray(FRAME_SAMPLES)
        val speeches = VadWebRTC(
            sampleRate = SampleRate.SAMPLE_RATE_16K,
            frameSize = FrameSize.FRAME_SIZE_320,
            mode = Mode.VERY_AGGRESSIVE,
            speechDurationMs = 0,
            silenceDurationMs = 0,
        ).use { detector ->
            BooleanArray(filled / FRAME_SAMPLES) { index ->
                if (index % 100 == 0) checkActive()
                val from = index * FRAME_SAMPLES
                pcm.copyInto(frame, 0, from, from + FRAME_SAMPLES)
                detector.isSpeech(frame)
            }
        }
        return AutoSyncSpeechWindow(startMs, speeches)
    }

    private fun copyPcm(
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        startUs: Long,
        target: ShortArray,
        filled: Int,
        rate: Int,
        channels: Int,
    ): Int {
        if (rate <= 0 || channels !in 1..16) return filled
        val stride = channels * Short.SIZE_BYTES
        val frameCount = info.size / stride
        val relativeUs = info.presentationTimeUs - startUs
        // Round to the nearest 16 kHz frame to avoid gaps at AAC frame boundaries.
        val chunkStart = Math.round(relativeUs * SAMPLE_RATE / MICROS_PER_SECOND.toDouble()).toInt()
        val chunkEnd = chunkStart + (frameCount.toLong() * SAMPLE_RATE / rate).toInt()
        if (chunkStart > filled + SAMPLE_RATE / 2) throw IOException("Sparse audio sample")
        val first = maxOf(0, filled, chunkStart)
        val last = minOf(target.size, chunkEnd)
        for (index in first until last) {
            val frameIndex = ((index - chunkStart).toLong() * rate / SAMPLE_RATE).toInt()
            val offset = info.offset + frameIndex * stride
            // Dialogue typically sits in the front or centre channels. Ignore LFE and surrounds.
            val count = minOf(channels, 3)
            var sum = 0
            for (channel in 0 until count) sum += buffer.getShort(offset + channel * Short.SIZE_BYTES).toInt()
            target[index] = (sum / count).toShort()
        }
        return maxOf(filled, last)
    }
}
