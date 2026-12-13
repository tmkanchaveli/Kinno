package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Actual focus-driven LazyRow scrolling with the production Home policy, no image/network IO. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class ModernHomeRowFocusGeometryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ltrFocusedCardsSettleAtReadingAnchorAndRestore() = verify(LayoutDirection.Ltr)
    @Test fun rtlFocusedCardsSettleAtReadingAnchorAndRestore() = verify(LayoutDirection.Rtl)

    private fun verify(direction: LayoutDirection) {
        val rowFocus = FocusRequester()
        val outsideFocus = FocusRequester()
        lateinit var inputMode: InputModeManager
        var anchorInsetPx = 0f
        compose.setContent {
            inputMode = LocalInputModeManager.current
            val density = LocalDensity.current
            anchorInsetPx = with(density) { 20.dp.toPx() }
            val inherited = LocalBringIntoViewSpec.current
            val policy = remember(inherited, density, direction) {
                modernHomeRowBringIntoViewSpec(inherited, with(density) { 20.dp.toPx() }, direction == LayoutDirection.Rtl)
            }
            val itemFocusRequesters = remember { mutableMapOf<Int, FocusRequester>() }
            val focusedIndex = remember { mutableIntStateOf(0) }
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalBringIntoViewSpec provides policy) {
                Column {
                    LazyRow(Modifier.width(420.dp).testTag("row").focusRequester(rowFocus)
                        .focusRestorer {
                            // Match ModernRowSection's saved-index fallback. A permanent
                            // card-zero fallback would test a different restoration policy.
                            itemFocusRequesters[focusedIndex.intValue]
                                ?: itemFocusRequesters[0]
                                ?: FocusRequester.Default
                        }.focusGroup(), state = rememberLazyListState(),
                        contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(7) { index ->
                            val requester = itemFocusRequesters.getOrPut(index) { FocusRequester() }
                            Box(Modifier.size(100.dp, 100.dp).testTag("card_$index")
                                .focusRequester(requester)
                                .onFocusChanged { if (it.isFocused) focusedIndex.intValue = index }
                                .focusable())
                        }
                    }
                    Box(Modifier.size(48.dp).testTag("outside").focusRequester(outsideFocus).focusable())
                }
            }
        }
        // A preceding pointer fixture can leave the shared window in Touch mode.
        // Establish the remote phase only after the actual focus target is attached.
        compose.runOnIdle {
            assertTrue("D-pad fixture must enter keyboard input mode", inputMode.requestInputMode(InputMode.Keyboard))
        }
        compose.onNodeWithTag("card_0").performSemanticsAction(SemanticsActions.RequestFocus) {
            assertTrue("Initial card must accept focus before testing scroll geometry", it())
        }
        compose.onNodeWithTag("card_0").assertIsFocused()
        val row = compose.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot
        fun assertAtReadingAnchor(index: Int) {
            val card = compose.onNodeWithTag("card_$index").assertIsFocused().fetchSemanticsNode().boundsInRoot
            assertTrue("Card $index must be fully visible", card.left >= row.left - 0.5f && card.right <= row.right + 0.5f)
            val leadingInset = if (direction == LayoutDirection.Ltr) card.left - row.left else row.right - card.right
            assertEquals("Card $index must settle at the reading anchor", anchorInsetPx, leadingInset, 1f)
        }
        assertAtReadingAnchor(0)
        val key = if (direction == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
        for (index in 1..3) {
            compose.onRoot().performKeyInput { pressKey(key) }
            compose.waitForIdle()
            assertAtReadingAnchor(index)
        }
        val settled = compose.onNodeWithTag("card_3").fetchSemanticsNode().boundsInRoot
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(settled, compose.onNodeWithTag("card_3").fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { assertTrue("Outside control must accept focus", outsideFocus.requestFocus()) }
        compose.onNodeWithTag("outside").assertIsFocused()
        compose.runOnIdle { assertTrue("Home row must accept return focus", rowFocus.requestFocus()) }
        compose.waitForIdle()
        compose.onNodeWithTag("card_3").assertIsFocused()
        assertEquals(settled, compose.onNodeWithTag("card_3").fetchSemanticsNode().boundsInRoot)
    }
}
