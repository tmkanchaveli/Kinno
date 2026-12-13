package com.nuvio.tv.ui.theme

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive

/**
 * One fixed-size decorative rail layer. Bounds are dp relative to that layer;
 * foreground tabs, focus rings and hit areas remain separate unchanged siblings.
 */
@Composable
internal fun KinnoWaterlineIndicator(
    targetBounds: WaterlineBounds?,
    containerWidth: Float,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalKinnoGlassBackdrop.current,
    animate: Boolean = true,
    tint: Color = Color(0xFFB94B08).copy(alpha = 0.22f),
) {
    val pageActive = LocalPrimaryPageActive.current
    val motion = remember { KinnoWaterlineMotion() }
    val frame = remember { mutableStateOf<WaterlineFrame?>(null) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val localDensity = LocalDensity.current
    val native = Build.VERSION.SDK_INT >= 33 && hazeState?.blurEnabled == true
    val previousSize = remember { FloatArray(4) }
    LaunchedEffect(targetBounds, containerWidth, animate, native, pageActive, lifecycleState, localDensity.density, localDensity.fontScale) {
        val target = targetBounds ?: run {
            motion.snap(); frame.value = null; previousSize.fill(0f)
            return@LaunchedEffect
        }
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val canAnimate = pageActive && animate && native && lifecycleState == Lifecycle.State.RESUMED && scale > 0f &&
            previousSize[0] == containerWidth && previousSize[1] == target.height &&
            previousSize[2] == localDensity.density && previousSize[3] == localDensity.fontScale
        previousSize[0] = containerWidth; previousSize[1] = target.height
        previousSize[2] = localDensity.density; previousSize[3] = localDensity.fontScale
        motion.setTarget(target, containerWidth, animate = canAnimate)
        frame.value = motion.frame()
        var previousNanos = 0L
        while (isActive && pageActive && motion.isRunning) {
            withFrameNanos { nanos ->
                if (previousNanos != 0L) motion.step((nanos - previousNanos) / 1_000_000_000f / scale.coerceAtLeast(0.01f))
                previousNanos = nanos
                frame.value = motion.frame()
            }
        }
    }
    if (native) {
        NativeWaterlineIndicator(modifier, checkNotNull(hazeState), { frame.value }, tint, active = pageActive)
    } else {
        // Older platforms keep a static selected shape; no simulated backdrop claim.
        Box(modifier.drawWithCache {
            onDrawBehind {
                frame.value?.targetBounds?.let { bounds ->
                    drawRoundRect(Color(0xFF663015), Offset(bounds.left * density, bounds.top * density),
                        Size(bounds.width * density, bounds.height * density), CornerRadius(bounds.height * density / 2f))
                }
            }
        })
    }
}

@RequiresApi(33)
@OptIn(ExperimentalHazeApi::class)
@Composable
internal fun NativeWaterlineIndicator(
    modifier: Modifier, hazeState: HazeState, frame: () -> WaterlineFrame?, tint: Color,
    active: Boolean = true,
) {
    val participatingState = rememberKinnoHazeState(hazeState, active)
    val shader = remember { RuntimeShader(KINNO_WATERLINE_SHADER) }
    val blobs = remember { FloatArray(24) }
    val scales = remember { FloatArray(6) { 1f } }
    val ripples = remember { FloatArray(24) }
    Box(modifier.clip(RoundedCornerShape(24.dp))
        .layout { measurable, constraints ->
            val outset = 12.dp.roundToPx()
            val child = measurable.measure(constraints.offset(outset * 2, outset * 2))
            layout(child.width - outset * 2, child.height - outset * 2) { child.place(-outset, -outset) }
        }
        .graphicsLayer {
            clip = true
            val current = frame()
            alpha = if (current == null) 0f else 1f
            if (current != null) {
                blobs.fill(0f); scales.fill(1f); ripples.fill(0f)
                current.blobs.take(6).forEachIndexed { index, blob ->
                    val offset = index * 4
                    blobs[offset] = blob.centerX; blobs[offset + 1] = blob.centerY
                    blobs[offset + 2] = blob.halfLength; blobs[offset + 3] = blob.radius
                    scales[index] = blob.scaleY
                }
                current.ripples.take(6).forEachIndexed { index, ripple ->
                    val offset = index * 4
                    ripples[offset] = ripple.centerX; ripples[offset + 1] = ripple.centerY
                    ripples[offset + 2] = ripple.age; ripples[offset + 3] = ripple.amplitude
                }
                shader.setFloatUniform("resolution", size.width, size.height)
                shader.setFloatUniform("density", density)
                shader.setFloatUniform("outset", 12.dp.toPx())
                shader.setFloatUniform("blobs", blobs)
                shader.setFloatUniform("scales", scales)
                shader.setFloatUniform("ripples", ripples)
                shader.setFloatUniform("railPulse", if (current.ripples.isEmpty()) 0f else 1f)
                shader.setColorUniform("glassTint", tint.toArgb())
                // Snapshot measured geometry and the current spring frame together.
                renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect()
            }
        }
        .hazeEffect(participatingState) {
            canDrawArea = if (active) null else IgnoreKinnoHazeAreas
            blurRadius = 0.dp
            backgroundColor = Color(0xFF10161D)
            tints = listOf(HazeTint(Color.Transparent))
            noiseFactor = 0f
        })
}

/** Waterline's capsule union, finite-difference normal, lead/tail lens and landing waves. */
internal const val KINNO_WATERLINE_SHADER = """
uniform shader backdrop;
uniform float2 resolution;
uniform float density;
uniform float outset;
uniform float4 blobs[6];
uniform float scales[6];
uniform float4 ripples[6];
uniform float railPulse;
layout(color) uniform half4 glassTint;

float smoothUnion(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}
float capsuleDistance(float2 p, float4 blob, float scaleY) {
    p -= blob.xy;
    p.y /= max(scaleY, 0.1);
    p.x = max(abs(p.x) - blob.z, 0.0);
    return (length(p) - blob.w) * min(1.0, scaleY);
}
float dropDistance(float2 p) {
    float d = 10000.0;
    for (int i = 0; i < 6; i++) {
        if (blobs[i].w > 0.5) {
            float next = capsuleDistance(p, blobs[i], scales[i]);
            // Coincident head/tail are one settled capsule, not an inflated union.
            float k = i == 1 ? min(13.0, length(blobs[0].xy - blobs[1].xy) * 0.5) : 13.0;
            d = k < 0.001 ? min(d, next) : smoothUnion(d, next, k);
        }
    }
    return d;
}
float railDistance(float2 p) {
    float2 halfSize = max((resolution - 2.0 * outset) / (2.0 * density), float2(0.5));
    float radius = min(halfSize.x, halfSize.y);
    float2 q = abs(p - halfSize) - halfSize + radius;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
}
float lens(float d, float width) {
    float t = clamp(-d / max(width, 0.1), 0.0, 1.0);
    return sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));
}
float waves(float2 p) {
    float wave = 0.0;
    for (int i = 0; i < 6; i++) {
        float4 ripple = ripples[i];
        if (ripple.w > 0.0) {
            float x = length(p - ripple.xy) - ripple.z * 240.0;
            wave += ripple.w * exp(-ripple.z * 1.7) * sin(x * 0.3) * exp(-x * x / 700.0);
        }
    }
    return wave;
}
float heightAt(float2 p) {
    float rail = railDistance(p);
    float railHeight = (resolution.y - 2.0 * outset) / density;
    return lens(rail, railHeight * 0.36) * 2.4 + lens(dropDistance(p), 11.0) * 7.5
        + waves(p) * smoothstep(0.0, 7.0, -rail);
}
half4 main(float2 position) {
    float2 p = (position - outset) / density;
    float distance = dropDistance(p);
    float coverage = (1.0 - smoothstep(-0.6 / density, 0.6 / density, distance))
        * (1.0 - smoothstep(-0.6 / density, 0.6 / density, railDistance(p)));
    float pulseAlpha = 0.0;
    if (railPulse > 0.0) {
        float railCoverage = 1.0 - smoothstep(-0.6 / density, 0.6 / density, railDistance(p));
        float outsideDrop = smoothstep(-0.6 / density, 0.6 / density, distance);
        float centerY = (resolution.y - 2.0 * outset) / (2.0 * density);
        // Carry the supplied landing wave along the uncovered glass edge. Keep
        // the label band and existing selected-drop material unchanged.
        float edgeBand = smoothstep(12.0, 15.0, abs(p.y - centerY));
        float pulseMask = railCoverage * outsideDrop * edgeBand;
        if (pulseMask > 0.0) {
            pulseAlpha = pulseMask * clamp(max(waves(p), 0.0) * 0.48, 0.0, 0.22);
        }
    }
    half4 pulse = half4(half3(1.0, 0.97, 0.91) * half(pulseAlpha), half(pulseAlpha));
    if (coverage <= 0.0) return pulse;
    // Both distance fields are 1-Lipschitz. One dp beyond their lens widths,
    // the three height samples coincide and the normal is exactly (0,0,1).
    // With no landing wave, the interior has no bend, separation or reflection.
    // Keep the same half arithmetic; only the curved border needs the full lens.
    float railLensWidth = (resolution.y - 2.0 * outset) / density * 0.36;
    if (railPulse <= 0.0 && distance <= -12.0 && railDistance(p) <= -(railLensWidth + 1.0)) {
        half3 refracted = backdrop.eval(clamp(position, float2(0.5), resolution - 0.5)).rgb;
        half peak = max(refracted.r, max(refracted.g, refracted.b));
        half3 material = mix(refracted / (half(1.0) + peak * half(1.6)), glassTint.rgb, glassTint.a);
        return half4(material * half(coverage), half(coverage));
    }
    float h = heightAt(p);
    float3 normal = normalize(float3(h - heightAt(p + float2(1.0, 0.0)),
        h - heightAt(p + float2(0.0, 1.0)), 1.0));
    float2 sampleAt = clamp(position - normal.xy * (7.0 + h) * density, float2(0.5), resolution - 0.5);
    half4 scene = backdrop.eval(sampleAt);
    float2 separation = normal.xy * 0.55 * density;
    half3 refracted = half3(backdrop.eval(clamp(sampleAt + separation, float2(0.5), resolution - 0.5)).r,
        scene.g, backdrop.eval(clamp(sampleAt - separation, float2(0.5), resolution - 0.5)).b);
    half peak = max(refracted.r, max(refracted.g, refracted.b));
    half3 material = mix(refracted / (half(1.0) + peak * half(1.6)), glassTint.rgb, glassTint.a);
    float keyLight = pow(max(dot(reflect(-normalize(float3(-0.45, -0.8, 0.85)), normal), float3(0.0, 0.0, 1.0)), 0.0), 70.0);
    float lowerLight = pow(max(dot(reflect(-normalize(float3(0.6, 0.75, 0.7)), normal), float3(0.0, 0.0, 1.0)), 0.0), 22.0) * 0.3;
    float fresnel = clamp((1.0 - normal.z) * 4.0, 0.0, 1.0);
    float rim = 1.0 - smoothstep(0.0, 1.25, -distance);
    float band = 1.0 - smoothstep(5.0, 9.0, -distance);
    float bevel = max(dot(normal.xy, normalize(float2(-0.45, -0.8))), 0.0);
    float reflection = clamp((keyLight * 0.85 + lowerLight * 0.65) * band
        + rim * (0.12 + fresnel * 0.24 + bevel * 0.30), 0.0, 0.68);
    // A travelling vertical bevel must not brighten the sharp foreground glyphs.
    float railCenterY = (resolution.y - 2.0 * outset) / (2.0 * density);
    reflection *= smoothstep(12.0, 15.0, abs(p.y - railCenterY));
    material = mix(material, half3(1.0, 0.97, 0.91), half(reflection));
    // This is a transparent highlight, not another captured/darkened base.
    // With no ripple the old drop output is bit-for-bit unchanged.
    return half4(material * half(coverage), half(coverage)) + pulse;
}
"""
