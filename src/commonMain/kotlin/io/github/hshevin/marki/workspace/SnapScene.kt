package io.github.hshevin.marki

import kotlin.math.round

/** Screen coordinates are local to the current Scene, already in logical (not backing pixel) units. */
data class SnapTransform(val zoom: Double = 1.0, val origin: Pt = Pt.ZERO) {
    init { require(zoom > 0.0 && zoom.isFinite() && origin.x.isFinite() && origin.y.isFinite()) }

    fun screen(point: Pt) = origin + point * zoom
    fun screen(box: Rect) = Rect(origin.x + box.x * zoom, origin.y + box.y * zoom, box.w * zoom, box.h * zoom)
    fun document(point: Pt) = (point - origin) / zoom

    companion object {
        /** Use only when the application supplies an actual backing-pixel transform. */
        fun fromPixels(pixelsPerUnit: Double, density: Double, originPixels: Pt = Pt.ZERO): SnapTransform {
            require(density > 0.0 && density.isFinite())
            return SnapTransform(pixelsPerUnit / density, originPixels / density)
        }
    }
}

/** Register the committed bounds on every frame, even while painting a preview elsewhere.
 * The application owns the document and history. [commit] is called at most once on release. */
fun Scene.snapDrag(
    id: String, bounds: Rect, targets: List<SnapTarget>, transform: SnapTransform = SnapTransform(),
    options: SnapOptions = SnapOptions(), name: String = id, bypass: () -> Boolean = { false },
    start: () -> Unit = {}, preview: (SnapResult?) -> Unit, commit: (Rect) -> Unit,
) {
    val session = SnapSession(options)
    var initial: Pt? = null
    var result: SnapResult? = null
    fun clear() {
        initial = null
        result = null
        session.reset()
        preview(null)
    }
    drag(id, transform.screen(bounds), name, cancel = ::clear, finish = {
        val end = result?.bounds
        clear()
        if (end != null && end != bounds) commit(end)
    }) { point ->
        val first = initial
        if (first == null) {
            initial = point
            start()
        } else if (point.x.isFinite() && point.y.isFinite() && (point != first || result != null)) {
            val delta = (point - first) / transform.zoom
            val raw = bounds.translate(delta.x, delta.y)
            result = session.solve(raw, targets, transform.zoom, id, bypass())
            preview(result)
        }
    }
}

private fun shortDistance(distance: Double): String {
    val rounded = round(distance * 10) / 10
    return if (rounded in 0.0..Int.MAX_VALUE.toDouble() && rounded % 1.0 == 0.0) rounded.toInt().toString()
    else rounded.toString()
}

/** Paint last inside the canvas clip. These overlays never register hits or accessibility actions. */
fun Scene.snapGuides(
    result: SnapResult, transform: SnapTransform = SnapTransform(), color: Rgba = colors.strong,
    format: (Double) -> String = ::shortDistance,
) {
    val width = 1.0 / density.coerceAtLeast(1.0)
    for (guide in result.guides) {
        val a = transform.screen(guide.from)
        val b = transform.screen(guide.to)
        segment(a, b, color, maxOf(.8, width))
        val tick = if (guide.axis == Axis.HORIZONTAL) Pt(3.0, 0.0) else Pt(0.0, 3.0)
        if (guide.kind != SnapKind.SPACING) for (p in listOf(a, b)) segment(p - tick, p + tick, color, width)
    }
    for (gap in result.distances) {
        val a = transform.screen(gap.from)
        val b = transform.screen(gap.to)
        val tick = if (gap.axis == Axis.HORIZONTAL) Pt(0.0, 3.0) else Pt(3.0, 0.0)
        val ink = if (gap.equal) color else color.scaleAlpha(.82)
        if (!gap.equal) segment(a, b, ink, width)
        for (p in listOf(a, b)) segment(p - tick, p + tick, ink, width)
        val text = format(gap.value)
        val w = (labelWidth(text, 11.0, true) ?: text.length * 7.0) + 10.0
        val mid = (a + b) / 2.0
        val label = if (gap.axis == Axis.HORIZONTAL) Rect(mid.x - w / 2, mid.y - 23, w, 18.0)
            else Rect(mid.x + 5, mid.y - 9, w, 18.0)
        rounded(label, colors.strong, 4.0)
        label(text, label, 11.0, colors.onStrong, strong = true, center = true)
    }
}
