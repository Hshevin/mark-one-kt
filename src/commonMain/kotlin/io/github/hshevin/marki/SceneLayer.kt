package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/**
 * A composited subscene has its own clip and maps onto its parent. Retain only
 * immutable geometry in pointer actions, never a Scene or a rendering context.
 */
internal class SceneLayer(
    private val transform: Affine, private val clip: Rect?, private val outer: SceneLayer?,
) : InputProjection {
    private val inverse = transform.inverted()

    private fun unmap(point: Pt): Pt = inverse.map(outer?.unmap(point) ?: point)

    override fun inside(point: Pt, area: Rect): Boolean {
        val local = outer?.unmap(point) ?: point
        return (clip == null || clip.contains(local)) && area.contains(inverse.map(local)) &&
            (outer == null || outer.inClip(point))
    }

    private fun inClip(point: Pt): Boolean =
        (clip == null || clip.contains(outer?.unmap(point) ?: point)) && (outer == null || outer.inClip(point))

    override fun project(area: Rect, visibleOnly: Boolean): Rect? {
        var corners = listOf(area.topLeft, Pt(area.right, area.top), Pt(area.right, area.bottom), Pt(area.left, area.bottom))
        var current: SceneLayer? = this
        while (current != null) {
            corners = corners.map(current.transform::map)
            val limit = current.clip
            if (visibleOnly && limit != null) {
                corners = corners.trim { it.x - limit.left }.trim { limit.right - it.x }
                    .trim { it.y - limit.top }.trim { limit.bottom - it.y }
                if (corners.size < 3) return null
            }
            current = current.outer
        }
        return Rect.bounding(corners).takeIf { it.w > 0 && it.h > 0 }
    }

    /** Map the direction of travel through all layers before selecting a screen axis. */
    fun direction(axis: Axis): Axis {
        var x = if (axis == Axis.HORIZONTAL) 1.0 else 0.0
        var y = 1.0 - x
        var current: SceneLayer? = this
        while (current != null) {
            val t = current.transform
            val next = t.a * x + t.c * y
            y = t.b * x + t.d * y
            x = next
            current = current.outer
        }
        return if (kotlin.math.abs(x) >= kotlin.math.abs(y)) Axis.HORIZONTAL else Axis.VERTICAL
    }

    /** A rotated hit belongs to its quadrilateral, even though readers need a bounding rectangle. */
    fun hit(source: Hit): Hit? {
        val at = project(source.at) ?: return null
        val track = source.track
        val result = Hit(source.id, at, source.name, source.role, source.run,
            if (track == null) null else { point -> track(unmap(point)) },
            source.cancel, source.passive, source.hint, source.subject)
        result.keepsEditor = source.keepsEditor
        result.editor = source.editor
        val box = source.at
        result.precise = { point -> inside(point, box) }
        return result
    }
}

/** Clip a convex polygon against one half-plane, measured by signed distance. */
private inline fun List<Pt>.trim(distance: (Pt) -> Double): List<Pt> {
    var previous = lastOrNull() ?: return this
    var before = distance(previous)
    val out = ArrayList<Pt>(size + 1)
    for (point in this) {
        val here = distance(point)
        if ((before >= 0) != (here >= 0)) {
            val t = before / (before - here)
            out += Pt(previous.x + t * (point.x - previous.x), previous.y + t * (point.y - previous.y))
        }
        if (here >= 0) out += point
        before = here
        previous = point
    }
    return out
}
