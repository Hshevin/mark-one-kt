package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** Hover, toggles and explicitly animated content request the same one-shot tick. */
internal class Transitions(
    private val schedule: (() -> Unit) -> Cancellation,
    private val redraw: () -> Unit,
) {
    private class Track(var from: Double, var to: Double, var start: Long, var frame: Int) {
        fun value(now: Long, duration: Int): Double {
            if (from == to || duration == 0) return to
            val t = ((now - start).toDouble() / duration).coerceIn(0.0, 1.0)
            if (t == 1.0) return to
            return from + (to - from) * (t * t * (3 - 2 * t))
        }
    }

    var clock = MotionClock.System
    private val tracks = mutableMapOf<String, Track>()
    private var pending: Cancellation? = null
    var scheduleArea: ((Rect, () -> Unit) -> Cancellation)? = null
    private var pendingArea: Rect? = null
    private var damage: Rect? = null
    private var frame = 0
    var now = 0L
        private set
    private var reduced = false
    private var moving = false

    fun begin(time: Long = clock.nowMillis(), reduced: Boolean = false) {
        frame++
        now = time
        this.reduced = reduced
        moving = false
        damage = null
    }

    fun fraction(key: String, on: Boolean, duration: Int) =
        fraction(key, if (on) 1.0 else 0.0, duration)

    private fun request(area: Rect?) {
        if (area == null) moving = true else damage = damage?.union(area) ?: area
    }

    fun cycle(area: Rect? = null): Double {
        if (reduced) return 0.25
        request(area)
        return (now % 1400) / 1400.0
    }

    fun fraction(key: String, goal: Double, duration: Int, area: Rect? = null): Double {
        if (duration == 0 || reduced) return goal
        val track = tracks.getOrPut(key) { Track(goal, goal, now, frame) }
        track.frame = frame
        val current = track.value(now, duration)
        if (track.to != goal) {
            track.from = current
            track.to = goal
            track.start = now
        }
        if (current != goal) request(area)
        return current
    }

    fun end(running: Boolean = false) {
        tracks.values.removeAll { it.frame != frame }
        val area = damage.takeUnless { moving || running }
        if (reduced || !moving && !running && area == null) {
            pending?.cancel()
            pending = null
        } else if (pending == null || pendingArea != area) {
            val previous = pending
            val ready = {
                pending = null
                redraw()
            }
            pendingArea = area
            pending = area?.let { scheduleArea?.invoke(it, ready) } ?: schedule(ready)
            // Replace a moved region without disarming the shared display link in between.
            previous?.cancel()
        }
    }

    fun clear() {
        pending?.cancel()
        pending = null
        tracks.clear()
    }
}

internal fun Frame.animatedPaint(
    id: String, theme: Theme, style: ButtonStyle, control: ControlState, background: Rgba,
): ControlPaint {
    val palette = theme.palette
    val target = palette.button(style, control)
    val motion = theme.motion
    val transitions = state.transitions
    if (transitions == null || motion.reduced || !control.enabled || control.pressed) return target
    val hover = transitions.fraction("$id/hover", control.hovered, motion.hoverMs)
    if (hover == (if (control.hovered) 1.0 else 0.0)) return target
    val idle = palette.button(style, control.copy(hovered = false)).fill ?: background
    val over = palette.button(style, control.copy(hovered = true)).fill ?: background
    return target.copy(fill = idle.mix(over, hover))
}
