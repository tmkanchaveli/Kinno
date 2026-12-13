package com.nuvio.tv.ui.navigation

import androidx.compose.runtime.compositionLocalOf
import androidx.navigation.NavHostController
import com.nuvio.tv.data.local.NavigationTabs

internal val LocalNavigationTabs = compositionLocalOf { NavigationTabs() }

internal fun NavigationTabs.allows(route: String?): Boolean = when (route) {
    Screen.LiveTv.route -> liveTv
    Screen.Sports.route -> sports
    else -> true
}

// Home remains the landing and return route even when it has no sibling tab.
internal fun NavigationTabs.showsTab(route: String?): Boolean =
    if (route == Screen.Home.route) liveTv || sports else allows(route)

internal fun NavHostController.leaveHiddenPrimaryDestination(tabs: NavigationTabs) {
    val current = currentDestination ?: return
    if (tabs.allows(current.route) || popBackStack(Screen.Home.route, inclusive = false)) return
    navigate(Screen.Home.route) {
        popUpTo(current.id) { inclusive = true }
        launchSingleTop = true
    }
}
