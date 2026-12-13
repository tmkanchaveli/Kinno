@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.analytics.AnalyticsListener

/** Keep final decoder counters on the originating playback report through native release. */
internal fun PlayerRuntimeController.exoDecoderAnalytics(
    registration: ExoDecoderCallbacks,
    startupRun: VodStartupAttempt.Run?,
    liveChannel: Boolean,
    onVideoDecoderName: (String) -> Unit,
): AnalyticsListener {
    val diagnostics = playbackAnalyticsDiagnostics
    return object : AnalyticsListener {
        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            if (!registration.isActive) return
            diagnostics.onPlaybackStateChanged(eventTime, state)
            if (liveChannel) Log.i("KinnoLivePlayback", "state state=$state elapsedMs=${eventTime.realtimeMs}")
        }

        override fun onPlayWhenReadyChanged(
            eventTime: AnalyticsListener.EventTime,
            playWhenReady: Boolean,
            reason: Int
        ) {
            if (!registration.isActive) return
            diagnostics.onPlayWhenReadyChanged(eventTime, playWhenReady, reason)
        }

        override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
            if (!registration.isActive) return
            if (isPlaying) startupRun?.mark(VodStage.PLAYING, at = eventTime.realtimeMs)
            diagnostics.onIsPlayingChanged(eventTime, isPlaying)
        }

        override fun onIsLoadingChanged(eventTime: AnalyticsListener.EventTime, isLoading: Boolean) {
            if (!registration.isActive) return
            diagnostics.onIsLoadingChanged(eventTime, isLoading)
        }

        override fun onPlaybackParametersChanged(
            eventTime: AnalyticsListener.EventTime,
            playbackParameters: PlaybackParameters
        ) {
            if (!registration.isActive) return
            diagnostics.onPlaybackParametersChanged(eventTime, playbackParameters)
        }

        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long
        ) {
            if (!registration.isActive) return
            startupRun?.mark(VodStage.FIRST_RENDERED, at = renderTimeMs)
            diagnostics.onRenderedFirstFrame(eventTime)
            if (liveChannel) Log.i("KinnoLivePlayback", "first_video renderMs=$renderTimeMs eventMs=${eventTime.realtimeMs}")
        }

        override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
            if (!registration.isActive) return
            diagnostics.onPlayerError(eventTime, error)
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            if (!registration.isActive) return
            startupRun?.mark(VodStage.DECODER_INITIALIZED, at = initializedTimestampMs)
            onVideoDecoderName(decoderName)
            diagnostics.onVideoDecoderInitialized(
                eventTime = eventTime,
                decoderName = decoderName,
                initializationDurationMs = initializationDurationMs
            )
            Log.i(
                PlayerRuntimeController.TAG,
                "VIDEO_DECODER: name=$decoderName " +
                    "software=${isSoftwareVideoDecoderName(decoderName, softwareOnlyDecoderNames)} " +
                    "initMs=$initializationDurationMs host=${currentStreamUrl.safeHost()}"
            )
        }

        override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            diagnostics.onVideoDecoderReleased(eventTime, decoderName)
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            if (!registration.isActive) return
            diagnostics.onVideoInputFormatChanged(
                eventTime = eventTime,
                format = format,
                reuseEvaluation = decoderReuseEvaluation
            )
            onVideoInputFormatForHdr(format)
        }

        override fun onVideoSizeChanged(eventTime: AnalyticsListener.EventTime, videoSize: androidx.media3.common.VideoSize) {
            if (!registration.isActive) return
            diagnostics.onVideoSizeChanged(eventTime, videoSize)
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            if (!registration.isActive) return
            diagnostics.onDroppedVideoFrames(eventTime, droppedFrames, elapsedMs)
        }

        override fun onVideoFrameProcessingOffset(
            eventTime: AnalyticsListener.EventTime,
            totalProcessingOffsetUs: Long,
            frameCount: Int
        ) {
            if (!registration.isActive) return
            diagnostics.onVideoFrameProcessingOffset(
                eventTime = eventTime,
                totalProcessingOffsetUs = totalProcessingOffsetUs,
                frameCount = frameCount
            )
        }

        override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
            diagnostics.onVideoDisabled(eventTime, decoderCounters)
            if (liveChannel) Log.i("KinnoLivePlayback",
                "video_disabled rendered=${decoderCounters.renderedOutputBufferCount} dropped=${decoderCounters.droppedBufferCount} " +
                    "skipped=${decoderCounters.skippedOutputBufferCount} maxConsecutiveDropped=${decoderCounters.maxConsecutiveDroppedBufferCount} " +
                    "elapsedMs=${eventTime.realtimeMs}")
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            if (!registration.isActive) return
            diagnostics.onAudioDecoderInitialized(
                eventTime = eventTime,
                decoderName = decoderName,
                initializationDurationMs = initializationDurationMs
            )
        }

        override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            diagnostics.onAudioDecoderReleased(eventTime, decoderName)
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            if (!registration.isActive) return
            diagnostics.onAudioInputFormatChanged(
                eventTime = eventTime,
                format = format,
                reuseEvaluation = decoderReuseEvaluation
            )
        }

        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long
        ) {
            if (!registration.isActive) return
            diagnostics.onAudioUnderrun(
                eventTime = eventTime,
                bufferSize = bufferSize,
                bufferSizeMs = bufferSizeMs,
                elapsedSinceLastFeedMs = elapsedSinceLastFeedMs
            )
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long
        ) {
            if (!registration.isActive) return
            diagnostics.onBandwidthEstimate(
                eventTime = eventTime,
                totalLoadTimeMs = totalLoadTimeMs,
                totalBytesLoaded = totalBytesLoaded,
                bitrateEstimate = bitrateEstimate
            )
        }

        override fun onLoadStarted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            if (!registration.isActive) return
            diagnostics.onLoadStarted(eventTime, loadEventInfo, mediaLoadData)
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            if (!registration.isActive) return
            diagnostics.onLoadCompleted(eventTime, loadEventInfo, mediaLoadData)
        }

        override fun onLoadCanceled(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            if (!registration.isActive) return
            diagnostics.onLoadCanceled(eventTime, loadEventInfo, mediaLoadData)
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: java.io.IOException,
            wasCanceled: Boolean
        ) {
            if (!registration.isActive) return
            diagnostics.onLoadError(
                eventTime = eventTime,
                loadEventInfo = loadEventInfo,
                mediaLoadData = mediaLoadData,
                error = error,
                wasCanceled = wasCanceled
            )
        }
    }
}
