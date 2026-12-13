package com.nuvio.tv.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Production route creation, propagation and restoration with real navigators and synthetic destinations. */
@RunWith(AndroidJUnit4::class)
class NestedDetailPlaybackReturnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun autoSelectedStreamReturnsToTheExistingRelatedSeriesWithEpisodeFocus() = checkReturn(autoSelect = true)

    @Test fun backingOutOfManualSourcesReturnsToTheExistingRelatedSeries() = checkReturn(autoSelect = false)

    private fun checkReturn(autoSelect: Boolean) {
        lateinit var parent: NavHostController
        lateinit var child: NavHostController
        val origin = Screen.Detail.createRoute("related", "series")
        compose.setContent {
            parent = rememberNavController()
            NavHost(parent, Screen.Home.route,
                enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None }) {
                composable(Screen.Home.route) { BasicText("Home") }
                composable(Screen.Detail.route) { host ->
                    child = rememberNavController()
                    NavHost(child, DETAIL_CHILD_IDLE,
                        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None }) {
                        composable(DETAIL_CHILD_IDLE) { BasicText("Original title") }
                        composable(Screen.Detail.route) { entry ->
                            androidx.compose.runtime.LaunchedEffect(entry) {
                                entry.consumeNestedPlaybackReturn(host, origin)
                            }
                            BasicText("Related series")
                        }
                    }
                }
                composable(Screen.Stream.route) { BasicText("Streams") }
                composable("fixturePlayer") { BasicText("Player") }
            }
        }
        compose.runOnIdle { parent.navigate(Screen.Detail.createRoute("original", "movie")) }
        compose.onNodeWithText("Original title").assertIsDisplayed()
        compose.runOnIdle { child.navigateNestedDetail("related", "series") }
        compose.onNodeWithText("Related series").assertIsDisplayed()
        compose.runOnIdle {
            parent.navigateToDetailStream(
                origin, "fixture:1:2", "series", "fixture", "Test", null, null, null, 1, 2, null, null, null, null, null
            )
        }
        compose.onNodeWithText("Streams").assertIsDisplayed()
        if (autoSelect) {
            compose.runOnIdle {
                parent.navigatePlaybackRoute("fixturePlayer") { popUpTo(Screen.Stream.route) { inclusive = true } }
            }
            compose.onNodeWithText("Player").assertIsDisplayed()
        }
        compose.runOnIdle { assertTrue(parent.returnToNestedDetail(1, 2)) }
        compose.onNodeWithText("Related series").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("original", parent.currentBackStackEntry!!.arguments!!.getString("itemId"))
            assertEquals(1, parent.currentBackStack.value.count { it.destination.route == Screen.Detail.route })
            assertEquals(2, child.currentBackStackEntry!!.savedStateHandle.get<Int>("nestedReturnEpisode"))
            assertTrue(child.popBackStack())
        }
        compose.onNodeWithText("Original title").assertIsDisplayed()
    }
}
