package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

enum class Axis {
    HORIZONTAL, VERTICAL;

    @FrameworkApi val other get() = if (this == HORIZONTAL) VERTICAL else HORIZONTAL
    @FrameworkApi fun coordinate(p: Pt) = if (this == HORIZONTAL) p.x else p.y
    @FrameworkApi fun length(box: Rect) = if (this == HORIZONTAL) box.w else box.h

    /** Offsets are relative to the beginning of the track, in logical units. */
    @FrameworkApi fun slice(box: Rect, offset: Double, length: Double) = if (this == HORIZONTAL)
        Rect(box.x + offset, box.y, length, box.h)
    else Rect(box.x, box.y + offset, box.w, length)
}

/**
 * Layout for one frame. [axis] is the direction of motion: HORIZONTAL puts panes side by side.
 * [preferred] is the application's preferred size of the first pane. Merely resizing the
 * window never writes back a clamped preference. If both minima cannot fit, share the space
 * in proportion to the minima and disable adjustment until there is room again.
 */
class SplitPane(
    bounds: Rect, val axis: Axis, private val preferred: Double,
    minFirst: Double = 0.0, minSecond: Double = 0.0, maxFirst: Double = Double.POSITIVE_INFINITY,
) {
    private val area = bounds.copy(w = bounds.w.lengthOrZero(), h = bounds.h.lengthOrZero())
    private val length = axis.length(area)
    @FrameworkApi val minimum: Double
    @FrameworkApi val maximum: Double
    val position: Double
    val first: Rect
    val second: Rect

    init {
        require(preferred.isFinite())
        require(minFirst.isFinite() && minFirst >= 0 && minSecond.isFinite() && minSecond >= 0)
        require(maxFirst >= minFirst)
        if (minFirst + minSecond > length) {
            minimum = length * (minFirst / (minFirst + minSecond))
            maximum = minimum
        } else {
            minimum = minFirst
            maximum = minOf(length - minSecond, maxFirst).coerceAtLeast(minimum)
        }
        position = preferred.coerceIn(minimum, maximum)
        first = axis.slice(area, 0.0, position)
        second = axis.slice(area, position, length - position)
    }

    /**
     * Register after both panes so the grip wins hit testing. Store the new size and
     * invalidate in [onResize]. Cancellation restores the original, unclamped preference.
     * The native cursor follows the axis of motion while this grip is adjustable.
     */
    fun handle(
        scene: Scene, id: String, name: String, grip: Double = 8.0,
        color: Rgba = scene.colors.hairline, activeColor: Rgba = scene.colors.secondary,
        onResize: (Double) -> Unit,
    ) {
        require(grip.isFinite() && grip > 0)
        if (area.w <= 0 || area.h <= 0) return
        val width = minOf(length, grip)
        val at = axis.slice(area, (position - width / 2).coerceIn(0.0, length - width), width)
        val line = minOf(1.0, length)
        val locked = maximum <= minimum
        scene.fill(axis.slice(area, (position - line / 2).coerceIn(0.0, length - line), line),
            if (!locked && scene.active(id)) activeColor else color)
        if (locked) return

        var value = position
        var changed = false
        fun resize(next: Double) {
            val bounded = next.coerceIn(minimum, maximum)
            if (bounded != value) {
                value = bounded
                changed = true
                onResize(bounded)
            }
        }
        scene.scope("split-$axis") {
            if (scene.describing) {
                val range = ControlRange(minimum, maximum, position, minOf(10.0, maximum - minimum), axis.other)
                scene.adjustable(id, name, at, Role.SPLITTER, range, null, { value }, change = ::resize)
            }
            var start: Double? = null
            scene.previewDrag(id, at, name, cancel = {
                if (changed && value != preferred) onResize(preferred)
            }, finish = {}, resizeAxis = axis) { point ->
                val current = axis.coordinate(point)
                val initial = start
                if (initial == null) start = current
                else if (current.isFinite()) resize(position + (current - initial))
            }
        }
    }
}
