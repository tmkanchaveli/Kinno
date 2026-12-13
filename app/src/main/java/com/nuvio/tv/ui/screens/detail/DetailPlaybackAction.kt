package com.nuvio.tv.ui.screens.detail

import androidx.annotation.StringRes
import com.nuvio.tv.R
import com.nuvio.tv.core.streams.PlaybackAvailability
import com.nuvio.tv.core.util.isUnreleasedTitle
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video

internal enum class DetailPlaybackAction(@StringRes val label: Int) {
    PLAY(R.string.hero_play),
    SETUP(R.string.set_up_playback),
    LOADING(R.string.discover_loading),
    UPCOMING(R.string.cw_upcoming),
    UNAVAILABLE(R.string.episodes_unavailable),
    NO_MATCH(R.string.stream_no_streams)
}

/** Keep the hero, focused episode and OK handler in agreement as sources change. */
internal fun PlaybackAvailability.detailPlaybackAction(meta: Meta, video: Video?): DetailPlaybackAction = when {
    video?.available == false -> DetailPlaybackAction.UNAVAILABLE
    isUnreleasedTitle(video?.released ?: meta.released, meta.releaseInfo) -> DetailPlaybackAction.UPCOMING
    canStream(meta.apiType, video?.id ?: meta.id, meta.id, video) -> DetailPlaybackAction.PLAY
    !isLoaded -> DetailPlaybackAction.LOADING
    hasPlaybackSource -> DetailPlaybackAction.NO_MATCH
    else -> DetailPlaybackAction.SETUP
}
