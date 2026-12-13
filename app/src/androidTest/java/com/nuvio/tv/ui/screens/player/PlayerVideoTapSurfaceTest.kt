package com.nuvio.tv.ui.screens.player

import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerVideoTapSurfaceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun videoTapWorksAboveConsumingNativeSurface() {
        var toggles = 0
        var nativeTouches = 0
        compose.setContent {
            Box(Modifier.size(240.dp)) {
                AndroidView(factory = { context -> FrameLayout(context).apply {
                    setOnTouchListener { _, _ -> nativeTouches++; true }
                } }, modifier = Modifier.fillMaxSize())
                PlayerVideoTapSurface(true, { toggles++ })
            }
        }
        compose.onNodeWithTag("player_video_tap").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, toggles); assertEquals(0, nativeTouches) }
    }

    @Test fun childActionDoesNotAlsoToggleControlsAndDisabledSurfaceDoesNothing() {
        var toggles = 0
        var actions = 0
        val enabled = mutableStateOf(true)
        compose.setContent {
            NuvioTheme {
                Box(Modifier.size(240.dp)) {
                    PlayerVideoTapSurface(enabled.value, { toggles++ })
                    Box(Modifier.align(Alignment.Center)) {
                        ControlButton(Icons.Default.PlayArrow, contentDescription = "Playback action",
                            onClick = { actions++ })
                    }
                }
            }
        }
        compose.onNodeWithTag("player_video_tap").performTouchInput { click(Offset(10f, 10f)) }
        compose.onNodeWithContentDescription("Playback action").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, toggles); assertEquals(1, actions); enabled.value = false }
        compose.onNodeWithTag("player_video_tap").performTouchInput { click(Offset(10f, 10f)) }
        compose.runOnIdle { assertEquals(1, toggles); assertEquals(1, actions) }
    }
}
