package com.nuvio.tv.ui.screens.home

import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalFoundationApi::class)
class ModernHomeRowBringIntoViewTest {
    private fun distance(offset: Float, size: Float, rtl: Boolean = false) =
        modernHomeRowScrollDistance(offset, size, 1000f, 52f, rtl)

    @Test fun cardsSettleAtTheSameReadingAnchorInBothDirections() {
        assertEquals(248f, distance(300f, 200f), 0f)
        assertEquals(-448f, distance(300f, 200f, rtl = true), 0f)
        assertEquals(0f, distance(52f, 200f), 0f)
        assertEquals(0f, distance(748f, 200f, rtl = true), 0f)
    }

    @Test fun wideCardsClampTheAnchorToKeepTheWholeCardVisible() {
        assertEquals(-40f, distance(0f, 960f), 0f)
        assertEquals(0f, distance(40f, 960f), 0f)
        assertEquals(0f, distance(0f, 960f, rtl = true), 0f)
    }

    @Test fun anchoringSettlesWithoutFurtherMovementIncludingReversal() {
        for (rtl in listOf(false, true)) for (offset in listOf(-250f, -20f, 300f, 875f, 1150f)) {
            val movement = distance(offset, 200f, rtl)
            assertEquals(0f, distance(offset - movement, 200f, rtl), 0f)
        }
    }

    @Test fun oversizedCardsRetainThePreviousDirectionalAnchor() {
        assertEquals(148f, distance(200f, 1200f), 0f)
        assertEquals(252f, distance(0f, 1200f, rtl = true), 0f)
        assertEquals(0f, distance(52f, 1200f), 0f)
        assertEquals(0f, distance(-252f, 1200f, rtl = true), 0f)
    }

    @Test fun invalidGeometryDoesNotStartAnAnimation() {
        for (args in listOf(Triple(Float.NaN, 200f, 1000f), Triple(0f, Float.POSITIVE_INFINITY, 1000f),
            Triple(0f, 200f, 0f), Triple(0f, 0f, 1000f), Triple(Float.MAX_VALUE, Float.MAX_VALUE, 1000f))) {
            assertEquals(0f, modernHomeRowScrollDistance(args.first, args.second, args.third, 52f, false), 0f)
        }
    }

    @Test fun reducedOrCustomAnimationPreferenceIsInherited() {
        val animation = tween<Float>(0)
        val inherited = object : BringIntoViewSpec {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override val scrollAnimationSpec = animation
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 999f
        }
        val policy = modernHomeRowBringIntoViewSpec(inherited, 52f, false)
        @Suppress("DEPRECATION")
        val actualAnimation = policy.scrollAnimationSpec
        assertSame(animation, actualAnimation)
        assertEquals(248f, policy.calculateScrollDistance(300f, 200f, 1000f), 0f)
    }
}
