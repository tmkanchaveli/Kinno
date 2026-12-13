package com.nuvio.tv.ui.theme

import android.graphics.RuntimeShader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KinnoGlassEffectCacheTest {
    @get:Rule val compose = createComposeRule()

    private val base = KinnoGlassEffectSpec(320f, 128f, 2f, 24f, 40f, 0x33101923)

    @SdkSuppress(minSdkVersion = 33)
    @Test fun exactUniformKeysReuseSnapshotsAndEvictionStaysBounded() {
        val cache = KinnoGlassEffectCache(maxEntries = 8)
        val first = cache.getOrCreate(base)
        assertNotNull(first)
        repeat(20) { assertSame(first, cache.getOrCreate(base.copy())) }
        // No quantization: every uniform that changes the program is independently keyed.
        val variations = listOf(base.copy(widthPx = 320.25f), base.copy(heightPx = 128.25f),
            base.copy(density = 2.01f), base.copy(outsetPx = 24.25f),
            base.copy(radiusPx = 40.25f), base.copy(tintArgb = 0x34101923))
        variations.forEach { spec ->
            val changed = cache.getOrCreate(spec)
            assertNotNull(changed)
            assertNotSame(first, changed)
            assertSame(changed, cache.getOrCreate(spec.copy()))
        }
        assertEquals(7, cache.cachedEntryCount())
        listOf(base.copy(widthPx = 0f), base.copy(heightPx = Float.NaN),
            base.copy(density = 0f), base.copy(outsetPx = -1f),
            base.copy(radiusPx = Float.POSITIVE_INFINITY)).forEach { assertNull(cache.getOrCreate(it)) }
        assertEquals(7, cache.cachedEntryCount())

        val bounded = KinnoGlassEffectCache(maxEntries = 2)
        val a = bounded.getOrCreate(base)
        val b = bounded.getOrCreate(variations[0])
        assertSame(a, bounded.getOrCreate(base)) // A becomes most recently used.
        bounded.getOrCreate(variations[1])
        assertEquals(2, bounded.cachedEntryCount())
        assertSame(a, bounded.getOrCreate(base))
        assertNotSame(b, bounded.getOrCreate(variations[0]))
        assertEquals(2, bounded.cachedEntryCount())
    }

    @SdkSuppress(minSdkVersion = 33)
    @Test fun sharedSnapshotsUseEachCurrentBackdropAndSurviveRemountWithoutChangingPixels() {
        val cache = KinnoGlassEffectCache()
        val specState = mutableStateOf(base)
        val leftScene = mutableIntStateOf(0)
        val mounted = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                val spec = specState.value
                val cached = cache.getOrCreate(spec)
                val fresh = remember(spec) { List(2) { originalUncachedEffect(spec) } }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (index in 0..1) {
                            val bounds = Modifier.requiredSize((spec.widthPx / 2f).dp, (spec.heightPx / 2f).dp)
                            if (mounted.value) {
                                Canvas(bounds.testTag("cached_$index").graphicsLayer {
                                    clip = true
                                    renderEffect = cached
                                }) { scene(if (index == 0) leftScene.intValue else 2) }
                            } else Box(bounds)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (index in 0..1) {
                            Canvas(Modifier.requiredSize((spec.widthPx / 2f).dp, (spec.heightPx / 2f).dp)
                                .testTag("fresh_$index").graphicsLayer {
                                    clip = true
                                    renderEffect = fresh[index]
                                }) { scene(if (index == 0) leftScene.intValue else 2) }
                        }
                    }
                }
            }
        }
        fun snapshot(tag: String) = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        fun assertFreshPixels() {
            for (index in 0..1) assertTrue("Cached node $index must match a fresh snapshot exactly",
                snapshot("cached_$index").sameAs(snapshot("fresh_$index")))
        }
        assertFreshPixels()
        val originalLeft = snapshot("cached_0")
        val originalRight = snapshot("cached_1")
        assertFalse("Two nodes sharing one effect retain different scenes", originalLeft.sameAs(originalRight))
        compose.runOnIdle { leftScene.intValue = 1 }
        assertFreshPixels()
        assertFalse("Changing a backdrop must change the cached effect output", originalLeft.sameAs(snapshot("cached_0")))
        assertTrue("A neighbouring backdrop remains independent", originalRight.sameAs(snapshot("cached_1")))
        val beforeRemount = snapshot("cached_0")
        val effectBeforeRemount = cache.getOrCreate(base)
        compose.runOnIdle { mounted.value = false }
        compose.waitForIdle()
        compose.runOnIdle { mounted.value = true }
        assertSame(effectBeforeRemount, cache.getOrCreate(base))
        assertTrue("Route-like removal/remount preserves the material", beforeRemount.sameAs(snapshot("cached_0")))
        assertFreshPixels()

        // Every actual changed specification is also compared with independent fresh
        // RenderEffects, detecting stale uniforms as well as stale captured pixels.
        for (spec in listOf(base.copy(widthPx = 332f), base.copy(heightPx = 144f),
            base.copy(density = 1.5f), base.copy(outsetPx = 20f),
            base.copy(radiusPx = 31f), base.copy(tintArgb = 0x42B94B08), base)) {
            compose.runOnIdle { specState.value = spec }
            assertFreshPixels()
        }
    }

    private fun DrawScope.scene(index: Int) {
        val background = when (index) { 0 -> Color(0xFF24568C); 1 -> Color(0xFFE38C35); else -> Color(0xFF286C45) }
        drawRect(background)
        for (y in 0 until size.height.toInt() step 11) {
            drawRect(Color.White.copy(alpha = 0.65f), Offset(0f, y.toFloat()), Size(size.width, 4f))
        }
        for (x in 0 until size.width.toInt() step 17) {
            drawRect(Color.Black.copy(alpha = 0.4f), Offset(x.toFloat(), 0f), Size(5f, size.height))
        }
    }

    /** Original measured uniform setup, independently exercising the new cache factory. */
    private fun originalUncachedEffect(spec: KinnoGlassEffectSpec): androidx.compose.ui.graphics.RenderEffect {
        val shader = RuntimeShader(KINNO_LIQUID_GLASS_SHADER)
        shader.setFloatUniform("resolution", spec.widthPx, spec.heightPx)
        shader.setFloatUniform("density", spec.density)
        shader.setFloatUniform("outset", spec.outsetPx)
        shader.setFloatUniform("cornerRadius", spec.radiusPx)
        shader.setColorUniform("glassTint", spec.tintArgb)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect()
    }
}
