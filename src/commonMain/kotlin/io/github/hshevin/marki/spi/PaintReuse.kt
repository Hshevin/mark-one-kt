package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** Stable only for measurers which explicitly identify equivalent font metrics. */
@FrameworkApi val Scene.textMetricsKey get() = (canvas as? TextMeasurementCanvas)?.textMeasurementKey

/** One stack per caller's UI thread. No rendering context is handed out or retained
 * after the scope. Modal command buffers borrow their enclosing measurer. */
@FrameworkApi
class MeasurementScope<T : Any> {
    private var canvas: Canvas? = null
    private var value: T? = null

    operator fun get(scene: Scene): T? = if (canvas === scene.measuringCanvas) value else null

    fun within(scene: Scene, current: T?, draw: () -> Unit) {
        val previous = canvas
        val outer = value
        canvas = scene.measuringCanvas
        value = current
        try { draw() } finally {
            value = outer
            canvas = previous
        }
    }
}

/** Replay only previously recorded, unchanged visual primitives. The caller keeps
 * declaring all input and semantics. This record owns no trace, callback or pixel data. */
@FrameworkApi
class VisualRecord {
    private val span = InkSpan()
    private var origin: Pt? = null
    private var limit: Rect? = null

    fun invalidate() { span.frame = null }

    /** Return true when the caller should commit the visual key for this pass. */
    fun paint(scene: Scene, unchanged: Boolean, draw: () -> Unit): Boolean {
        val trace = scene.paintTrace
        // An input refresh needs no visual commands. A damage comparison,
        // even on a layout canvas, still needs the complete sequence.
        if (scene.layoutOnly && trace == null) return false
        if (trace == null || !trace.safe) {
            draw()
            return false
        }
        val start = trace.position
        if (!unchanged || origin != scene.offset || limit != scene.paintLimit ||
            !trace.recall(span, scene.layoutOnly)) draw()
        if (scene.layoutOnly) return false
        trace.remember(span, start)
        origin = scene.offset
        limit = scene.paintLimit
        return true
    }
}
