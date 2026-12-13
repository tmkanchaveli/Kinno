package com.nuvio.tv.ui.screens.detail

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.nuvio.tv.ui.screens.home.HOME_STILL_ZOOM
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** A reference to the image and shade already being drawn by this Detail route. */
@Stable
internal class DetailArtworkScene(
    val shade: Bitmap,
    val ground: Color,
    val canPresent: () -> Boolean,
) {
    var artwork by mutableStateOf<Bitmap?>(null)
    var homeFraming by mutableStateOf(false)
    var origin by mutableStateOf(Offset.Zero)
    var viewport by mutableStateOf(IntSize.Zero)
    // One shader per Detail route. Nothing here holds a window or a full-screen capture.
    private var renderer: DetailLensRenderer? = null

    @RequiresApi(33)
    fun brush(bitmap: Bitmap, controlSize: Size, controlOrigin: Offset, density: Float,
              direction: LayoutDirection): ShaderBrush {
        val activeRenderer = renderer ?: DetailLensRenderer().also { renderer = it }
        return activeRenderer.update(this, bitmap, controlSize, controlOrigin, density, direction)
    }
}

internal val LocalDetailArtworkScene = compositionLocalOf<DetailArtworkScene?> { null }

@Composable
internal fun Modifier.detailArtworkRefraction(focused: Boolean): Modifier {
    val scene = LocalDetailArtworkScene.current ?: return this
    if (Build.VERSION.SDK_INT < 33) return this
    val active = focused && scene.artwork != null && scene.canPresent()
    var settled by remember(scene, active) { mutableStateOf(false) }
    LaunchedEffect(scene, active) {
        if (active) {
            delay(180)
            settled = true
        }
    }
    if (!settled) return this
    var position by remember { mutableStateOf<Offset?>(null) }
    return onGloballyPositioned { position = it.positionInRoot() }.drawWithCache {
        val bitmap = scene.artwork
        val location = position
        val viewport = scene.viewport
        if (bitmap == null || bitmap.isRecycled || location == null || viewport.width <= 0 ||
            viewport.height <= 0 || size.minDimension <= 0f) {
            onDrawBehind { }
        } else {
            val brush = scene.brush(bitmap, size, location, density, layoutDirection)
            val radius = CornerRadius(size.minDimension / 2f)
            onDrawBehind {
                if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                    drawRoundRect(brush, cornerRadius = radius)
                }
            }
        }
    }
}

@RequiresApi(33)
private class DetailLensRenderer {
    private val shader = RuntimeShader(DETAIL_CTA_LENS)
    private val brush = ShaderBrush(shader)
    private var previousImage: Bitmap? = null
    private var previousShade: Bitmap? = null

    fun update(scene: DetailArtworkScene, image: Bitmap, size: Size, controlOrigin: Offset,
               density: Float, direction: LayoutDirection): ShaderBrush {
        if (previousImage !== image) {
            shader.setInputShader("artwork", sampler(image))
            previousImage = image
        }
        if (previousShade !== scene.shade) {
            shader.setInputShader("shade", sampler(scene.shade))
            previousShade = scene.shade
        }
        val viewport = scene.viewport
        val sourceSize = Size(image.width.toFloat(), image.height.toFloat())
        val scale = ContentScale.Crop.computeScaleFactor(sourceSize,
            Size(viewport.width.toFloat(), viewport.height.toFloat()))
        val drawn = IntSize((sourceSize.width * scale.scaleX).roundToInt(),
            (sourceSize.height * scale.scaleY).roundToInt())
        val zoom = if (scene.homeFraming) HOME_STILL_ZOOM else 1f
        val aligned = if (scene.homeFraming) IntOffset.Zero else Alignment.TopEnd.align(drawn, viewport, direction)
        val relative = controlOrigin - scene.origin
        shader.setFloatUniform("lensSize", size.width, size.height)
        shader.setFloatUniform("pixelDensity", density)
        shader.setFloatUniform("controlOffset", relative.x, relative.y)
        shader.setFloatUniform("imageOffset", aligned.x.toFloat(), aligned.y.toFloat())
        shader.setFloatUniform("inverseScale", 1f / (scale.scaleX * zoom), 1f / (scale.scaleY * zoom))
        shader.setFloatUniform("shadeScale", scene.shade.width.toFloat() / viewport.width)
        shader.setColorUniform("ground", scene.ground.toArgb())
        return brush
    }

    private fun sampler(bitmap: Bitmap) = BitmapShader(bitmap, Shader.TileMode.CLAMP,
        Shader.TileMode.CLAMP).apply { setFilterMode(BitmapShader.FILTER_MODE_LINEAR) }
}

// Signed distance and outward normal for the CTA's actual capsule. The displacement
// field matches the supplied circular bezel profile, with one optical sample per texel.
internal const val DETAIL_CTA_LENS = """
    uniform shader artwork;
    uniform shader shade;
    layout(color) uniform half4 ground;
    uniform float2 lensSize;
    uniform float pixelDensity;
    uniform float2 controlOffset;
    uniform float2 imageOffset;
    uniform float2 inverseScale;
    uniform float shadeScale;

    half4 main(float2 p) {
        float radius = min(lensSize.x, lensSize.y) * 0.5;
        float2 radial = p - clamp(p, float2(radius), lensSize - radius);
        float dist = length(radial);
        float inside = radius - dist;
        float bezel = min(radius, 32.0 * pixelDensity);
        float depth = clamp(inside / bezel, 0.0, 1.0);
        float field = 1.0 - sqrt((2.0 - depth) * depth);
        float2 normal = radial / max(dist, 0.001);
        float2 at = controlOffset + p - normal * (18.0 * pixelDensity * field);
        half4 image = artwork.eval((at - imageOffset) * inverseScale);
        half4 scrim = shade.eval(float2(at.x * shadeScale, 1.0));
        half3 surface = image.rgb + ground.rgb * (1.0 - image.a);
        half3 scene = scrim.rgb + surface * (1.0 - scrim.a);
        // A small artwork sample over the opaque copper retains its tint and leaves the rim clear.
        half opacity = half(0.065 * smoothstep(0.0, pixelDensity, inside));
        return half4(scene * opacity, opacity);
    }
"""
