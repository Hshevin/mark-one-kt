package io.github.hshevin.marki

/** Outer sizes in the same units as the pointer. [aspectRatio] is width / height. */
data class ResizeLimits(
    val minimum: Pt = Pt(1.0, 1.0),
    val maximum: Pt = Pt(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY),
    val aspectRatio: Double? = null,
) {
    init {
        require(minimum.x.isFinite() && minimum.y.isFinite() && minimum.x > 0 && minimum.y > 0)
        require(maximum.x >= minimum.x && maximum.y >= minimum.y)
        if (aspectRatio != null) {
            require(aspectRatio.isFinite() && aspectRatio > 0)
            require((minimum.y * aspectRatio).isFinite() && (minimum.x / aspectRatio).isFinite() &&
                minimum.x / maximum.y <= aspectRatio && aspectRatio <= maximum.x / minimum.y) {
                "The aspect ratio cannot fit within the size limits"
            }
        }
    }

    internal fun constrain(w: Double, h: Double, horizontal: Boolean, vertical: Boolean): Pt {
        val ratio = aspectRatio ?: return Pt(w.coerceIn(minimum.x, maximum.x), h.coerceIn(minimum.y, maximum.y))
        // Project a corner onto the aspect line. Use the longer axis to keep the slope <= 1.
        val wide = ratio >= 1
        val slope = if (wide) 1 / ratio else ratio
        val major = if (wide) w else h
        val minor = if (wide) h else w
        val target = when {
            horizontal && vertical -> (major + minor * slope) / (1 + slope * slope)
            horizontal == wide -> major
            else -> minor / slope
        }
        val low = if (wide) maxOf(minimum.x, minimum.y * ratio) else maxOf(minimum.y, minimum.x / ratio)
        val high = if (wide) minOf(maximum.x, maximum.y * ratio) else minOf(maximum.y, maximum.x / ratio)
        val length = maxOf(low, minOf(target, high))
        return Pt(
            (if (wide) length else length * ratio).coerceIn(minimum.x, maximum.x),
            (if (wide) length / ratio else length).coerceIn(minimum.y, maximum.y),
        )
    }
}

/** Edges in top-left coordinates. The host chooses its own handle thickness and cursor. */
enum class ResizeEdge(internal val dx: Int, internal val dy: Int) {
    LEFT(-1, 0), RIGHT(1, 0), TOP(0, -1), BOTTOM(0, 1),
    TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1);

    companion object {
        /** Inside [bounds] only. Corners take priority. Overlapping handles use the nearer edge. */
        fun hit(bounds: Rect, at: Pt, thickness: Double): ResizeEdge? {
            if (!bounds.validToolFrame() || !bounds.contains(at) || !thickness.isFinite() || thickness <= 0) return null
            fun axis(fromStart: Double, fromEnd: Double) = when {
                minOf(fromStart, fromEnd) >= thickness -> 0
                fromStart <= fromEnd -> -1
                else -> 1
            }
            val x = axis(at.x - bounds.left, bounds.right - at.x)
            val y = axis(at.y - bounds.top, bounds.bottom - at.y)
            return entries.firstOrNull { it.dx == x && it.dy == y }
        }
    }

    /**
     * [delta] is the total pointer displacement since the press in a fixed coordinate system.
     * The opposite corner stays fixed. A single edge preserves the opposite edge's midpoint.
     */
    fun resize(initial: Rect, delta: Pt, limits: ResizeLimits = ResizeLimits()): Rect {
        require(initial.validToolFrame() && delta.x.isFinite() && delta.y.isFinite())
        return resizeOrNull(initial, delta, limits) ?: throw IllegalArgumentException("Resize exceeds finite coordinates")
    }

    internal fun resizeOrNull(initial: Rect, delta: Pt, limits: ResizeLimits): Rect? {
        val size = limits.constrain(initial.w + dx * delta.x, initial.h + dy * delta.y, dx != 0, dy != 0)
        val left = when (dx) {
            -1 -> initial.right - size.x
            1 -> initial.left
            else -> initial.left + (initial.w - size.x) / 2
        }
        val top = when (dy) {
            -1 -> initial.bottom - size.y
            1 -> initial.top
            else -> initial.top + (initial.h - size.y) / 2
        }
        return Rect(left, top, size.x, size.y).takeIf { it.validToolFrame() }
    }
}

internal fun Rect.validToolFrame() = w.isFinite() && h.isFinite() && w > 0 && h > 0 &&
    left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() && right > left && bottom > top
