package io.github.hshevin.marki

/** A native view can ask for its cursor before dispatching motion. A layout can also move
 * a grip under a stationary pointer. Neither query runs input or keeps a Hit alive. */
internal class ResizeCursor(private val surface: Surface, private val controls: Controls) {
    var changed: ((Axis?) -> Unit)? = null
    // Window renders the entire input map in one known scene. A custom surface can
    // register raw hits across multiple scenes, so leave its point queries enabled.
    var mayResize = true
    private var point: Pt? = null
    private var shown: Axis? = null

    private val blocked get() = !mayResize || !surface.open || surface.inputCovered ||
        if (surface.pressed) !controls.pressed else surface.staleBindings

    fun query(at: Pt): Axis? = if (blocked) null else controls.resizeCursor(at)

    fun move(at: Pt, hit: Hit?) {
        point = at
        if (changed != null) publish(if (blocked) null else controls.resizeCursor(hit))
    }

    fun refresh(at: Pt? = point) {
        point = at
        if (changed == null) return
        publish(when {
            at != null -> query(at)
            surface.pressed && !blocked -> controls.resizeCursor(null)
            else -> null
        })
    }

    private fun publish(axis: Axis?) {
        if (axis == shown) return
        shown = axis
        changed?.invoke(axis)
    }
}
