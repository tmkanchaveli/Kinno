package com.nuvio.tv.ui.theme

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/** Every measured shader uniform, without rounding or a reference to the captured scene. */
internal data class KinnoGlassEffectSpec(
    val widthPx: Float,
    val heightPx: Float,
    val density: Float,
    val outsetPx: Float,
    val radiusPx: Float,
    val tintArgb: Int,
) {
    val isUsable: Boolean
        get() = widthPx.isFinite() && widthPx > 0f && heightPx.isFinite() && heightPx > 0f &&
            density.isFinite() && density > 0f && outsetPx.isFinite() && outsetPx >= 0f &&
            radiusPx.isFinite() && radiusPx >= 0f
}

/**
 * RenderEffect owns an immutable uniform snapshot. Android binds each RenderNode's
 * current pixels to `backdrop` when it draws; this cache contains no captured image,
 * HazeState, Context or mutable RuntimeShader. Eviction drops only our reference.
 */
@RequiresApi(33)
internal class KinnoGlassEffectCache(private val maxEntries: Int = 48) {
    init { require(maxEntries > 0) }

    private val effects = LinkedHashMap<KinnoGlassEffectSpec, RenderEffect>(maxEntries, 0.75f, true)

    @Synchronized
    fun getOrCreate(spec: KinnoGlassEffectSpec): RenderEffect? {
        // The graphics layer may be visited before layout. Never retain a zero-size
        // snapshot that could be reused after the real measured geometry arrives.
        if (!spec.isUsable) return null
        effects[spec]?.let { return it }
        val effect = createKinnoGlassEffect(spec)
        effects[spec] = effect
        if (effects.size > maxEntries) {
            val oldest = effects.entries.iterator()
            oldest.next()
            oldest.remove()
        }
        return effect
    }

    @Synchronized
    internal fun cachedEntryCount(): Int = effects.size
}

@RequiresApi(33)
private fun createKinnoGlassEffect(spec: KinnoGlassEffectSpec): RenderEffect {
    require(spec.isUsable)
    val shader = RuntimeShader(KINNO_LIQUID_GLASS_SHADER)
    shader.setFloatUniform("resolution", spec.widthPx, spec.heightPx)
    shader.setFloatUniform("density", spec.density)
    shader.setFloatUniform("outset", spec.outsetPx)
    shader.setFloatUniform("cornerRadius", spec.radiusPx)
    shader.setColorUniform("glassTint", spec.tintArgb)
    return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect()
}

/** Small process cache survives route disposal; only final native effect snapshots survive. */
@RequiresApi(33)
internal object KinnoStaticGlassEffects {
    private val cache = KinnoGlassEffectCache()
    fun getOrCreate(spec: KinnoGlassEffectSpec): RenderEffect? = cache.getOrCreate(spec)
}
