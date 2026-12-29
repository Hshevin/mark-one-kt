package io.github.hshevin.marki

/** Straight RGBA color at a fraction of the gradient's length or radius. */
data class GradientStop(val offset: Double, val color: Rgba) {
    init {
        require(offset in 0.0..1.0 && color.toList().all { it in 0..255 })
    }
}

/** Immutable local-coordinate paint. The first and last colors extend beyond the stops. */
sealed class Gradient(stops: List<GradientStop>) {
    private val values = stops.toList()
    val stops get() = values.toList()

    init {
        require(values.size >= 2)
        for (i in 1 until values.size) require(values[i - 1].offset.toFloat() < values[i].offset.toFloat()) {
            "Gradient offsets must increase at native precision"
        }
    }

    // Native backends consume the same explicit endpoints. These arrays are only borrowed during a draw.
    private val padded = buildList {
        if (values.first().offset.toFloat() > 0f) add(values.first().copy(offset = 0.0))
        addAll(values)
        if (values.last().offset.toFloat() < 1f) add(values.last().copy(offset = 1.0))
    }
    internal val offsets = DoubleArray(padded.size) { padded[it].offset }
    internal val components = DoubleArray(padded.size * 4) { index ->
        val color = padded[index / 4].color
        when (index % 4) {
            0 -> color.r
            1 -> color.g
            2 -> color.b
            else -> color.a
        } / 255.0
    }
}

private fun Pt.finite() = x.toFloat().isFinite() && y.toFloat().isFinite()
private fun endpoints(a: Rgba, b: Rgba) = listOf(GradientStop(0.0, a), GradientStop(1.0, b))

class LinearGradient(val from: Pt, val to: Pt, stops: List<GradientStop>) : Gradient(stops) {
    constructor(from: Pt, to: Pt, start: Rgba, end: Rgba) : this(from, to, endpoints(start, end))

    init {
        require(from.finite() && to.finite() && (to - from).finite() &&
            (from.x.toFloat() != to.x.toFloat() || from.y.toFloat() != to.y.toFloat())) { "Invalid gradient axis" }
    }
}

class RadialGradient(val center: Pt, val radius: Double, stops: List<GradientStop>) : Gradient(stops) {
    constructor(center: Pt, radius: Double, inner: Rgba, outer: Rgba) : this(center, radius, endpoints(inner, outer))

    init {
        require(center.finite() && radius.toFloat().isFinite() && radius.toFloat() > 0f) { "Invalid radial gradient" }
    }
}

fun Canvas.fill(box: Rect, gradient: Gradient) {
    require(box.topLeft.finite() && Pt(box.right, box.bottom).finite() && box.w.toFloat().isFinite() && box.h.toFloat().isFinite())
    if (box.w > 0 && box.h > 0) (this as? DrawingCanvas)?.fillGradient(box, gradient)
}

fun Canvas.fill(path: VectorPath, gradient: Gradient) {
    if (this is DrawingCanvas && !path.isEmpty) clipped(path) { fill(path.controlBounds(), gradient) }
}

fun Scene.fill(box: Rect, gradient: Gradient) {
    paintTrace?.complex()
    canvas.fill(box, gradient)
}

fun Scene.fill(path: VectorPath, gradient: Gradient) {
    paintTrace?.complex()
    canvas.fill(path, gradient)
}
