package io.github.hshevin.marki.design

import kotlin.math.*
import kotlin.time.TimeSource

/** Monotonic milliseconds. Supply a controllable implementation for deterministic playback. */
fun interface MotionClock {
    fun nowMillis(): Long

    companion object {
        private val start = TimeSource.Monotonic.markNow()
        val System = MotionClock { start.elapsedNow().inWholeMilliseconds }
    }
}

/** The input is normalized time. A finite result may overshoot. */
fun interface Easing {
    fun transform(fraction: Double): Double

    companion object {
        val Linear = Easing { it }
        val Smooth = Easing { it * it * (3.0 - 2.0 * it) }
        val EaseOut = Easing { 1.0 - (1.0 - it).pow(3) }
    }
}

/** CSS-style timing curve. Invert the time axis before sampling the value axis. */
fun cubicBezier(x1: Double, y1: Double, x2: Double, y2: Double): Easing {
    require(x1 in 0.0..1.0 && x2 in 0.0..1.0 && y1.isFinite() && y2.isFinite())
    fun axis(t: Double, a: Double, b: Double): Double {
        val u = 1 - t
        return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t
    }
    return Easing { time ->
        when {
            time <= 0 -> 0.0
            time >= 1 -> 1.0
            else -> {
                var lo = 0.0
                var hi = 1.0
                repeat(28) {
                    val mid = (lo + hi) * .5
                    if (axis(mid, x1, x2) < time) lo = mid else hi = mid
                }
                axis((lo + hi) * .5, y1, y2)
            }
        }
    }
}

/** A finite timing function with exact endpoints. Time is measured from the start of this run. */
class MotionSpec internal constructor(
    val durationMs: Int,
    private val sample: (millis: Double, initialVelocity: Double) -> Double,
) {
    init { require(durationMs >= 0) { "Duration must be nonnegative" } }

    fun progress(elapsedMs: Long): Double = fraction(elapsedMs.toDouble(), 0.0)

    internal fun fraction(ms: Double, initialVelocity: Double): Double = when {
        ms < 0 -> 0.0
        ms >= durationMs -> 1.0
        ms == 0.0 -> 0.0
        else -> sample(ms, initialVelocity).also { require(it.isFinite()) { "Non-finite motion progress" } }
    }

    internal fun speed(ms: Double, velocity: Double): Double {
        if (ms < 0.0 || ms >= durationMs) return 0.0
        val before = max(0.0, ms - .01)
        val after = min(durationMs.toDouble(), ms + .01)
        return (fraction(after, velocity) - fraction(before, velocity)) * 1000 / (after - before)
    }

    fun delayed(delayMs: Int): MotionSpec {
        require(delayMs in 0..(Int.MAX_VALUE - durationMs))
        return if (delayMs == 0) this else MotionSpec(durationMs + delayMs) { time, _ ->
            fraction(time - delayMs, 0.0)
        }
    }
}

fun tween(durationMs: Int = 200, easing: Easing = Easing.Smooth) =
    MotionSpec(durationMs) { time, _ -> easing.transform(time / durationMs) }

/** Unit mass. Stiffness is in s⁻². A retargeted spring carries its instantaneous velocity. */
fun spring(stiffness: Double = 250.0, dampingRatio: Double = .78, durationMs: Int = 650): MotionSpec {
    require(stiffness.isFinite() && stiffness > 0 && dampingRatio.isFinite() && dampingRatio >= 0)
    val w = sqrt(stiffness)
    val d = dampingRatio * w
    return MotionSpec(durationMs) { millis, velocity ->
        val t = millis / 1000
        when {
            abs(dampingRatio - 1) < 1e-6 -> 1 + (-1 + (velocity - w) * t) * exp(-w * t)
            dampingRatio < 1 -> {
                val b = w * sqrt(1 - dampingRatio * dampingRatio)
                1 + exp(-d * t) * (-cos(b * t) + (velocity - d) * sin(b * t) / b)
            }
            else -> {
                val b = w * sqrt(dampingRatio * dampingRatio - 1)
                val slow = -stiffness / (d + b)
                val fast = -d - b
                val a = (velocity + fast) / (slow - fast)
                1 + a * exp(slow * t) + (-1 - a) * exp(fast * t)
            }
        }
    }
}

/** Exponentially decaying speed normalized to a supplied destination. See [MotionValue.fling]. */
fun inertia(friction: Double = 6.0, durationMs: Int = 1000): MotionSpec {
    require(friction.isFinite() && friction > 0)
    val distance = -expm1(-friction * (durationMs / 1000.0))
    return MotionSpec(durationMs) { millis, _ -> -expm1(-friction * (millis / 1000)) / distance }
}

data class Keyframe(val timeMs: Int, val value: Double, val easing: Easing = Easing.Linear)

/** [Keyframe.easing] describes the interval from that frame to the next one. */
fun keyframes(vararg frames: Keyframe): MotionSpec {
    val points = frames.copyOf()
    require(points.size >= 2 && points.first().timeMs == 0 && points.first().value == 0.0 &&
        points.last().value == 1.0 && points.all { it.value.isFinite() } &&
        (1..points.lastIndex).all { points[it].timeMs > points[it - 1].timeMs }) {
        "Keyframes start at (0, 0), end at 1 and require strictly increasing times"
    }
    return MotionSpec(points.last().timeMs) { millis, _ ->
        var lo = 0
        var hi = points.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (points[mid].timeMs > millis) hi = mid else lo = mid
        }
        val a = points[lo]
        val b = points[hi]
        if (millis == a.timeMs.toDouble()) a.value
        else a.value + (b.value - a.value) * a.easing.transform((millis - a.timeMs) / (b.timeMs - a.timeMs))
    }
}
