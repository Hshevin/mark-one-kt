package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect

/** One independent pointer capture and hit list per surface. Host callbacks run on the UI thread. */
class Controls(private val invalidate: () -> Unit, private val feedback: ((Rect) -> Unit)?) {
    constructor(invalidate: () -> Unit) : this(invalidate, null)

    internal val targets = mutableListOf<Hit>()
    private var over: String? = null
    private var held: Hit? = null
    val pressed get() = held != null
    internal val pressedId get() = held?.id
    val hovering get() = over != null
    val hits: List<Hit> get() = targets

    /** Discard a removed panel and cancel any gesture that belonged to it. */
    fun clear() {
        targets.clear()
        cancel()
    }

    /** Begin a frame. Discard the old targets while preserving the current gesture. */
    fun scene(canvas: Canvas, colors: Colors, density: Double): Scene {
        return begin { hits, hover, pressed -> Scene(canvas, colors, density, hits, hover, pressed) }
    }

    /** Build a custom scene. A snapshot borrows hover and press state without replacing live targets. */
    fun <S : Scene> scene(snapshot: Boolean = false, make: (MutableList<Hit>, String?, String?) -> S): S =
        if (snapshot) make(mutableListOf(), over, held?.id) else begin(make)

    internal inline fun <T> begin(draw: (MutableList<Hit>, String?, String?) -> T): T {
        targets.clear()
        return draw(targets, over, held?.id)
    }

    private fun highlight(previous: String?, next: Hit?) {
        val repaint = feedback ?: return invalidate()
        val old = previous?.let { id -> targets.lastOrNull { it.id == id }?.at }
        val area = if (old != null && next != null) old.union(next.at) else old ?: next?.at
        if (area == null) invalidate() else repaint(area)
    }

    /** Return true when a control took this press. Other gestures belong to the content. */
    fun press(point: Pt): Boolean {
        if (held != null) cancel()
        val target = targets.hitAt(point)
        val capture = target?.takeUnless { it.passive }
        held = capture
        val previous = over
        over = target?.id
        if (capture?.track != null) {
            capture.track.invoke(point)
            invalidate()
        } else if (previous != over || capture != null) highlight(previous, target)
        return capture != null
    }

    fun move(point: Pt) {
        held?.track?.invoke(point)
        val next = targets.hitAt(point)
        val previous = over
        over = next?.id
        if (held?.track != null) invalidate()
        else if (previous != over) highlight(previous, next)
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
            if (targets.none { it.id == first.id && it.role == first.role && !it.passive }) {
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
