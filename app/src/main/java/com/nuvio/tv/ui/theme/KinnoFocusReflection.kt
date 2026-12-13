package com.nuvio.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val FrameCount = 10

/** A single focus arrival plays the baked RGB sine reflection across the lower bezel. */
@Composable
internal fun Modifier.kinnoFocusReflection(focused: Boolean): Modifier {
    if (!focused || !useKinnoPetrol || !LocalPrimaryPageActive.current) return this
    val image = ImageBitmap.imageResource(R.drawable.kinno_focus_reflection)
    val sprite = remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        // Passing through a row with the remote should leave the static lens in place.
        delay(240)
        val motionScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (motionScale <= 0f) return@LaunchedEffect
        val frameTime = (33f * motionScale).roundToLong().coerceAtLeast(1)
        for (frame in 1 until FrameCount - 1) {
            sprite.intValue = frame
            delay(frameTime)
        }
        sprite.intValue = 0
    }
    return drawBehind {
        val frame = sprite.intValue
        if (frame != 0) {
            val width = minOf(98.dp.toPx(), size.width * 0.56f).roundToInt()
            val height = minOf(4.dp.toPx(), size.height * 0.1f).roundToInt().coerceAtLeast(1)
            val frameHeight = image.height / FrameCount
            drawImage(
                image = image, srcOffset = IntOffset(0, frame * frameHeight),
                srcSize = IntSize(image.width, frameHeight),
                dstOffset = IntOffset(((size.width - width) / 2f).roundToInt(),
                    (size.height - height - 2.dp.toPx()).roundToInt()),
                dstSize = IntSize(width, height)
            )
        }
    }
}
