package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.PI

/** Translation uses logical units. Scale and clockwise rotation are about the group's center. */
data class MotionPose(
    val opacity: Double = 1.0, val x: Double = 0.0, val y: Double = 0.0,
    val scale: Double = 1.0, val rotationDegrees: Double = 0.0,
) {
    init {
        require(opacity in 0.0..1.0 && scale >= 0 && scale.toFloat().isFinite() && rotationDegrees.isFinite())
        require(x.toFloat().isFinite() && y.toFloat().isFinite())
    }
    internal val hidden get() = opacity <= 0.0 || scale < 1e-6

    internal fun around(box: Rect): Affine? {
        if (scale == 1.0 && rotationDegrees == 0.0) return null
        return Affine.translation(box.centerX, box.centerY) *
            Affine.rotation((rotationDegrees % 360) * PI / 180.0) * Affine.scale(scale) *
            Affine.translation(-box.centerX, -box.centerY)
    }

    companion object { val Identity = MotionPose() }
}

internal enum class Channel { ALPHA, X, Y, SCALE, ROTATION }
internal class Segment(val outside: Double, val spec: MotionSpec)

/** Add disjoint properties in parallel with +, or delay the second effect with [then]. */
class MotionEffect internal constructor(
    internal val entering: Boolean,
    private val parts: Map<Channel, Segment>,
) {
    val durationMs: Int = parts.values.maxOf { it.spec.durationMs }
    private val fallback = tween(durationMs)
    internal val outside = MotionPose(
        opacity = parts[Channel.ALPHA]?.outside ?: 1.0, x = parts[Channel.X]?.outside ?: 0.0,
        y = parts[Channel.Y]?.outside ?: 0.0, scale = parts[Channel.SCALE]?.outside ?: 1.0,
        rotationDegrees = parts[Channel.ROTATION]?.outside ?: 0.0,
    )

    operator fun plus(other: MotionEffect): MotionEffect {
        require(entering == other.entering) { "Combine enter effects with enter, exit with exit" }
        require(other.parts.keys.none { it in parts }) { "Use keyframes to animate a property more than once" }
        return MotionEffect(entering, parts + other.parts)
    }

    fun delayed(delayMs: Int) = MotionEffect(entering, parts.mapValues { (_, p) ->
        Segment(p.outside, p.spec.delayed(delayMs))
    })

    fun then(other: MotionEffect) = this + other.delayed(durationMs)

    /** Sample the same curve manually, including parallel and delayed segments. */
    fun at(progress: Double): MotionPose {
        require(progress in 0.0..1.0)
        return pose(progress * durationMs, if (entering) outside else MotionPose.Identity)
    }

    internal fun pose(elapsed: Double, from: MotionPose): MotionPose {
        fun channel(property: Channel, start: Double, rest: Double): Double {
            val part = parts[property]
            val end = if (entering) rest else part?.outside ?: start
            if (start == end) return end
            val spec = part?.spec ?: fallback
            if (elapsed >= spec.durationMs) return end
            return start + (end - start) * spec.fraction(elapsed, 0.0)
        }
        return MotionPose(
            channel(Channel.ALPHA, from.opacity, 1.0).coerceIn(0.0, 1.0),
            channel(Channel.X, from.x, 0.0), channel(Channel.Y, from.y, 0.0),
            channel(Channel.SCALE, from.scale, 1.0).coerceAtLeast(0.0),
            channel(Channel.ROTATION, from.rotationDegrees, 0.0),
        )
    }
}

private fun effect(enter: Boolean, channel: Channel, outside: Double, spec: MotionSpec) =
    MotionEffect(enter, mapOf(channel to Segment(outside, spec)))

fun fadeIn(durationMs: Int = 200) = fadeIn(tween(durationMs))
fun fadeOut(durationMs: Int = 150) = fadeOut(tween(durationMs))
fun fadeIn(spec: MotionSpec, from: Double = 0.0) = effect(true, Channel.ALPHA, from, spec)
fun fadeOut(spec: MotionSpec, to: Double = 0.0) = effect(false, Channel.ALPHA, to, spec)

fun slideIn(distance: Int, spec: MotionSpec = tween()) = slideIn(y = distance.toDouble(), spec = spec)
fun slideOut(distance: Int, spec: MotionSpec = tween()) = slideOut(y = distance.toDouble(), spec = spec)
fun slideIn(x: Double = 0.0, y: Double = 0.0, spec: MotionSpec = tween()) = slide(true, x, y, spec)
fun slideOut(x: Double = 0.0, y: Double = 0.0, spec: MotionSpec = tween()) = slide(false, x, y, spec)

private fun slide(enter: Boolean, x: Double, y: Double, spec: MotionSpec): MotionEffect {
    if (x == 0.0) return effect(enter, Channel.Y, y, spec)
    if (y == 0.0) return effect(enter, Channel.X, x, spec)
    return effect(enter, Channel.X, x, spec) + effect(enter, Channel.Y, y, spec)
}

fun scaleIn(from: Double = .92, spec: MotionSpec = tween()) = effect(true, Channel.SCALE, from, spec)
fun scaleOut(to: Double = .92, spec: MotionSpec = tween()) = effect(false, Channel.SCALE, to, spec)
fun rotateIn(degrees: Double = -8.0, spec: MotionSpec = tween()) = effect(true, Channel.ROTATION, degrees, spec)
fun rotateOut(degrees: Double = 8.0, spec: MotionSpec = tween()) = effect(false, Channel.ROTATION, degrees, spec)
