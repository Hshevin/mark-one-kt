package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Rect

class ScrollState(initial: Double = 0.0) {
    private class Grab(val y: Double, val before: Double, val base: Double)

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
        bar(scene, id, name, area, null, invalidate)

    internal fun bar(scene: Scene, id: String, name: String, area: Rect, parent: String?, invalidate: () -> Unit) {
        if (maximum <= 0 || viewport <= 0 || area.w <= 0 || area.h <= 0) return
        val height = maxOf(minOf(12.0, area.h / 2), area.h * (viewport / (maximum + viewport)))
        val span = area.h - height
        val top = area.y + span * (offset / maximum)
        val width = minOf(area.w, if (scene.active(id)) 5.0 else 3.0)
        scene.rounded(Rect(area.centerX - width / 2, top, width, height), scene.colors.secondary, width / 2)

        if (scene.describing) {
            val step = minOf(36.0, viewport, maximum)
            scene.describe(ControlInfo(id, area, name, Role.SCROLL_BAR, parent = parent,
                range = ControlRange(0.0, maximum, offset, step),
                acts = setOf(Act.INCREMENT, Act.DECREMENT, Act.SET_VALUE))) { act, text ->
                val changed = when (act) {
                    Act.INCREMENT -> scroll(step)
                    Act.DECREMENT -> scroll(-step)
                    Act.SET_VALUE -> {
                        val value = text?.toDoubleOrNull() ?: return@describe false
                        if (value !in 0.0..maximum) return@describe false
                        if (value == offset) return@describe true
                        scrollTo(value)
                    }
                    else -> false
                }
                if (changed) invalidate()
                changed
            }
        }

        // The press retains this track's geometry even when the preview causes a new frame.
        val scale = if (span > 0) maximum / span else 0.0
        var grab: Grab? = null
        scene.drag(id, area, name, cancel = {
            val before = grab?.before
            grab = null
            if (before != null && scrollTo(before)) invalidate()
        }, finish = { grab = null }, accessible = false) { p ->
            val start = grab
            if (start == null) {
                val before = offset
                val page = when {
                    p.y < top -> -viewport
                    p.y > top + height -> viewport
                    else -> 0.0
                }
                val changed = scroll(page)
                grab = Grab(p.y, before, offset)
                if (changed) invalidate()
            } else if (scrollTo(start.base + (p.y - start.y) * scale)) invalidate()
        }
    }
}

private fun Double.lengthOrZero() = if (isFinite() && this > 0.0) this else 0.0
