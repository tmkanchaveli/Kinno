package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Border
import com.nuvio.tv.ui.components.cacheCardContent
import com.nuvio.tv.ui.components.LightweightCard
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class HomeCardBodyCacheTest {
    @get:Rule val compose = createComposeRule()
    private val fill = mutableStateOf(Color(0xFF5469BA))
    private val active = mutableStateOf(true)
    private val settled = mutableStateOf(true)
    private val width = mutableStateOf(160.dp)

    private fun render(outerCard: Boolean = false) = compose.setContent {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (cached in listOf(false, true)) {
                val shape = RoundedCornerShape(18.dp)
                Box(Modifier.size(260.dp, 220.dp).background(Color.Black)
                    .testTag(if (cached) "cached" else "reference")) {
                    Box(if (outerCard) Modifier.width(width.value).height(200.dp)
                         .then(if (cached) Modifier.cacheCardContent { active.value && settled.value } else Modifier)
                        .background(Color(0xFF222222), shape).clip(shape) else Modifier) {
                    Box(Modifier.width(width.value).height(200.dp)
                        .then(if (cached && !outerCard) Modifier.cacheCardContent { active.value && settled.value } else Modifier)
                        .clip(shape)
                        .background(fill.value)) {
                        Box(Modifier.fillMaxWidth().height(60.dp).background(Color.White.copy(alpha=.23f)))
                        Text("Fresh artwork", color=Color.White, modifier=Modifier.padding(16.dp, 70.dp))
                    }
                    }
                }
            }
        }
    }

    private fun compare() {
        val a = compose.onNodeWithTag("reference").captureToImage().toPixelMap()
        val b = compose.onNodeWithTag("cached").captureToImage().toPixelMap()
        assertEquals(a.width,b.width); assertEquals(a.height,b.height)
        // Bound accumulated quantization at intermediate targets, including rounded edges.
        for (y in 0 until a.height step 3) for (x in 0 until a.width step 3) {
            val p=a[x,y]; val q=b[x,y]
            assertTrue("Pixel ($x,$y): $p / $q", abs(p.red-q.red)<.025f &&
                abs(p.green-q.green)<.025f && abs(p.blue-q.blue)<.025f)
        }
    }

    @Test fun clippedArtworkAndFreshImagePixelsMatchTheOriginalPath() {
        render(); compare()
        compose.runOnIdle { fill.value=Color(0xFFC56835) }
        compare()
        val p=compose.onNodeWithTag("cached").captureToImage().toPixelMap()
        assertTrue("Changed artwork must repaint",p[40,p.height/2].red>.7f)
    }

    @Test fun resizingAndPageBypassesPreservePixelsAndLayout() {
        render(); compare()
        compose.runOnIdle { settled.value=false; width.value=240.dp; fill.value=Color.Green }
        compare()
        compose.runOnIdle { width.value=160.dp; settled.value=true; fill.value=Color.Blue }
        compare()
        compose.runOnIdle { active.value=false; fill.value=Color.Magenta }
        compare()
    }

    @Test fun nestedCardBackgroundAndOuterClipRetainOriginalEdgeCoverage() {
        render(outerCard = true); compare()
        compose.runOnIdle { fill.value=Color(0xFFC56835) }
        compare()
    }

    @Test fun actualCardKeepsFocusBorderActionAndPixelsAcrossCacheSwitch() {
        val cached=mutableStateOf(false)
        val focus=FocusRequester()
        var clicks=0
        compose.setContent {
            androidx.tv.material3.MaterialTheme {
                val shape=RoundedCornerShape(18.dp)
                Box(Modifier.size(260.dp,220.dp).background(Color.Black).testTag("actual")) {
                    LightweightCard(onClick={clicks++}, shape=shape, containerColor=Color(0xFF222222),
                        focusedBorder=Border(BorderStroke(3.dp,Color.Yellow)),
                        cacheContent=if(cached.value) { {true} } else null,
                        modifier=Modifier.width(160.dp).height(200.dp).focusRequester(focus).testTag("card")) {
                        Box(Modifier.fillMaxSize().clip(shape).background(Color(0xFF5469BA))) {
                            Box(Modifier.fillMaxWidth().height(60.dp).background(Color.White.copy(alpha=.23f)))
                        }
                    }
                }
            }
        }
        compose.runOnIdle {focus.requestFocus()}
        compose.onNodeWithTag("card").assertIsFocused()
        val bounds=compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        val a=compose.onNodeWithTag("actual").captureToImage().toPixelMap()
        compose.runOnIdle {cached.value=true}
        val b=compose.onNodeWithTag("actual").captureToImage().toPixelMap()
        for(y in 0 until a.height step 3) for(x in 0 until a.width step 3) {
            val p=a[x,y]; val q=b[x,y]
            assertTrue("Actual card ($x,$y): $p / $q",abs(p.red-q.red)<.025f &&
                abs(p.green-q.green)<.025f && abs(p.blue-q.blue)<.025f)
        }
        compose.onNodeWithTag("card").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {assertEquals(1,clicks)}
        assertEquals(bounds,compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot)
    }
}
