package com.nuvio.tv.ui.screens.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.zIndex
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal const val HOME_BACKDROP_DWELL_MS = 180L
internal const val HOME_BACKDROP_SLOW_MS = 250L
internal const val HOME_BACKDROP_FADE_MS = 350
internal const val HOME_BACKDROP_START_SCALE = 1.03f
internal val HomeBackdropEasing = CubicBezierEasing(.22f, 1f, .36f, 1f)
private val ground = Color(0xFF091014)

internal class HomeBackdropSlot {
    var frame by mutableStateOf<HomeArtworkFrame?>(null)
    val opacity = Animatable(0f)
    val scale = Animatable(1f)

    suspend fun reveal() = coroutineScope {
        val spec = tween<Float>(HOME_BACKDROP_FADE_MS, easing = HomeBackdropEasing)
        launch { scale.animateTo(1f, spec) }
        opacity.animateTo(1f, spec)
        Unit
    }
}

/** Two fixed draw slots. A replacement may only be written into a slot that contributes no visible pixels. */
internal class HomeBackdropBuffers {
    val slots = listOf(HomeBackdropSlot(), HomeBackdropSlot())
    var top by mutableIntStateOf(0)
        private set
    private var shownSlot = 0
    private var releasingToGround = false

    suspend fun fadeToGround() = coroutineScope {
        releasingToGround = true
        slots.forEach { slot ->
            if (slot.frame != null) launch {
                slot.opacity.animateTo(0f, tween(150))
                slot.frame = null
            }
        }
    }

    /** A retained, hidden page keeps at most its last accepted shot. Details owns its handoff separately. */
    suspend fun settleHidden(): Boolean {
        val keep = slots[shownSlot]
        if (releasingToGround || keep.frame == null) {
            slots.forEach { it.frame = null }
            return false
        }
        slots[1 - shownSlot].frame = null
        top = shownSlot
        keep.opacity.snapTo(1f)
        keep.scale.snapTo(1f)
        return true
    }

    suspend fun settleVisible(): Boolean {
        if (releasingToGround) {
            fadeToGround()
            return false
        }
        val accepted = slots[shownSlot].frame ?: return false
        show(accepted) {}
        return true
    }

    suspend fun makeRoomFor(request: HomeArtworkRequest?) {
        if (request != null && slots.none { it.frame?.request == request }) retireOutgoing()
    }

    private suspend fun retireOutgoing() {
        val front = slots[top]
        val back = slots[1 - top]
        if (front.frame == null || back.frame == null) return
        val frontWeight = front.opacity.value
        val backWeight = (1f - frontWeight) * back.opacity.value
        val combined = (frontWeight + backWeight).coerceIn(0f, 1f)
        val retire = tween<Float>(75, easing = HomeBackdropEasing)
        // Keep the most recently presented title as owner through the next visit's dwell.
        if (shownSlot != top) {
            coroutineScope {
                launch { back.opacity.animateTo(combined, retire) }
                front.opacity.animateTo(0f, retire)
            }
            front.frame = null
            top = 1 - top
        } else {
            coroutineScope {
                if (combined < 1f) launch { back.opacity.animateTo(0f, retire) }
                launch { front.scale.animateTo(1f, retire) }
                front.opacity.animateTo(combined, retire)
            }
            back.frame = null
        }
    }

    suspend fun show(frame: HomeArtworkFrame, onReveal: () -> Unit) {
        val front = slots[top]
        val back = slots[1 - top]
        if (front.frame?.source == frame.source && front.frame != null) {
            front.frame = frame
            shownSlot = top
            releasingToGround = false
            onReveal()
            front.reveal()
            back.frame = null
            return
        }
        if (back.frame?.source == frame.source && back.frame != null) {
            // Reverse from the actual onscreen mix without swapping translucent layers.
            back.frame = frame
            shownSlot = 1 - top
            releasingToGround = false
            onReveal()
            coroutineScope {
                launch { back.reveal() }
                front.opacity.animateTo(0f, tween(HOME_BACKDROP_FADE_MS, easing = HomeBackdropEasing))
            }
            front.frame = null
            top = 1 - top
            return
        }

        retireOutgoing()
        val incoming = slots[1 - top]
        incoming.opacity.snapTo(0f)
        incoming.scale.snapTo(HOME_BACKDROP_START_SCALE)
        incoming.frame = frame
        top = 1 - top
        shownSlot = top
        releasingToGround = false
        onReveal()
        incoming.reveal()
        slots[1 - top].frame = null
    }
}

@Composable
internal fun DrawHomeBackdrop(buffers: HomeBackdropBuffers, modifier: Modifier, modernFraming: Boolean = true) {
    Box(modifier.clipToBounds().background(ground)) {
        buffers.slots.forEachIndexed { index, slot ->
            val frame = slot.frame
            if (frame != null) {
                val layer = Modifier.fillMaxSize().zIndex(if (buffers.top == index) 1f else 0f).graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = slot.opacity.value
                    scaleX = slot.scale.value
                    scaleY = slot.scale.value
                }
                if (modernFraming) HomeStillImage(frame.painter, layer)
                else Image(frame.painter, null, layer, alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
            }
        }
    }
}
