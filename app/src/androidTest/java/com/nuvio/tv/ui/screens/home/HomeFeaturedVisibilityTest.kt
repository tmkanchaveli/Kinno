package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Calls the exact production observer; no copied visibility calculation or external input. */
@RunWith(AndroidJUnit4::class)
class HomeFeaturedVisibilityTest {
    @get:Rule val compose = createComposeRule()
    private val ordinary = List(3) { HeroCarouselRow("ordinary-$it", "Row $it", it, StableList()) }
    private var rows by mutableStateOf(listOf(ordinary[0], FeaturedNativeData.base, ordinary[1], ordinary[2]))
    private var active by mutableStateOf(true)
    private val observed = mutableListOf<Boolean>()
    private var index = -1
    private fun show() {
        compose.setContent {
            val list = rememberLazyListState()
            val binding = HomeFeaturedRailBinding(FeaturedNativeData.state(), { observed += it }, {}, {}, {},
                { HomeNetworkPosition() }, { _, _ -> }, {}, {})
            ObserveHomeFeaturedVisibility(rows.asStable(), list, binding, active)
            SideEffect { index = list.firstVisibleItemIndex }
            LazyColumn(Modifier.width(400.dp).height(100.dp), state = list) {
                items(rows, key = { it.key }) { Box(Modifier.height(100.dp)) { BasicText(it.title) } }
            }
        }
        compose.waitUntil(5_000) { observed.lastOrNull() == true }
    }

    @Test fun retainedHomeExitAndReentryReevaluateAnUnchangedViewport() {
        show(); compose.runOnIdle { assertEquals(0, index); active = false }
        compose.waitUntil(5_000) { observed.lastOrNull() == false }
        compose.runOnIdle { assertEquals(0, index); active = true }
        compose.waitUntil(5_000) { observed.lastOrNull() == true }
        compose.runOnIdle { assertEquals(0, index) }
    }

    @Test fun modelReorderAndRemovalUpdateVisibilityWithoutAnyScroll() {
        show()
        compose.runOnIdle { rows = listOf(ordinary[0], ordinary[1], ordinary[2], FeaturedNativeData.base) }
        compose.waitUntil(5_000) { observed.lastOrNull() == false }
        compose.runOnIdle { assertEquals(0, index); rows = listOf(ordinary[0], FeaturedNativeData.base, ordinary[1], ordinary[2]) }
        compose.waitUntil(5_000) { observed.lastOrNull() == true }
        compose.runOnIdle { rows = ordinary }
        compose.waitUntil(5_000) { observed.lastOrNull() == false }
        compose.runOnIdle { assertEquals(0, index) }
    }
}
