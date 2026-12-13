package com.nuvio.tv.ui.screens.library

import android.os.Build
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import com.nuvio.tv.ui.navigation.NuvioNavHost
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudLibrarySetupNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun unconfiguredCloudOpensRealServicesAndBackRestoresTheAction() {
        assumeTrue(Build.HARDWARE == "ranchu")
        lateinit var nav: NavHostController
        compose.runOnUiThread {
            compose.activity.setContent {
                NuvioTheme {
                    nav = rememberNavController()
                    NuvioNavHost(navController = nav, startDestination = Screen.Library.route)
                }
            }
        }
        val saved = hasText(compose.activity.getString(R.string.library_source_saved))
        val setup = hasTestTag("library_cloud_setup")
        // A populated Saved library can restore a poster after an earlier viewer journey.
        compose.waitUntil(15_000) { compose.onAllNodes(saved).fetchSemanticsNodes().size == 1 }
        compose.onNode(saved).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(saved).assertIsFocused()
        val rtl = compose.activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        compose.onRoot().performKeyInput {
            pressKey(if (rtl) Key.DirectionLeft else Key.DirectionRight)
            pressKey(Key.DirectionCenter)
        }
        compose.waitUntil(10_000) { compose.onAllNodes(setup).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("library_cloud_setup").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        val subtitle = compose.activity.getString(R.string.debrid_subtitle)
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(subtitle)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(Screen.ConnectedServices.route, nav.currentDestination?.route) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { compose.onAllNodes(setup and isFocused()).fetchSemanticsNodes().size == 1 }
        compose.runOnIdle { assertEquals(Screen.Library.route, nav.currentDestination?.route) }
    }
}
