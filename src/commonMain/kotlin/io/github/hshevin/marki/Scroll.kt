package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*
import kotlin.math.ceil

class ScrollState(initial: Double = 0.0) {
    private class Grab(val coordinate: Double, val before: Double, val base: Double)

    var offset = initial.lengthOrZero()
        private set
    var maximum = 0.0
        private set
    var viewport = 0.0
        private set

    fun layout(content: Double, viewport: Double) {
        this.viewport = viewport.lengthOrZero()
        maximum = (content.lengthOrZero() - this.viewport).coerceAtLeast(0.0)
        offset = offset.coerceAtMost(maximum)
    }

    fun scroll(by: Double) = scrollTo(offset + by)

    fun scrollTo(value: Double): Boolean {
        if (!value.isFinite()) return false
        val next = value.coerceIn(0.0, maximum)
        if (next == offset) return false
        offset = next
        return true
    }

    fun reveal(start: Double, end: Double): Boolean {
        if (viewport <= 0 || !start.isFinite() || !end.isFinite() || end < start) return false
        return scrollTo(offset.coerceIn(minOf(start, end - viewport), start))
    }

    fun bar(scene: Scene, id: String, name: String, area: Rect, invalidate: () -> Unit) =
        bar(scene, id, name, area, Axis.VERTICAL, invalidate)

    fun bar(scene: Scene, id: String, name: String, area: Rect, axis: Axis, invalidate: () -> Unit) =
        track(scene, id, name, area, axis, null, invalidate)

    @FrameworkApi fun bar(scene: Scene, id: String, name: String, area: Rect, parent: String?, invalidate: () -> Unit) =
        track(scene, id, name, area, Axis.VERTICAL, parent, invalidate)

    private fun track(
        scene: Scene, id: String, name: String, area: Rect, axis: Axis, parent: String?, invalidate: () -> Unit,
    ) {
        val length = axis.length(area).lengthOrZero()
        val breadth = axis.other.length(area).lengthOrZero()
        if (maximum <= 0 || viewport <= 0 || length == 0.0 || breadth == 0.0) return
        val size = maxOf(minOf(12.0, length / 2), length * (viewport / (maximum + viewport)))
        val span = length - size
        val start = span * (offset / maximum)
        if (!scene.layoutOnly || scene.paintTrace != null) {
            val thickness = minOf(breadth, if (scene.active(id)) 5.0 else 3.0)
            val thumb = axis.slice(area, start, size)
            scene.rounded(axis.other.slice(thumb, (breadth - thickness) / 2, thickness), scene.colors.secondary, thickness / 2)
        }

        scene.scope("scroll-$axis") {
            if (scene.describing) {
                val range = ControlRange(0.0, maximum, offset, minOf(36.0, viewport, maximum), axis)
                scene.adjustable(id, name, area, Role.SCROLL_BAR, range, parent, { offset }) {
                    if (scrollTo(it)) invalidate()
                }
            }
            // Drag in the original track coordinates even as the thumb is repainted.
            val scale = if (span > 0) maximum / span else 0.0
            val leading = axis.coordinate(area.topLeft) + start
            var grab: Grab? = null
            scene.previewDrag(id, area, name, cancel = {
                val before = grab?.before
                grab = null
                if (before != null && scrollTo(before)) invalidate()
            }, finish = { grab = null }) { p ->
                val at = axis.coordinate(p)
                val press = grab
                if (press == null) {
                    val before = offset
                    val page = when {
                        at < leading -> -viewport
                        at > leading + size -> viewport
                        else -> 0.0
                    }
                    val changed = scroll(page)
                    grab = Grab(at, before, offset)
                    if (changed) invalidate()
                } else if (scrollTo(press.base + (at - press.coordinate) * scale)) invalidate()
            }
        }
    }
}

internal fun Double.lengthOrZero() = if (isFinite() && this > 0.0) this else 0.0

/** Reuse the live scroll object for pointer capture, including a drag spanning multiple frames. */
@FrameworkApi fun ScrollState.checkpoint(): () -> Unit {
    val position = offset
    val height = viewport
    val content = maximum + height
    return {
        layout(content, height)
        scrollTo(position)
    }
}

@FrameworkApi inline fun ScrollState.rows(
    count: Int, height: Double, describing: Boolean, gap: Double = 0.0, visit: (Int, Double, Boolean) -> Unit,
) {
    if (count == 0 || viewport <= 0) return
    val first = ((offset + gap) / height).toInt().coerceAtMost(count)
    val end = ceil((offset + viewport) / height).toInt().coerceAtMost(count)
    if (describing && first > 0) visit(first - 1, (first - 1) * height - offset, false)
    for (i in first until end) visit(i, i * height - offset, true)
    if (describing && end < count) visit(end, end * height - offset, false)
}

@FrameworkApi fun ScrollState.neighbor(scene: Scene, info: ControlInfo, height: Double, invalidate: () -> Unit) {
    val top = info.index * height
    scene.describe(info.copy(offscreen = true, acts = setOf(Act.REVEAL))) { act, _ ->
        val changed = act == Act.REVEAL && reveal(top, top + height)
        if (changed) invalidate()
        changed
    }
}
