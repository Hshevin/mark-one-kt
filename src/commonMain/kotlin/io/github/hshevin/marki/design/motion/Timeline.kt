package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

internal abstract class MotionTrack {
    var used = false
    open fun dispose() {}
}

private class Target<T : Any>(initial: T, time: Long, curve: MotionSpec) : MotionTrack() {
    var to = initial
        private set
    private var from = initial
    private var started = time
    private var spec = curve
    private var speed = 0.0

    fun update(
        owner: Timeline, next: T, curve: MotionSpec, mix: (T, T, Double) -> T,
    ): T {
        var age = (owner.now - started).coerceAtLeast(0L)
        val current = if (from == to || age >= spec.durationMs) to
            else mix(from, to, spec.fraction(age.toDouble(), speed))
        if (next != to) {
            val previous = from
            val goal = to
            speed = if (current is Double && previous is Double && goal is Double && next is Double && current != next)
                (goal - previous) * spec.speed(age.toDouble(), speed) / (next - current) else 0.0
            from = current
            to = next
            started = owner.now
            spec = curve
            age = 0L
        }
        if (age >= spec.durationMs || from == to || curve.durationMs == 0) {
            from = to
            speed = 0.0
            return to
        }
        owner.running = true
        return current
    }
}

/** A region retains values, clocks and owned pixels only. No draw or interpolation closures. */
internal class Timeline(request: () -> Unit) {
    val invalidate: () -> Unit = { request() }
    private val tracks = mutableMapOf<String, MotionTrack>()
    private val watchers = mutableMapOf<MotionValue, Boolean>()
    var now = 0L
        private set
    var running = false
    val retained get() = tracks.isNotEmpty() || watchers.isNotEmpty()

    fun begin(time: Long) {
        now = time
        running = false
    }

    fun watch(value: MotionValue) = watchers.put(value, true) == null

    @Suppress("UNCHECKED_CAST")
    fun <T : MotionTrack> track(key: String, make: () -> T): T {
        // The caller selects a disjoint prefix for each internal track type.
        val current = tracks.getOrPut(key, make)
        require(!current.used) { "Duplicate motion track '$key'. Use idScope or keyed to qualify repeated names." }
        current.used = true
        return current as T
    }

    fun <T : Any> transition(key: String, target: T, spec: MotionSpec, mix: (T, T, Double) -> T): T {
        val track = track(key) { Target(target, now, spec) }
        require(track.to::class == target::class) { "Changed motion value type at '$key'" }
        return track.update(this, target, spec, mix)
    }

    fun end() {
        val iterator = tracks.values.iterator()
        while (iterator.hasNext()) {
            val track = iterator.next()
            if (track.used) track.used = false else {
                iterator.remove()
                track.dispose()
            }
        }
        val observed = watchers.entries.iterator()
        while (observed.hasNext()) {
            val entry = observed.next()
            if (entry.value) entry.setValue(false) else {
                entry.key.forget(this)
                observed.remove()
            }
        }
    }

    fun clear() {
        for (track in tracks.values) track.dispose()
        tracks.clear()
        for (value in watchers.keys) value.forget(this)
        watchers.clear()
        running = false
    }
}

/** Local targets follow the enclosing [Ui.ids]. The first observation shows its target. */
class MotionScope internal constructor(
    private val ids: UiIds, private val timeline: Timeline?, private val reduced: Boolean,
) {
    /** Repaint while [value] is moving or a new event changes it. */
    fun sample(value: MotionValue) = value.read(timeline, reduced)

    fun value(id: String, target: Double, spec: MotionSpec = tween()): Double {
        require(target.isFinite())
        return animate(id, target, spec) { a, b, t -> a + (b - a) * t }
    }

    /** Straight RGBA interpolation, clamped even when the timing function overshoots. */
    fun color(id: String, target: Rgba, spec: MotionSpec = tween()) = animate(id, target, spec, Rgba::mix)

    /** Supply immutable targets of a single type and a pure interpolation function. */
    fun <T : Any> animate(
        id: String, target: T, spec: MotionSpec = tween(), interpolate: (T, T, Double) -> T,
    ): T = if (timeline == null || reduced) target
        else timeline.transition("value/" + ids[id], target, spec, interpolate)
}

val Ui.motion: MotionScope get() = MotionScope(ids, registry.timeline, motionDisabled)

internal val Ui.motionDisabled get() = registry.reduced || theme.motion.reduced
internal val Ui.activeTimeline get() = if (motionDisabled) null else registry.timeline
