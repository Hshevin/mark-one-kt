package io.github.hshevin.marki

import kotlin.math.min

/** Painting, hit testing and tab insertion share the same strip, including overflow. */
internal class DockStrip(tabs: DockTabs, box: Rect, style: WorkspaceStyle) {
    val header = box.copy(h = min(box.h, style.header))
    private val button = min(header.h - 4.0, box.w / 6).coerceAtLeast(0.0)
    val close = Rect(box.right - button - 2, box.y + 2, button, button)
    val fold = close.translate(-button, 0.0)
    val menu = fold.translate(-button, 0.0)
    val grip = header.copy(w = min(18.0, box.w / 8))
    private val room = (menu.x - grip.right - 2).coerceAtLeast(0.0)
    private val count = (room / 52.0).toInt().coerceIn(1, tabs.ids.size)
    private val width = min(room / count, 140.0)
    private val first = (tabs.ids.indexOf(tabs.active) - count + 1).coerceAtLeast(0)
    val items = tabs.ids.subList(first, first + count).mapIndexed { index, id ->
        id to Rect(grip.right + width * index, header.y, width, header.h)
    }
}

internal data class DockPreview(
    val window: Int, val layout: DockLayout, val bounds: Rect, private val message: LocalizedString, val marker: Rect? = null,
) {
    val label get() = message.text
}

internal class DockResize(val base: DockLayout, val start: Pt) {
    var preview: DockLayout? = null
}

internal class DockDrag(
    val base: DockLayout, val window: Int, val group: DockTabs,
    val start: Pt, private val source: Rect, private val style: WorkspaceStyle, private val options: DockOptions,
) {
    var started = false
        private set
    var preview: DockPreview? = null

    fun moved(point: Pt): Boolean {
        if (!started && start.distanceTo(point) > options.dragThreshold) started = true
        return started
    }

    fun freeBounds(point: Pt): Rect {
        val old = base.frameOf(group.active)
        val whole = (old?.root as? DockTabs)?.ids == group.ids
        val width = if (whole) source.w else source.w.coerceIn(200.0, 340.0)
        val height = when {
            !whole -> source.h.coerceIn(160.0, 380.0)
            window != 0 -> source.h
            else -> checkNotNull(old).bounds.h
        }
        return Rect(point.x - (start.x - source.x).coerceIn(0.0, maxOf(0.0, width - 20)),
            point.y - (start.y - source.y).coerceIn(0.0, style.header), width, height)
    }

    private fun edge(box: Rect, p: Pt, depth: Double): DockSide? {
        if (!box.contains(p)) return null
        val distances = listOf(p.x - box.left, box.right - p.x, p.y - box.top, box.bottom - p.y)
        val side = DockSide.entries.minBy { distances[it.ordinal] }
        return side.takeIf { distances[it.ordinal] <= min(depth, side.axis.length(box) * .28) }
    }

    private fun split(side: DockSide, box: Rect, target: String?, frame: Int): DockDrop.Edge {
        val desired = side.axis.length(freeBounds(start))
        val size = min(desired, side.axis.length(box) * .4).coerceAtLeast(1.0)
        return DockDrop.Edge(side, size, target, frame)
    }

    /** No visible pane is removed or moved until release. Project the candidate to get the real
     * post-pruning bounds, including the effect of minima, rather than guessing half the old pane. */
    fun over(view: DockView, point: Pt): DockPreview? {
        val geometry = view.workspace.geometry
        val areas = geometry.areas(base, view.bounds, view.key)
        val under = areas.lastOrNull { area ->
            area.bounds.contains(point) && (area === areas.first() || (base.frame(area.key)?.root as? DockTabs)?.ids != group.ids)
        }
        val leaf = under?.leaves?.lastOrNull { it.bounds.contains(point) }
        val tabs = leaf?.tabs
        val target = tabs?.ids?.firstOrNull { it !in group.ids }
        val header = tabs != null && point.y < leaf.bounds.y + style.header
        val outer = edge(view.bounds, point, if (header) 7.0 else options.edge)
        val inner = leaf?.let { edge(it.bounds, point, options.edge * 1.5) }
        val drop = when {
            outer != null -> split(outer, view.bounds, null, view.key)
            tabs != null && target == null -> return null
            tabs != null && header -> {
                val strip = DockStrip(tabs, leaf.bounds, style)
                val before = strip.items.firstOrNull { (id, box) -> id !in group.ids && point.x < box.centerX }
                DockDrop.Tab(checkNotNull(target), before?.first)
            }
            inner != null -> split(inner, leaf.bounds, target ?: "", under.key)
            target != null -> DockDrop.Tab(target)
            view.key == 0 -> {
                val min = geometry.minimum(group)
                DockDrop.Free(freeBounds(point).fit(view.bounds, min))
            }
            else -> return null
        }
        val next = base.move(group, drop)
        if (next == base) return null
        val placed = geometry.areas(next, view.bounds, view.key).asSequence().flatMap { it.leaves }
            .firstOrNull { group.active in it.tabs?.ids.orEmpty() } ?: return null
        val marker = if (drop is DockDrop.Tab) {
            DockStrip(placed.tabs!!, placed.bounds, style).items.firstOrNull { it.first == group.active }?.second
        } else null
        val label = when (drop) {
            is DockDrop.Edge -> when (drop.side) {
                DockSide.LEFT -> DockStrings.left
                DockSide.RIGHT -> DockStrings.right
                DockSide.TOP -> DockStrings.top
                DockSide.BOTTOM -> DockStrings.bottom
            }
            is DockDrop.Tab -> if (group.active in tabs?.ids.orEmpty()) DockStrings.reorder else DockStrings.merge
            is DockDrop.Free -> DockStrings.free
        }
        return DockPreview(view.key, next, placed.bounds, label, marker)
    }
}
