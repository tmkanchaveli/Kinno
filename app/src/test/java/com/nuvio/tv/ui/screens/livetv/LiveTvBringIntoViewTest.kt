package com.nuvio.tv.ui.screens.livetv

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalFoundationApi::class)
class LiveTvBringIntoViewTest {
    @Test fun focusAcrossFullyVisibleRowsDoesNotStartScroll() {
        for (offset in listOf(0f, 8f, 70f, 156f)) {
            assertEquals(0f, liveTvRowScrollDistance(offset, 64f, 220f), 0f)
        }
    }

    @Test fun clippedRowsMoveOnlyEnoughToRevealTheirMissingEdge() {
        assertEquals(-20f, liveTvRowScrollDistance(-20f, 64f, 220f), 0f)
        assertEquals(34f, liveTvRowScrollDistance(190f, 64f, 220f), 0f)
        assertEquals(-100f, liveTvRowScrollDistance(-100f, 64f, 220f), 0f)
        assertEquals(104f, liveTvRowScrollDistance(260f, 64f, 220f), 0f)
    }

    @Test fun exactViewportBoundariesAreStableWithoutOscillation() {
        assertEquals(0f, liveTvRowScrollDistance(0f, 220f, 220f), 0f)
        for (offset in listOf(-100f, -20f, 190f, 260f)) {
            val distance = liveTvRowScrollDistance(offset, 64f, 220f)
            assertEquals(0f, liveTvRowScrollDistance(offset - distance, 64f, 220f), 0f)
        }
    }

    @Test fun largeTextRowAlreadyCoveringViewportDoesNotBounceBetweenEdges() {
        for (offset in listOf(0f, -25f, -80f)) {
            assertEquals(0f, liveTvRowScrollDistance(offset, 300f, 220f), 0f)
        }
    }

    @Test fun oversizedRowOutsideViewportRevealsTheNearestEdge() {
        assertEquals(20f, liveTvRowScrollDistance(20f, 300f, 220f), 0f)
        assertEquals(-100f, liveTvRowScrollDistance(-180f, 300f, 220f), 0f)
        assertEquals(0f, liveTvRowScrollDistance(-80f, 300f, 220f), 0f)
    }

    @Test fun invalidOrUnmeasuredGeometryCannotStartAnInvalidAnimation() {
        for (arguments in listOf(
            Triple(Float.NaN, 64f, 220f), Triple(Float.POSITIVE_INFINITY, 64f, 220f),
            Triple(0f, Float.POSITIVE_INFINITY, 220f), Triple(0f, 64f, Float.NaN),
            Triple(0f, 0f, 220f), Triple(0f, -1f, 220f), Triple(0f, 64f, 0f),
            Triple(Float.MAX_VALUE, Float.MAX_VALUE, 220f),
        )) assertEquals(0f, liveTvRowScrollDistance(arguments.first, arguments.second, arguments.third), 0f)
    }

    @Test fun inheritedAnimationIsKeptWithoutInheritingUnnecessaryRecentering() {
        val animation: AnimationSpec<Float> = tween(123)
        var inheritedDistanceCalled = false
        val inherited = object : BringIntoViewSpec {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override val scrollAnimationSpec = animation
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                inheritedDistanceCalled = true
                return offset + size / 2f - containerSize * 0.42f
            }
        }
        val policy = liveTvStationaryBringIntoViewSpec(inherited)
        @Suppress("DEPRECATION")
        val actualAnimation = policy.scrollAnimationSpec
        assertSame(animation, actualAnimation)
        assertEquals(0f, policy.calculateScrollDistance(8f, 64f, 220f), 0f)
        assertFalse(inheritedDistanceCalled)
    }
}
