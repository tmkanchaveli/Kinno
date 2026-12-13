package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class ContinueWatchingRestoreEffectTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mountedSecondCardSkipsRestoreAndAlternateTargetsStillRestore() {
        val mounted = MountedCwFocusTransfer()
        val cards = List(2) { FocusRequester() }
        val header = FocusRequester()
        var target by mutableIntStateOf(-1)
        var active by mutableStateOf(true)
        var restores = 0
        compose.setContent {
            CompositionLocalProvider(LocalPrimaryPageActive provides active) {
                Column {
                    Box(Modifier.size(60.dp).focusRequester(header).testTag("header").focusable())
                    cards.forEachIndexed { index, requester ->
                        val key = "episode-$index"
                        var focused by remember { mutableStateOf(false) }
                        var directGain by remember { mutableStateOf(false) }
                        Box(Modifier.size(60.dp).focusRequester(requester).onFocusChanged {
                            focused = it.isFocused
                            directGain = focused && mounted.record(requester, key) { target = index }
                        }.testTag(key).focusable())
                        if (index == target) RestoreCwFocusOnEntry(requester, { focused && directGain }) {
                            restores++
                            if (!focused) requester.requestFocus()
                        }
                    }
                }
            }
        }
        fun directSecondCard() {
            compose.runOnIdle {
                val confirmation = mounted.capture(cards[1], "episode-1")
                assertNotNull(confirmation)
                confirmation!!.invoke()
            }
            compose.onNodeWithTag("episode-1").assertIsFocused()
        }
        compose.runOnIdle { header.requestFocus() }
        directSecondCard()
        compose.runOnIdle { assertEquals(0, restores); header.requestFocus() }
        compose.onNodeWithTag("header").assertIsFocused()
        compose.runOnIdle { assertEquals(0, restores); target = 0 }
        compose.onNodeWithTag("episode-0").assertIsFocused()
        compose.runOnIdle { assertEquals(1, restores) }
        directSecondCard()
        compose.runOnIdle { assertEquals(1, restores); active = false; header.requestFocus() }
        compose.onNodeWithTag("header").assertIsFocused()
        compose.runOnIdle { active = true }
        compose.onNodeWithTag("episode-1").assertIsFocused()
        compose.runOnIdle { assertEquals(2, restores) }
    }
}
