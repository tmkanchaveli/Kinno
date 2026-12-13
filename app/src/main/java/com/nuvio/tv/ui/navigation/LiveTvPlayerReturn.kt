package com.nuvio.tv.ui.navigation

import androidx.navigation.NavHostController
import com.nuvio.tv.data.local.NavigationTabs
import com.nuvio.tv.ui.screens.livetv.LiveTvPlaybackBookmark

internal const val LIVE_TV_PLAYBACK_ORIGIN = "liveTvPlaybackOrigin"
internal const val LIVE_TV_PLAYBACK_RESTORE = "liveTvPlaybackRestore"

/** Only Kinno's configured IPTV streams may bypass the VOD/Stream return policy. */
internal fun liveTvPlayerReturnRoute(
    contentType: String?,
    contentId: String?,
    requestedOrigin: String?,
    previousRoute: String?,
    navigationTabs: NavigationTabs = NavigationTabs(),
): String? {
    if (contentType != "channel" || !contentId.orEmpty().startsWith("livetv:")) return null
    val allowed = setOf(Screen.LiveTv.route, Screen.Sports.route)
    val origin = requestedOrigin?.takeIf { it in allowed }
        ?: previousRoute?.takeIf { it in allowed }
        ?: Screen.LiveTv.route
    return origin.takeIf(navigationTabs::allows) ?: Screen.Home.route
}

/** Returns false for VOD and add-on channels so their existing return behavior remains intact. */
internal fun NavHostController.returnFromLiveTvPlayer(
    contentType: String?,
    contentId: String?,
    requestedOrigin: String?,
    navigationTabs: NavigationTabs = NavigationTabs(),
): Boolean {
    val player = currentDestination?.takeIf { it.route.orEmpty().startsWith("player/") } ?: return false
    val target = liveTvPlayerReturnRoute(contentType, contentId, requestedOrigin,
        previousBackStackEntry?.destination?.route, navigationTabs) ?: return false
    val playerProfile = currentBackStackEntry?.arguments?.getString("profileId")?.toIntOrNull()
    if (!popBackStack(target, inclusive = false)) {
        // A restored/deep-linked player may have no origin entry. Remove only the player,
        // then open the whitelisted primary page; never manufacture a VOD Detail/Stream.
        navigate(target) {
            popUpTo(player.id) { inclusive = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    if (target == Screen.LiveTv.route) {
        val origin = currentBackStackEntry?.takeIf { it.destination.route == target }?.savedStateHandle
        val channel = contentId.orEmpty().removePrefix("livetv:")
        if (origin != null && channel.isNotBlank()) {
            val saved = LiveTvPlaybackBookmark.decode(origin.remove<String>(LIVE_TV_PLAYBACK_ORIGIN))
                ?.takeIf { it.channelId == channel && (playerProfile == null || it.profileId == playerProfile) }
            val restore = saved ?: playerProfile?.let { LiveTvPlaybackBookmark(it, channel) }
            if (restore != null) origin[LIVE_TV_PLAYBACK_RESTORE] = restore.encode()
        }
    }
    return true
}
