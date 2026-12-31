package io.github.hshevin.marki

/** Visual appearance follows the current Scene unless overridden. */
data class WorkspaceStyle(val header: Double = 32.0, val accent: Rgba? = null) {
    init { require(header in headerRange) }

    companion object {
        /** Supported tab strip heights in logical units. */
        val headerRange = 22.0..96.0
    }
}

/** Pass explicitly to enable user-customizable layout. All distances are logical screen units. */
data class DockOptions(
    val nativeWindows: Boolean = true,
    val dragThreshold: Double = 4.0,
    val edge: Double = 24.0,
    val grip: Double = 8.0,
) {
    init { require(dragThreshold in 0.0..96.0 && edge in 1.0..128.0 && grip in 1.0..48.0) }
}

internal fun Rect.fit(area: Rect, minimum: Pt): Rect {
    val width = minOf(area.w.coerceAtLeast(0.0), maxOf(minimum.x, w))
    val height = minOf(area.h.coerceAtLeast(0.0), maxOf(minimum.y, h))
    return Rect(x.coerceIn(area.x, maxOf(area.x, area.right - width)),
        y.coerceIn(area.y, maxOf(area.y, area.bottom - height)), width, height)
}

internal data class DockLeaf(val tabs: DockTabs?, val bounds: Rect)
internal class DockDivider(
    val node: DockSplit, box: Rect, preferred: Double, minFirst: Double, minSecond: Double, val adjustable: Boolean,
) {
    val axis = node.side.axis
    private val length = axis.length(box)
    // A squeezed dock shares space proportionally without changing either preference.
    val minimum = if (minFirst + minSecond > length) length * (minFirst / (minFirst + minSecond)) else minFirst
    val maximum = if (minFirst + minSecond > length) minimum else maxOf(minimum, length - minSecond)
    val position = preferred.coerceIn(minimum, maximum)
    val first = axis.slice(box, 0.0, position)
    val second = axis.slice(box, position, length - position)

    fun track(width: Double) = axis.slice(first, position - width / 2, width)
    fun shifted(delta: Double) = (position + delta).coerceIn(minimum, maximum)
    fun resized(position: Double) = node.copy(size = if (node.side.first) position else length - position)
}

internal class DockArea(val key: Int, val bounds: Rect, val minimum: Pt) {
    val leaves = mutableListOf<DockLeaf>()
    val dividers = mutableListOf<DockDivider>()
}

/** Geometry is derived. Squeezing a window or collapsing a stack never changes its preferred sizes. */
internal class DockGeometry(
    private val panels: Map<String, PanelSpec>, private val center: Pt, private val style: WorkspaceStyle,
) {
    private class Measure(
        val node: DockNode, val minimum: Pt, val collapsed: Boolean = false,
        val pane: Measure? = null, val rest: Measure? = null,
    )

    private fun measure(node: DockNode): Measure = when (node) {
        DockCenter -> Measure(node, center)
        is DockTabs -> {
            val min = if (node.collapsed) Pt(style.header, style.header)
            else Pt(node.ids.maxOf { panels.getValue(it).minimum.x },
                maxOf(style.header, node.ids.maxOf { panels.getValue(it).minimum.y }))
            Measure(node, min, node.collapsed)
        }
        is DockSplit -> {
            val a = measure(node.pane)
            val b = measure(node.rest)
            val size = if (node.side.axis == Axis.HORIZONTAL)
                Pt(a.minimum.x + b.minimum.x, maxOf(a.minimum.y, b.minimum.y))
            else Pt(maxOf(a.minimum.x, b.minimum.x), a.minimum.y + b.minimum.y)
            Measure(node, size, a.collapsed && b.collapsed, a, b)
        }
    }

    fun minimum(root: DockNode) = measure(root).minimum

    private fun place(area: DockArea, m: Measure, box: Rect) {
        val node = m.node
        if (node !is DockSplit) {
            area.leaves += DockLeaf(node as? DockTabs, box)
            return
        }
        val axis = node.side.axis
        val length = axis.length(box)
        val a = checkNotNull(m.pane)
        val b = checkNotNull(m.rest)
        val first = if (node.side.first) a else b
        val second = if (node.side.first) b else a
        val minFirst = axis.coordinate(first.minimum)
        val minSecond = axis.coordinate(second.minimum)
        val preferred = when {
            first.collapsed -> minFirst
            second.collapsed -> length - minSecond
            node.side.first -> node.size
            else -> length - node.size
        }
        val split = DockDivider(node, box, preferred, minFirst, minSecond, !a.collapsed && !b.collapsed)
        place(area, first, split.first)
        place(area, second, split.second)
        area.dividers += split
    }

    /** Back to front. A detached window uses its own local origin and has no center. */
    fun areas(layout: DockLayout, bounds: Rect, window: Int = 0): List<DockArea> {
        val root = if (window == 0) layout.root else layout.frame(window)?.root ?: return emptyList()
        fun area(key: Int, tree: Measure, at: Rect) = DockArea(key, at, tree.minimum).also { place(it, tree, at) }
        val result = mutableListOf(area(window, measure(root), bounds))
        if (window == 0) for (frame in layout.floating) {
            val tree = measure(frame.root)
            val box = if (tree.collapsed) frame.bounds.copy(h = tree.minimum.y) else frame.bounds
            result += area(frame.key, tree, box.fit(bounds, tree.minimum))
        }
        return result
    }
}
