package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.math.floor

// AppKit and Pango centre their native line even if the supplied box is shorter.
// Allow a quarter em beyond either side of a one-em line.
private const val TEXT_HEIGHT = 1.5

internal fun Rect.overlaps(clip: Rect) = clip.w > 0 && clip.h > 0 &&
    left < clip.right && right > clip.left && top < clip.bottom && bottom > clip.top

/** Adjacent antialiased shapes can share a physical pixel at a fractional clip edge.
 * Round outwards in surface coordinates. Scene still owns the exact input clip. */
internal class PaintClip(scene: Scene, box: Rect) {
    private val logical: Rect
    val pixels: Rect

    init {
        val visible = scene.nativeClip(box)
        val scale = scene.density
        val origin = scene.offset
        logical = visible?.translate(-origin.x, -origin.y) ?: Rect(0.0, 0.0, 0.0, 0.0)
        pixels = if (visible == null || scene.layoutOnly || scale <= 0 || !scale.isFinite()) logical else {
            val x = floor(visible.left * scale) / scale
            val y = floor(visible.top * scale) / scale
            Rect(x - origin.x, y - origin.y, ceil(visible.right * scale) / scale - x,
                ceil(visible.bottom * scale) / scale - y)
        }
    }

    fun containsLine(box: Rect, origin: Pt, font: Double): Boolean {
        if (pixels.w <= 0 || pixels.h <= 0 ||
            box.left + origin.x >= pixels.right || box.right + origin.x <= pixels.left) return false
        if (box.top + origin.y < logical.bottom && box.bottom + origin.y > logical.top) return true
        val y = box.centerY + origin.y
        val half = font * TEXT_HEIGHT / 2
        return y - half < pixels.bottom && y + half > pixels.top
    }

    // Invert containsLine for an equally spaced paragraph, independent of its allocated height.
    fun lines(box: Rect, style: TextStyle, count: Int): IntRange {
        val step = style.lineHeight
        val extra = (style.size * TEXT_HEIGHT - step) / 2
        val top = minOf(logical.top, pixels.top - extra) - box.y
        val bottom = maxOf(logical.bottom, pixels.bottom + extra) - box.y
        return floor(top / step).toInt().coerceAtLeast(0) until ceil(bottom / step).toInt().coerceAtMost(count)
    }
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
internal fun Node.indexPaint(measured: Double, contentHeight: Double) {
    val total = children.size
    val index = if (total <= BLOCK) null else paintIndex?.takeIf { it.size == total } ?: PaintIndex(total)
    paintIndex = index
    val nested = index?.build(children)
    val motion = layer
    paintBounds = when {
        layoutMotion != null || form != null || motion != null &&
            (motion.slot != null || motion.exiting || motion.pose != MotionPose.Identity) -> null
        group == null -> leafExtent(measured, contentHeight)
        index != null -> nested?.let { bounds.union(it) }
        else -> children.extent(bounds, 0, total)
    }
}

// Ordinary containers do not clip their children. Allow for narrow controls, tall switch
// tracks and text whose actual line count exceeds a fixed or compressed layout height.
private fun Node.leafExtent(measured: Double, contentHeight: Double): Rect? = with(bounds) {
    val label = theme.type.label.size * TEXT_HEIGHT
    val body = theme.type.body.size * TEXT_HEIGHT
    when (component) {
        "Custom", "Spacer" -> this
        "Text", "Title" -> {
            // measure reports one line before wrapping. Its height bounds the font size.
            val extra = measured * (TEXT_HEIGHT - 1) / 2
            Rect(x, y - extra, w, extra + maxOf(h, contentHeight + extra))
        }
        "Button", "IconButton", "MenuButton" -> {
            val icon = theme.icons
            val stroke = minOf(icon.stroke, icon.size / 4)
            val width = maxOf(w, icon.size + theme.space.sm + stroke)
            val height = maxOf(h, label, minOf(h, icon.size) * (1 + stroke / icon.size))
            if (width == w && height == h) this else Rect(centerX - width / 2, centerY - height / 2, width, height)
        }
        "Switch" -> {
            val width = maxOf(w, theme.space.sm + theme.sizes.track)
            val height = maxOf(h, body, theme.sizes.thumb + 4)
            if (width == w && height == h) this else Rect(right - width, centerY - height / 2, width, height)
        }
        "TextField", "SearchField" -> {
            val icon = theme.icons
            val stroke = if (component == "SearchField") minOf(icon.stroke, icon.size / 4) else 0.0
            val width = if (component == "SearchField") maxOf(w, theme.space.sm + icon.size + stroke * .5) else w
            val height = maxOf(h, body, minOf(h, icon.size) * (1 + stroke / icon.size))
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
