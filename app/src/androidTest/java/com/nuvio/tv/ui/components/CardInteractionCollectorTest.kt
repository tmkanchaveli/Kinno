package com.nuvio.tv.ui.components

import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class CountingCardSource : InteractionSource {
    private val events = MutableSharedFlow<Interaction>(extraBufferCapacity = 16)
    var collectors = 0
    var deliveries = 0
    override val interactions = events.onStart { collectors++ }
        .onEach { deliveries++ }
        .onCompletion { collectors-- }

    fun send(event: Interaction) { assertTrue(events.tryEmit(event)) }
}

class CardInteractionCollectorTest {
    @get:Rule val compose = createComposeRule()

    @Test fun oneDeliveryPerEventPreservesFocusAndPressLifetimes() {
        val stock = CountingCardSource()
        val alternate = CountingCardSource()
        var mounted by mutableStateOf(true)
        lateinit var stockState: () -> Pair<Boolean, Boolean>
        lateinit var alternateState: () -> Pair<Boolean, Boolean>
        compose.setContent {
            if (mounted) {
                val focused = stock.collectIsFocusedAsState()
                val pressed = stock.collectIsPressedAsState()
                val state = rememberCardInteractionState(alternate)
                stockState = { focused.value to pressed.value }
                alternateState = { state.focused to state.pressed }
            }
        }
        var sent = 0
        fun send(event: Interaction, focused: Boolean, pressed: Boolean) {
            compose.runOnIdle { stock.send(event); alternate.send(event) }
            sent++
            compose.runOnIdle {
                assertEquals(focused to pressed, stockState())
                assertEquals(stockState(), alternateState())
                assertEquals(sent * 2, stock.deliveries)
                assertEquals(sent, alternate.deliveries)
            }
        }
        compose.runOnIdle { assertEquals(2, stock.collectors); assertEquals(1, alternate.collectors) }
        val a = FocusInteraction.Focus()
        val b = FocusInteraction.Focus()
        val first = PressInteraction.Press(Offset.Zero)
        val second = PressInteraction.Press(Offset.Zero)
        send(a, true, false)
        send(first, true, true)
        send(b, true, true)
        send(second, true, true)
        send(FocusInteraction.Unfocus(a), true, true)
        send(PressInteraction.Cancel(second), true, true)
        send(FocusInteraction.Unfocus(b), false, true)
        send(PressInteraction.Release(first), false, false)
        send(PressInteraction.Release(second), false, false)
        send(first, false, true)
        send(first, false, true)
        send(HoverInteraction.Enter(), false, true)
        send(PressInteraction.Cancel(first), false, true)
        send(PressInteraction.Cancel(first), false, false)
        send(a, true, false)
        send(second, true, true)
        compose.runOnIdle { mounted = false }
        compose.runOnIdle { assertEquals(0, stock.collectors); assertEquals(0, alternate.collectors); mounted = true }
        compose.runOnIdle {
            assertEquals(2, stock.collectors); assertEquals(1, alternate.collectors)
            assertEquals(false to false, alternateState()); assertEquals(stockState(), alternateState())
        }
    }
}
