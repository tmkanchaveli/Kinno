package com.nuvio.tv.ui.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeArea
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive

/** A page's artwork/background sibling, never a source containing these glass surfaces. */
val LocalKinnoGlassBackdrop = compositionLocalOf<HazeState?> { null }

/** Keep the node attached without observing another page's changing capture while hidden. */
@Composable
internal fun rememberKinnoHazeState(hazeState: HazeState, active: Boolean): HazeState {
    val parkingState = remember { HazeState() }
    return if (active) hazeState else parkingState
}

internal val IgnoreKinnoHazeAreas: (HazeArea) -> Boolean = { false }

/** A hidden source retains its own capture, but is absent from the shared active state. */
@Composable
internal fun Modifier.kinnoHazeSource(hazeState: HazeState, active: Boolean = true): Modifier =
    hazeSource(rememberKinnoHazeState(hazeState, active))

/** Extend only a decorative source behind fixed chrome; retain its parent's measured space. */
@Composable
fun Modifier.kinnoBackdropSource(hazeState: HazeState, topInset: Dp = 0.dp, enabled: Boolean = true): Modifier =
    layout { measurable, constraints ->
        val inset = topInset.roundToPx().coerceAtLeast(0)
        val child = measurable.measure(constraints.offset(vertical = inset))
        layout(child.width, child.height - inset) { child.place(0, -inset) }
    }.kinnoHazeSource(hazeState, active = enabled)

/**
 * Decorative background only: compose sharp labels and focus rings as later siblings.
 * API 33+ lenses the actual Haze capture; older devices use a static translucent surface.
 * No time uniform, ticker, bitmap readback, or animated layout is involved.
 */
@Composable
fun KinnoLiquidGlassBackground(
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalKinnoGlassBackdrop.current,
    enabled: Boolean = true,
    cornerRadius: Dp = 24.dp,
    tint: Color = Color(0xFFD9E2EA).copy(alpha = 0.08f),
) {
    val materialActive = LocalPrimaryPageActive.current
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        enabled && hazeState?.blurEnabled == true
    ) {
        RefractedKinnoGlass(modifier, hazeState, cornerRadius, tint, active = materialActive)
    } else if (!materialActive) {
        Box(modifier)
    } else {
        Box(modifier.staticKinnoGlass(cornerRadius, tint))
    }
}

/**
 * Procedural Waterline-style surface lighting for overlays above a separate SurfaceView.
 * This reflects light only; it does not capture, blur, or refract the video underneath.
 */
@Composable
fun KinnoLiquidReflectionBackground(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    tint: Color = Color(0xFF10161D).copy(alpha = 0.72f),
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ProceduralKinnoReflection(modifier, cornerRadius, tint)
    } else {
        Box(modifier.drawWithCache {
            val radius = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
            onDrawBehind { drawRoundRect(tint, cornerRadius = CornerRadius(radius)) }
        })
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun ProceduralKinnoReflection(modifier: Modifier, cornerRadius: Dp, tint: Color) {
    val shader = remember { RuntimeShader(KINNO_LIQUID_REFLECTION_SHADER) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Box(modifier.drawWithCache {
        shader.setFloatUniform("resolution", size.width, size.height)
        shader.setFloatUniform("density", density)
        shader.setFloatUniform("outset", 0f)
        shader.setFloatUniform("cornerRadius", cornerRadius.toPx())
        shader.setColorUniform("glassTint", tint.toArgb())
        onDrawBehind { drawRect(brush) }
    })
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@OptIn(ExperimentalHazeApi::class)
@Composable
private fun RefractedKinnoGlass(
    modifier: Modifier,
    hazeState: HazeState,
    cornerRadius: Dp,
    tint: Color,
    active: Boolean,
) {
    val participatingState = rememberKinnoHazeState(hazeState, active)
    Box(
        modifier
            // Bound final output to the visible lens, separately from its larger
            // input capture. Nested pills must not paint their sampling rectangle.
            .clip(RoundedCornerShape(cornerRadius))
            // Extra capture samples surround the lens without changing its measured hit area.
            .layout { measurable, constraints ->
                val outset = GLASS_CAPTURE_OUTSET.roundToPx()
                val child = measurable.measure(constraints.offset(outset * 2, outset * 2))
                layout(child.width - outset * 2, child.height - outset * 2) {
                    child.place(-outset, -outset)
                }
            }
            .graphicsLayer {
                // RuntimeShader has unbounded inferred output; cap its GPU target to
                // this lens plus the existing capture margin, not the whole viewport.
                clip = true
                // Keep immutable measured snapshots across route disposal. The effect
                // receives this layer's current Haze pixels on every draw, not cached art.
                renderEffect = KinnoStaticGlassEffects.getOrCreate(KinnoGlassEffectSpec(
                    widthPx = size.width, heightPx = size.height, density = density,
                    outsetPx = GLASS_CAPTURE_OUTSET.toPx(), radiusPx = cornerRadius.toPx(),
                    tintArgb = tint.toArgb(),
                ))
            }
            .hazeEffect(state = participatingState) {
                canDrawArea = if (active) null else IgnoreKinnoHazeAreas
                // Haze keeps the captured scene at zero radius without a Gaussian
                // preblur; the outer RuntimeShader supplies the actual lens effect.
                blurRadius = 0.dp
                backgroundColor = Color(0xFF10161D)
                tints = listOf(HazeTint(Color.Transparent))
                noiseFactor = 0f
            },
    )
}

private val GLASS_CAPTURE_OUTSET = 12.dp

private fun Modifier.staticKinnoGlass(radius: Dp, tint: Color): Modifier = drawWithCache {
    val edgeWidth = 0.75.dp.toPx()
    val radiusPx = radius.toPx().coerceAtMost(size.minDimension / 2f)
    val edge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.06f)))
    onDrawBehind {
        drawRoundRect(Color(0xFF17202A).copy(alpha = 0.88f), cornerRadius = CornerRadius(radiusPx))
        drawRoundRect(tint, cornerRadius = CornerRadius(radiusPx))
        drawRoundRect(
            brush = edge,
            topLeft = Offset(edgeWidth / 2f, edgeWidth / 2f),
            size = Size((size.width - edgeWidth).coerceAtLeast(0f), (size.height - edgeWidth).coerceAtLeast(0f)),
            cornerRadius = CornerRadius((radiusPx - edgeWidth / 2f).coerceAtLeast(0f)),
            style = Stroke(edgeWidth),
        )
    }
}

/**
 * Native adaptation of the user-supplied Waterline rounded SDF/lens height/normal/light model
 * (credited there to guglielmogiannattasio.it). Unlike its surface-light-only fragment, this
 * samples and deforms the real backdrop. GlassEffect's displacement idea informs the bounded
 * chromatic edge; its turbulence, moving scene and hover sizing are deliberately not imported.
 */
private const val KINNO_LIQUID_GEOMETRY = """
uniform float2 resolution;
uniform float density;
uniform float outset;
uniform float cornerRadius;
layout(color) uniform half4 glassTint;

float roundedDistance(float2 p) {
    float2 halfSize = max((resolution * 0.5 - outset) / density, float2(0.5));
    float radius = min(cornerRadius / density, min(halfSize.x, halfSize.y));
    float2 q = abs(p - resolution * 0.5 / density) - halfSize + radius;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
}

float lensHeight(float2 p) {
    float width = min((resolution.y - 2.0 * outset) / density * 0.36, 18.0);
    float t = clamp(-roundedDistance(p) / max(width, 1.0), 0.0, 1.0);
    return sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0)) * 2.4;
}
"""

internal const val KINNO_LIQUID_GLASS_SHADER = "uniform shader backdrop;\n" + KINNO_LIQUID_GEOMETRY + """
half4 main(float2 position) {
    float2 p = position / density;
    float distance = roundedDistance(p);
    float coverage = 1.0 - smoothstep(-0.6 / density, 0.6 / density, distance);
    if (coverage <= 0.0) return half4(0.0);

    // The rounded SDF is 1-Lipschitz. Beyond lens width + the 1dp normal
    // sample offset, all three heights equal 2.4: normal=(0,0,1), bend=0,
    // and RGB samples coincide. At depth >=9dp both reflection bands are
    // zero too. Keep the same half arithmetic and coverage; only skip work.
    float lensWidth = max(min((resolution.y - 2.0 * outset) / density * 0.36, 18.0), 1.0);
    if (distance <= -max(lensWidth + 1.0, 9.0)) {
        half3 refracted = backdrop.eval(clamp(position, float2(0.5), resolution - 0.5)).rgb;
        half peak = max(refracted.r, max(refracted.g, refracted.b));
        half3 transmitted = refracted / (half(1.0) + peak * half(1.6));
        half3 material = mix(transmitted, glassTint.rgb, glassTint.a);
        return half4(material * half(coverage), half(coverage));
    }

    float h = lensHeight(p);
    float3 normal = normalize(float3(
        h - lensHeight(p + float2(1.0, 0.0)),
        h - lensHeight(p + float2(0.0, 1.0)), 1.0));
    // A stationary optical lens: actual scene coordinates bend inward at its curved edge.
    float2 bend = -normal.xy * (7.0 + h) * density;
    float2 sampleAt = clamp(position + bend, float2(0.5), resolution - 0.5);
    half4 scene = backdrop.eval(sampleAt);
    float fresnel = clamp((1.0 - normal.z) * 4.0, 0.0, 1.0);
    float2 separation = normal.xy * 0.55 * density;
    half red = backdrop.eval(clamp(sampleAt + separation, float2(0.5), resolution - 0.5)).r;
    half blue = backdrop.eval(clamp(sampleAt - separation, float2(0.5), resolution - 0.5)).b;
    half3 refracted = half3(red, scene.g, blue);

    float3 view = float3(0.0, 0.0, 1.0);
    float keyLight = pow(max(dot(reflect(-normalize(float3(-0.45, -0.8, 0.85)), normal), view), 0.0), 70.0);
    float lowerLight = pow(max(dot(reflect(-normalize(float3(0.6, 0.75, 0.7)), normal), view), 0.0), 22.0) * 0.3;
    float rim = 1.0 - smoothstep(0.0, 1.25, -distance);
    float curvedBand = 1.0 - smoothstep(5.0, 9.0, -distance);
    float directionalBevel = max(dot(normal.xy, normalize(float2(-0.45, -0.8))), 0.0);
    float reflection = clamp((keyLight * 0.85 + lowerLight * 0.65) * curvedBand
        + rim * (0.12 + fresnel * 0.24 + directionalBevel * 0.30), 0.0, 0.68);
    // Preserve scene hue/detail but compress bright captures behind small ivory labels.
    // White becomes ~0.385 before tint; the bright optical reflection stays at the rim.
    half peak = max(refracted.r, max(refracted.g, refracted.b));
    half3 transmitted = refracted / (half(1.0) + peak * half(1.6));
    half3 material = mix(transmitted, glassTint.rgb, glassTint.a);
    material = mix(material, half3(1.0, 0.97, 0.91), half(reflection));
    return half4(material * half(coverage), half(coverage));
}
"""

internal const val KINNO_LIQUID_REFLECTION_SHADER = KINNO_LIQUID_GEOMETRY + """
half4 main(float2 position) {
    float2 p = position / density;
    float distance = roundedDistance(p);
    float coverage = 1.0 - smoothstep(-0.6 / density, 0.6 / density, distance);
    if (coverage <= 0.0) return half4(0.0);
    float h = lensHeight(p);
    float3 normal = normalize(float3(
        h - lensHeight(p + float2(1.0, 0.0)),
        h - lensHeight(p + float2(0.0, 1.0)), 1.0));
    float3 view = float3(0.0, 0.0, 1.0);
    float keyLight = pow(max(dot(reflect(-normalize(float3(-0.45, -0.8, 0.85)), normal), view), 0.0), 70.0);
    float lowerLight = pow(max(dot(reflect(-normalize(float3(0.6, 0.75, 0.7)), normal), view), 0.0), 22.0) * 0.3;
    float fresnel = clamp((1.0 - normal.z) * 4.0, 0.0, 1.0);
    float rim = 1.0 - smoothstep(0.0, 1.25, -distance);
    float curvedBand = 1.0 - smoothstep(5.0, 9.0, -distance);
    float directionalBevel = max(dot(normal.xy, normalize(float2(-0.45, -0.8))), 0.0);
    half reflection = half(clamp((keyLight * 0.85 + lowerLight * 0.65) * curvedBand
        + rim * (0.12 + fresnel * 0.24 + directionalBevel * 0.30), 0.0, 0.68));
    half alpha = glassTint.a + reflection * (half(1.0) - glassTint.a);
    half3 color = glassTint.rgb * glassTint.a * (half(1.0) - reflection)
        + half3(1.0, 0.97, 0.91) * reflection;
    return half4(color * half(coverage), alpha * half(coverage));
}
"""
