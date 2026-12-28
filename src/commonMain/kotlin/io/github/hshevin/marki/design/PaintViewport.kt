package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

internal fun Rect.overlaps(clip: Rect) = clip.w > 0 && clip.h > 0 &&
    left < clip.right && right > clip.left && top < clip.bottom && bottom > clip.top

// Native labels are centred on the line, including in a control squeezed below its font size.
internal fun Rect.lineIn(clip: Rect, origin: Pt, font: Double): Boolean {
    val half = maxOf(h * .5, font * .75)
    return clip.w > 0 && clip.h > 0 && left + origin.x < clip.right && right + origin.x > clip.left &&
        centerY + origin.y - half < clip.bottom && centerY + origin.y + half > clip.top
}

// Accumulate in scalars, reusing the layout box for the common case of contained children.
private fun List<Node>.extent(initial: Rect, first: Int, end: Int): Rect? {
    var left = initial.left
    var top = initial.top
    var right = initial.right
    var bottom = initial.bottom
    for (i in first until end) {
        val child = this[i].paintBounds ?: return null
        left = minOf(left, child.left)
        top = minOf(top, child.top)
        right = maxOf(right, child.right)
        bottom = maxOf(bottom, child.bottom)
    }
    if (left == initial.left && right == initial.right && top == initial.top && bottom == initial.bottom) return initial
    return Rect(left, top, right - left, bottom - top)
}

/** The extent includes all descendant ink. A null extent means this branch must be visited
 * even offscreen, e.g. to bind a list, maintain a native attachment or place a moving layer. */
internal fun Node.indexPaint(measured: Double) {
    val total = children.size
    val index = if (total <= BLOCK) null else paintIndex?.takeIf { it.size == total } ?: PaintIndex(total)
    paintIndex = index
    val nested = index?.build(children)
    val motion = layer
    paintBounds = when {
        layoutMotion != null || form != null || motion != null &&
            (motion.slot != null || motion.exiting || motion.pose != MotionPose.Identity) -> null
        group == null -> leafExtent(measured)
        index != null -> nested?.let { bounds.union(it) }
        else -> children.extent(bounds, 0, total)
    }
}

// Ordinary containers do not clip their children. Allow for narrow controls, tall switch
// tracks and text whose actual line count exceeds a fixed or compressed layout height.
private fun Node.leafExtent(measured: Double): Rect? = with(bounds) {
    val label = theme.type.label.size * 1.5
    val body = theme.type.body.size * 1.5
    when (component) {
        "Custom", "Spacer" -> this
        "Text", "Title" -> if (measured > h) copy(h = measured) else this
        "Button", "IconButton", "MenuButton" -> {
            val width = maxOf(w, theme.icons.size + theme.space.sm)
            val height = maxOf(h, label)
            if (width == w && height == h) this else Rect(centerX - width / 2, centerY - height / 2, width, height)
        }
        "Switch" -> {
            val width = maxOf(w, theme.space.sm + theme.sizes.track)
            val height = maxOf(h, body, theme.sizes.thumb + 4)
            if (width == w && height == h) this else Rect(right - width, centerY - height / 2, width, height)
        }
        "TextField", "SearchField" -> {
            val width = if (component == "SearchField") maxOf(w, theme.space.sm + theme.icons.size) else w
            val height = maxOf(h, body)
            if (width == w && height == h) this else Rect(x, centerY - height / 2, width, height)
        }
        else -> null
    }
}

private const val BLOCK = 8

/**
 * A balanced hierarchy of consecutive sibling ranges. Their unions need no assumption about
 * equal heights, wrapping, stacking or even monotone coordinates. Only long groups allocate
 * the index. A branch with a required binding still allows its bounded siblings to be skipped.
 */
internal class PaintIndex(val size: Int) {
    private val extents = arrayOfNulls<Rect>(4 * ((size + BLOCK - 1) / BLOCK))

    fun build(nodes: List<Node>): Rect? = build(nodes, 1, 0, size)

    private fun build(nodes: List<Node>, slot: Int, first: Int, end: Int): Rect? {
        val extent = if (end - first <= BLOCK) {
            nodes[first].paintBounds?.let { nodes.extent(it, first + 1, end) }
        } else {
            val mid = (first + end) ushr 1
            val a = build(nodes, slot * 2, first, mid)
            val b = build(nodes, slot * 2 + 1, mid, end)
            if (a == null || b == null) null else a.union(b)
        }
        extents[slot] = extent
        return extent
    }

    fun visit(nodes: List<Node>, clip: Rect, draw: (Node) -> Unit) = visit(nodes, clip, draw, 1, 0, size)

    private fun visit(nodes: List<Node>, clip: Rect, draw: (Node) -> Unit, slot: Int, first: Int, end: Int) {
        if (extents[slot]?.overlaps(clip) == false) return
        if (end - first <= BLOCK) {
            for (i in first until end) draw(nodes[i])
        } else {
            val mid = (first + end) ushr 1
            visit(nodes, clip, draw, slot * 2, first, mid)
            visit(nodes, clip, draw, slot * 2 + 1, mid, end)
        }
    }
}
