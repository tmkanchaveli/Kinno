package com.nuvio.tv.ui.theme

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Motion adapted from the user-supplied Nimbus UI Waterline by guglielmogiannattasio.it.
 * Geometry is in dp, independent of display density. No clock or rendering dependency:
 * callers advance only while isRunning, and read frame() in their draw phase.
 * Unlike the reference's perpetual ambient animation, this stops completely at rest.
 */
internal data class WaterlineBounds(val left: Float, val top: Float, val width: Float, val height: Float) {
    val centerX get() = left + width / 2f
    val centerY get() = top + height / 2f
    internal val usable get() = left.isFinite() && top.isFinite() && width.isFinite() &&
        height.isFinite() && width > 0f && height > 0f
}

internal data class WaterlineBlob(
    val centerX: Float, val centerY: Float, val halfLength: Float,
    val radius: Float, val scaleY: Float = 1f,
)
internal data class WaterlineRipple(val centerX: Float, val centerY: Float, val age: Float, val amplitude: Float)
internal data class WaterlineFrame(
    val targetBounds: WaterlineBounds,
    val blobs: List<WaterlineBlob>,
    val ripples: List<WaterlineRipple>,
    val timeSeconds: Float,
)

internal class KinnoWaterlineMotion {
    private data class Body(var x: Float = 0f, var velocity: Float = 0f)
    private data class Drop(var x: Float, var y: Float, var vx: Float, var vy: Float, var radius: Float, val spring: Float)
    private val bodies = arrayOf(Body(), Body())
    private val drops = mutableListOf<Drop>()
    private val ripples = mutableListOf<WaterlineRipple>()
    private var target = WaterlineBounds(0f, 0f, 1f, 1f)
    private var containerWidth = 1f
    private var initialized = false
    private var halfLength = 0f
    private var scaleY = 1f
    private var scaleVelocity = 0f
    private var lead = 0
    private var lagRemaining = 0f
    private var moving = false
    private var split = false
    private var time = 0f
    val isRunning get() = initialized && (moving || drops.isNotEmpty() || ripples.isNotEmpty())

    /** Returns whether another frame is needed. Initial layout and reduced motion snap. */
    fun setTarget(bounds: WaterlineBounds, containerWidth: Float, animate: Boolean = true): Boolean {
        if (!bounds.usable || !containerWidth.isFinite() || containerWidth <= 0f) return isRunning
        val width = min(bounds.width, containerWidth)
        val next = bounds.copy(left = bounds.left.coerceIn(0f, max(0f, containerWidth - width)), width = width)
        val changed = next != target || this.containerWidth != containerWidth
        target = next
        this.containerWidth = containerWidth
        if (!initialized || !animate) {
            initialized = true
            snap()
        } else if (changed) {
            lead = if (abs(target.centerX - bodies[0].x) <= abs(target.centerX - bodies[1].x)) 0 else 1
            lagRemaining = 0.070f
            moving = true
            split = false
        }
        return isRunning
    }

    /** Use when hidden, resized without animation, or reduced motion becomes enabled. */
    fun snap() {
        bodies.forEach { it.x = target.centerX; it.velocity = 0f }
        halfLength = targetHalfLength()
        scaleY = 1f
        scaleVelocity = 0f
        lagRemaining = 0f
        moving = false
        split = false
        drops.clear()
        ripples.clear()
    }

    fun step(deltaSeconds: Float): Boolean {
        if (!isRunning || !deltaSeconds.isFinite() || deltaSeconds <= 0f) return isRunning
        // The reference caps a delayed frame at 1/30 s; never integrate a background pause.
        val dt = min(deltaSeconds, 1f / 30f)
        time += dt
        halfLength += (targetHalfLength() - halfLength) * min(1f, dt * 12f)
        val radius = target.height / 2f
        var still = abs(targetHalfLength() - halfLength) <= 0.1f
        bodies.forEachIndexed { index, body ->
            val leading = index == lead
            val spring = if (leading) 210f else 72f
            val damping = if (leading) 25f else 13f
            val delay = if (!leading && lagRemaining > 0f) 0.08f else 1f
            body.velocity += (spring * (target.centerX - body.x) - damping * body.velocity) * dt * delay
            body.x += body.velocity * dt
            val inset = min(halfLength + radius, containerWidth / 2f)
            val upper = max(inset, containerWidth - inset)
            if (body.x < inset || body.x > upper) {
                scaleVelocity -= min(abs(body.velocity), 900f) * 0.0016f
                body.x = body.x.coerceIn(inset, upper)
                body.velocity *= -0.25f
            }
            if (abs(target.centerX - body.x) > 0.3f || abs(body.velocity) > 3f) still = false
        }
        lagRemaining = max(0f, lagRemaining - dt)
        val targetScale = 1f - 0.2f * min(abs(bodies[lead].velocity) / 1500f, 1f)
        scaleVelocity += (280f * (targetScale - scaleY) - 9f * scaleVelocity) * dt
        scaleY = (scaleY + scaleVelocity * dt).coerceIn(0.55f, 1.25f)
        if (abs(scaleY - 1f) > 0.002f || abs(scaleVelocity) > 0.02f) still = false
        val separation = abs(bodies[0].x - bodies[1].x)
        val thin = min(separation / max(2f * (targetHalfLength() + radius), 0.01f), 1f)
        if (!split && moving && separation - 2f * targetHalfLength() - 2f * radius * (1f - 0.3f * thin) > -6f) {
            split = true
            val tail = bodies[1 - lead]
            val head = bodies[lead]
            // Fixed seeds make the supplied small satellite scene reproducible in tests.
            listOf(0.30f, 0.50f, 0.72f).forEachIndexed { index, fraction ->
                drops += Drop(tail.x + (head.x - tail.x) * fraction, target.centerY + (index - 1) * 2f,
                    (tail.velocity + head.velocity) * 0.45f, (index - 1) * 20f, 7f - index * 0.75f, 90f + index * 30f)
            }
            while (drops.size > 4) drops.removeAt(0)
        }
        drops.forEach { drop ->
            drop.vx += (drop.spring * (target.centerX - drop.x) - 9f * drop.vx) * dt
            drop.vy += (90f * (target.centerY - drop.y) - 7f * drop.vy) * dt
            drop.x += drop.vx * dt
            drop.y += drop.vy * dt
            val inset = min(drop.radius, containerWidth / 2f)
            drop.x = drop.x.coerceIn(inset, max(inset, containerWidth - inset))
            val verticalRoom = max(0f, radius - drop.radius)
            drop.y = drop.y.coerceIn(target.centerY - verticalRoom, target.centerY + verticalRoom)
            if (abs(target.centerX - drop.x) < targetHalfLength() + radius * 0.5f) drop.radius -= dt * 26f
        }
        drops.removeAll { it.radius <= 0.6f }
        if (drops.isNotEmpty()) still = false
        if (moving && still) {
            moving = false
            bodies.forEach { it.x = target.centerX; it.velocity = 0f }
            halfLength = targetHalfLength()
            scaleY = 1f
            scaleVelocity = 0f
            ripples += WaterlineRipple(target.centerX, target.centerY, 0f, if (split) 1.2f else 0.7f)
            while (ripples.size > 6) ripples.removeAt(0)
        }
        for (index in ripples.indices) ripples[index] = ripples[index].copy(age = ripples[index].age + dt)
        ripples.removeAll { it.age >= 2.4f }
        return isRunning
    }

    fun frame(): WaterlineFrame {
        val radius = target.height / 2f
        val separation = abs(bodies[0].x - bodies[1].x)
        val thin = min(separation / max(2f * (halfLength + radius), 0.01f), 1f)
        val blobs = listOf(
            WaterlineBlob(bodies[lead].x, target.centerY, halfLength * (1f - 0.25f * thin), radius * (1f - 0.12f * thin), scaleY),
            WaterlineBlob(bodies[1 - lead].x, target.centerY, halfLength * (1f - 0.8f * thin), radius * (1f - 0.5f * thin), scaleY),
        ) + drops.map { WaterlineBlob(it.x, it.y, 0f, it.radius) }
        return WaterlineFrame(target, blobs, ripples.toList(), time)
    }

    private fun targetHalfLength() = max(0f, target.width / 2f - target.height / 2f)
}
