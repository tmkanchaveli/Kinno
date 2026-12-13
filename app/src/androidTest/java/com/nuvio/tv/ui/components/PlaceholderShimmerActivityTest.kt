package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaceholderShimmerActivityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun hidingRetainedPageDisposesActualShimmerClockAndResumesVisibleAnimation() {
        val active = mutableStateOf(true)
        lateinit var current: State<Float>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalPrimaryPageActive provides active.value) {
                val offset = rememberPlaceholderShimmerOffsetState("retained-placeholder")
                SideEffect { current = offset }
                Box(Modifier.size(80.dp, 100.dp).placeholderCardShimmer(offset))
            }
        }
        compose.mainClock.advanceTimeBy(240)
        lateinit var priorAnimation: State<Float>
        compose.runOnIdle {
            priorAnimation = current
            assertNotEquals(-1f, priorAnimation.value)
            active.value = false
        }
        compose.mainClock.advanceTimeByFrame()
        var stoppedOffset = 0f
        compose.runOnIdle {
            assertEquals(-1f, current.value, 0f)
            stoppedOffset = priorAnimation.value
        }
        compose.mainClock.advanceTimeBy(640)
        compose.runOnIdle {
            // Observing the old state detects a leaked infinite transition even if hidden paint is static.
            assertEquals(stoppedOffset, priorAnimation.value, 0f)
            assertEquals(-1f, current.value, 0f)
            active.value = true
        }
        compose.mainClock.advanceTimeBy(240)
        compose.runOnIdle {
            assertNotEquals(-1f, current.value)
            assertEquals(stoppedOffset, priorAnimation.value, 0f)
        }
    }
}
