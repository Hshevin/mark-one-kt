package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.*
import kotlin.test.*

class TimingTest {
    @Test fun curvesHaveExactEndpointsDecayAndMonotonicTime() {
        val linear = tween(400, Easing.Linear)
        assertEquals(0.0, linear.progress(-1))
        assertEquals(.25, linear.progress(100))
        assertEquals(1.0, linear.progress(Long.MAX_VALUE))
        assertEquals(1.0, tween(0).progress(0))
        assertEquals(.75, linear.delayed(50).progress(350))
        val ease = cubicBezier(.42, 0.0, .58, 1.0)
        assertEquals(.5, ease.transform(.5), 1e-7)
        assertTrue(ease.transform(.2) < .2)
        assertEquals(.4, cubicBezier(0.0, 0.0, 1.0, 1.0).transform(.4), 1e-7)
        for (ratio in listOf(.1, 1.0, 2.5)) {
            val curve = spring(100.0, ratio, 1500)
            assertEquals(0.0, curve.progress(0))
            assertEquals(1.0, curve.progress(1500))
            assertTrue(curve.progress(80) in .01..1.0)
            if (ratio < 1) assertTrue(curve.progress(300) > 1.0)
            else assertTrue(curve.progress(300) < 1.0)
        }
        val steps = keyframes(Keyframe(0, 0.0), Keyframe(40, 1.25), Keyframe(160, 1.0))
        assertEquals(.625, steps.progress(20))
        assertEquals(1.25, steps.progress(40))
        assertEquals(1.125, steps.progress(100))
        assertFailsWith<IllegalArgumentException> { tween(-1) }
        assertFailsWith<IllegalArgumentException> { keyframes(Keyframe(0, 0.0), Keyframe(0, 1.0)) }
        assertFailsWith<IllegalArgumentException> { inertia(0.0) }
        assertFailsWith<IllegalArgumentException> { spring(Double.NaN) }
        assertFailsWith<IllegalArgumentException> { cubicBezier(2.0, .1, .6, .2) }
        assertFailsWith<IllegalArgumentException> { linear.delayed(Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { tween(80, Easing { Double.NaN }).progress(40) }
    }

    @Test fun playbackCanStopContinueReverseAndFlingFromTheCurrentPosition() {
        var time = 0L
        val value = MotionValue(10.0, MotionClock { time })
        value.animateTo(50.0, tween(200, Easing.Linear))
        time = 50L
        assertEquals(20.0, value.value)
        assertEquals(200.0, value.velocity, .01)
        value.cancel()
        time = 1050
        assertEquals(20.0, value.value)
        assertFalse(value.running)
        value.resume()
        time += 50
        assertEquals(30.0, value.value)
        value.reverse()
        assertEquals(30.0, value.value)
        time += 100
        assertEquals(20.0, value.value)
        value.reverse()
        time += 200
        assertEquals(50.0, value.value)
        assertFalse(value.running)
        value.fling(-120.0, friction = 2.0)
        assertEquals(-120.0, value.velocity, .01)
        time += 300
        assertEquals(50.0 - 60.0 * (1 - exp(-.6)), value.value, 1e-8)
        val speed = value.velocity
        value.animateTo(12.0, spring())
        assertEquals(speed, value.velocity, .1)
        value.snapTo(63.0)
        assertEquals(63.0, value.value)
        assertFalse(value.running)
        assertFailsWith<IllegalArgumentException> { value.animateTo(Double.NaN) }
    }

    @Test fun sequenceAndParallelEffectsUseTheirOwnCurves() {
        val animation = (fadeIn(100) + slideIn(12, tween(100))).then(scaleIn(.6, tween(100)))
        assertEquals(200, animation.durationMs)
        assertEquals(MotionPose(0.0, y = 12.0, scale = .6), animation.at(0.0))
        assertEquals(MotionPose(.5, y = 6.0, scale = .6), animation.at(.25))
        assertEquals(MotionPose(scale = .8), animation.at(.75))
        assertEquals(MotionPose.Identity, animation.at(1.0))
        assertEquals(-12.0, rotateOut(-24.0).at(.5).rotationDegrees)
        assertFailsWith<IllegalArgumentException> { fadeIn() + fadeOut() }
        assertFailsWith<IllegalArgumentException> { fadeIn() + fadeIn() }
        assertFailsWith<IllegalArgumentException> { MotionPose(opacity = 1.5) }
        assertFailsWith<IllegalArgumentException> { MotionPose(scale = -1.0) }
    }

    @Test fun keyedTargetsRetargetContinuouslyAndUnmountWithoutCallbacks() {
        var now = 0L
        val state = UiState(MotionClock { now })
        val theme = Theme(false)
        val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.0, mutableListOf(), null, null)
        val results = mutableMapOf<String, Double>()
        val key = StableKey<Pair<String, Double>>("track") { it.first }
        var color = Rgba(0, 0, 0)
        var point = Pt.ZERO
        fun frame(goal: Double, vararg entries: Pair<String, Double>) {
            state.paint(scene, Rect(0.0, 0.0, 120.0, 90.0), theme) {
                for (entry in entries) keyed(key, entry) {
                    results[it.first] = motion.value("width", it.second, tween(100))
                }
                color = motion.color("color", Rgba(goal.toInt(), 0, 0), tween(100))
                point = motion.animate("point", Pt(goal, 0.0), tween(100)) { a, b, t -> a + (b - a) * t }
            }
        }
        frame(0.0, "a" to 0.0, "b" to 5.0)
        frame(200.0, "b" to 5.0, "a" to 10.0)
        now = 50
        frame(200.0, "a" to 0.0, "b" to 5.0)
        assertEquals(5.0, results["a"])
        assertEquals(5.0, results["b"])
        assertEquals(Rgba(100, 0, 0), color)
        assertEquals(Pt(100.0, 0.0), point)
        now = 100
        frame(200.0, "a" to 0.0)
        assertEquals(2.5, results["a"])
        frame(200.0, "b" to 8.0)
        assertEquals(8.0, results["b"])
        state.clear()
    }
}
