package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt

/** One independent pointer capture and hit list per surface. Host callbacks run on the UI thread. */
class Controls(private val invalidate: () -> Unit) {
    internal val targets = mutableListOf<Hit>()
    private var over: String? = null
    private var held: Hit? = null
    internal val pressed get() = held != null

    /** Begin a frame. Discard the old targets while preserving the current gesture. */
    fun scene(canvas: Canvas, colors: Colors, density: Double): Scene {
        return begin { hits, hover, pressed -> Scene(canvas, colors, density, hits, hover, pressed) }
    }

    internal inline fun <T> begin(draw: (MutableList<Hit>, String?, String?) -> T): T {
        targets.clear()
        return draw(targets, over, held?.id)
    }

    fun press(point: Pt) {
        if (held != null) cancel()
        val target = targets.hitAt(point)
        held = target
        val changed = over != target?.id
        over = target?.id
        target?.track?.invoke(point)
        if (changed || target != null) invalidate()
    }

    fun move(point: Pt) {
        held?.track?.invoke(point)
        val next = targets.hitAt(point)?.id
        if (over != next || held?.track != null) {
            over = next
            invalidate()
        }
    }

    fun release(point: Pt) = release(point) { it.run() }

    internal inline fun release(point: Pt, activate: (Hit) -> Unit) {
        val first = held ?: return
        held = null
        val last = targets.hitAt(point)
        over = last?.id
        invalidate()
        // Keep the drag's initial coordinate system, but use the current button's action.
        if (first.track != null) {
            if (targets.none { it.id == first.id && it.role == first.role }) {
                first.cancel()
                return
            }
            first.track.invoke(point)
            first.run()
        } else if (first.id == last?.id && last.role == first.role && !last.passive) activate(last)
    }

    fun cancel() {
        val previous = held
        if (previous == null && over == null) return
        over = null
        held = null
        previous?.cancel?.invoke()
        invalidate()
    }
}
