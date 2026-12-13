@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.library

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavedPosterFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun offscreenPosterRegainsFocusAfterReorderWithAnExtraListActionRow() {
        val titles = List(80) { "movie:$it" }
        val savedKey = titles[71]
        val reordered = mutableStateOf(false)
        compose.setContent {
            val hasListActions = reordered.value
            val keys = if (hasListActions) titles.reversed() else titles
            val grid = rememberLazyGridState()
            val requester = remember(keys) { FocusRequester() }
            val inputMode = LocalInputModeManager.current
            LazyVerticalGrid(columns = GridCells.Fixed(2), state = grid, modifier = Modifier.size(200.dp, 50.dp)) {
                items(if (hasListActions) 4 else 3, span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.height(50.dp))
                }
                items(keys, key = { it }) { key ->
                    val focusModifier = if (key == savedKey) Modifier.focusRequester(requester) else Modifier
                    Box(Modifier.height(50.dp).testTag(key).then(focusModifier).focusable())
                }
            }
            LaunchedEffect(hasListActions) {
                inputMode.requestInputMode(InputMode.Keyboard)
                grid.scrollToItem(0)
                grid.requestSavedPosterFocus(savedKey, keys.indexOf(savedKey), hasListActions, requester)
            }
        }
        compose.onNodeWithTag(savedKey).assertIsFocused()
        compose.runOnIdle { reordered.value = true }
        compose.onNodeWithTag(savedKey).assertIsFocused()
    }
}
