package io.github.hshevin.marki.design

import kotlin.math.expm1

/**
 * Event-driven scalar, in units per second. Create once outside the UI declaration and
 * read with [MotionScope.sample]. Reading [value] on its own never starts a timer.
 */
class MotionValue(initial: Double, private val clock: MotionClock = MotionClock.System) {
    private var from = initial
    private var destination = initial
    private var opposite = initial
    private var start = 0L
    private var spec = tween(0)
    private var initialSpeed = 0.0
    private var paused: Double? = null
    private val watchers = mutableSetOf<() -> Unit>()

    init { require(initial.isFinite()) }

    private fun elapsed(time: Long) = paused ?: (time - start).coerceAtLeast(0L).toDouble()
    private fun position(ms: Double): Double {
        if (ms >= spec.durationMs || from == destination) return destination
        return from + (destination - from) * spec.fraction(ms, initialSpeed)
    }
    private fun speed(ms: Double) = if (paused != null) 0.0
        else (destination - from) * spec.speed(ms, initialSpeed)

    val value: Double get() = position(elapsed(clock.nowMillis()))
    val target: Double get() = destination
    val velocity: Double get() = speed(elapsed(clock.nowMillis()))
    val running: Boolean get() = moving(elapsed(clock.nowMillis()))
    val isPaused: Boolean get() = paused != null

    private fun moving(ms: Double) = paused == null && from != destination && ms < spec.durationMs

    private fun change(
        goal: Double, animation: MotionSpec, reverse: Boolean, initial: Double? = null, time: Long = clock.nowMillis(),
    ) {
        requireEventWrite()
        val ms = elapsed(time)
        val here = position(ms)
        val span = goal - here
        require(goal.isFinite() && span.isFinite())
        val velocity = if (span == 0.0) 0.0 else (initial ?: speed(ms)) / span
        require(velocity.isFinite())
        opposite = if (reverse) destination else here
        from = here
        destination = goal
        start = time
        spec = animation
        initialSpeed = velocity
        paused = null
        notifyChange()
    }

    /** Start here, carrying the current speed for springs. */
    fun animateTo(target: Double, spec: MotionSpec = tween()) = change(target, spec, false)

    /** Reverse toward the previous endpoint, including after a completed run. */
    fun reverse(spec: MotionSpec = this.spec) = change(opposite, spec, true)

    /** Integrate v(t) = velocity * exp(-friction * t) over the requested run. */
    fun fling(velocity: Double, friction: Double = 6.0, durationMs: Int = 1000) {
        require(velocity.isFinite())
        val curve = inertia(friction, durationMs)
        val distance = -expm1(-friction * (durationMs / 1000.0)) / friction
        val time = clock.nowMillis()
        change(position(elapsed(time)) + velocity * distance, curve, false, velocity, time)
    }

    /** Freeze at the sampled value. [resume] continues the original curve. */
    fun cancel() {
        requireEventWrite()
        val ms = elapsed(clock.nowMillis())
        if (!moving(ms)) return
        paused = ms
        notifyChange()
    }

    fun resume() {
        requireEventWrite()
        val offset = paused ?: return
        start = clock.nowMillis() - offset.toLong()
        paused = null
        notifyChange()
    }

    fun snapTo(value: Double) = change(value, tween(0), false, 0.0)

    internal fun read(timeline: Timeline?, reduced: Boolean): Double {
        val ms = elapsed(clock.nowMillis())
        if (timeline != null) {
            if (timeline.watch(this)) watchers += timeline.invalidate
            if (!reduced && moving(ms)) timeline.running = true
        }
        return if (reduced && paused == null) destination else position(ms)
    }

    internal fun forget(timeline: Timeline) { watchers -= timeline.invalidate }
    internal val subscriptions get() = watchers.size
    private fun notifyChange() { for (watcher in watchers) watcher() }
}
