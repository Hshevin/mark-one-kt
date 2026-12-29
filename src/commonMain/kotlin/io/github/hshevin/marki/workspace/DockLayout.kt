package io.github.hshevin.marki

/** The size of a dock is measured from this edge, in logical units. */
enum class DockSide {
    LEFT, RIGHT, TOP, BOTTOM;

    internal val axis get() = if (this == LEFT || this == RIGHT) Axis.HORIZONTAL else Axis.VERTICAL
    internal val first get() = this == LEFT || this == TOP
}

/** Initial placement. Refer to an earlier declaration to split just its pane or share its tabs. */
sealed interface Dock {
    data class Edge(val side: DockSide, val size: Double, val beside: String? = null) : Dock {
        init { require(size.validSize()) }
    }

    data class Tab(val with: String) : Dock
    data class Floating(val bounds: Rect) : Dock {
        init { require(bounds.validPlacement()) }
    }

    companion object {
        fun left(width: Double = 200.0, beside: String? = null) = Edge(DockSide.LEFT, width, beside)
        fun right(width: Double = 240.0, beside: String? = null) = Edge(DockSide.RIGHT, width, beside)
        fun top(height: Double = 160.0, beside: String? = null) = Edge(DockSide.TOP, height, beside)
        fun bottom(height: Double = 180.0, beside: String? = null) = Edge(DockSide.BOTTOM, height, beside)
    }
}

internal const val MAX_PANELS = 256
internal const val MAX_PANEL_ID = 256
internal fun Double.validSize() = this > 0 && this <= 1_000_000.0
internal fun Rect.validPlacement() = x in -1e7..1e7 && y in -1e7..1e7 && w.validSize() && h.validSize()

internal data class PanelSpec(
    val id: String, val title: String, val dock: Dock, val minimum: Pt, val visible: Boolean,
) {
    init {
        require(id.isNotBlank() && id.length <= MAX_PANEL_ID && title.isNotBlank())
        require(minimum.x.validSize() && minimum.y.validSize())
    }
}

// Each panel belongs to exactly one stack or the closed set. Only the main tree has a center.
// The first child of a split is always the sized subtree, regardless of its physical side.
internal sealed interface DockNode
internal data object DockCenter : DockNode
internal data class DockTabs(
    val ids: List<String>, val active: String = ids.first(), val collapsed: Boolean = false,
) : DockNode
internal data class DockSplit(
    val side: DockSide, val size: Double, val pane: DockNode, val rest: DockNode,
) : DockNode
internal data class DockFrame(val key: Int, val bounds: Rect, val root: DockNode)

internal fun DockNode.tabs(id: String): DockTabs? = when (this) {
    DockCenter -> null
    is DockTabs -> takeIf { id in ids }
    is DockSplit -> pane.tabs(id) ?: rest.tabs(id)
}

internal fun DockNode.panels(): List<String> = when (this) {
    DockCenter -> emptyList()
    is DockTabs -> ids
    is DockSplit -> pane.panels() + rest.panels()
}

private fun DockNode.without(ids: Set<String>): DockNode? = when (this) {
    DockCenter -> this
    is DockTabs -> {
        val keep = this.ids.filterNot(ids::contains)
        when {
            keep.isEmpty() -> null
            keep.size == this.ids.size -> this
            else -> copy(ids = keep, active = if (active in keep) active else keep[this.ids.indexOf(active).coerceAtMost(keep.lastIndex)])
        }
    }
    is DockSplit -> {
        val next = pane.without(ids)
        val other = rest.without(ids)
        when {
            next == null -> other
            other == null -> next
            next === pane && other === rest -> this
            else -> copy(pane = next, rest = other)
        }
    }
}

private fun DockNode.replace(target: DockNode, replacement: DockNode): DockNode = when {
    this === target -> replacement
    this is DockSplit -> {
        val a = pane.replace(target, replacement)
        val b = rest.replace(target, replacement)
        if (a === pane && b === rest) this else copy(pane = a, rest = b)
    }
    else -> this
}

internal sealed interface DockDrop {
    // A null target wraps the root of a frame. An empty target splits the center alone.
    data class Edge(val side: DockSide, val size: Double, val target: String? = null, val frame: Int = 0) : DockDrop
    data class Tab(val target: String, val before: String? = null) : DockDrop
    data class Free(val bounds: Rect, val native: Boolean = false) : DockDrop
}

internal data class DockLayout(
    val root: DockNode = DockCenter,
    val floating: List<DockFrame> = emptyList(),
    val detached: List<DockFrame> = emptyList(),
    val closed: Set<String> = emptySet(),
) {
    fun frameOf(id: String) = floating.firstOrNull { it.root.tabs(id) != null }
        ?: detached.firstOrNull { it.root.tabs(id) != null }

    fun tabs(id: String) = root.tabs(id) ?: frameOf(id)?.root?.tabs(id)
    fun panels() = root.panels() + (floating + detached).flatMap { it.root.panels() }
    fun frame(key: Int) = floating.find { it.key == key } ?: detached.find { it.key == key }

    private fun mapTrees(transform: (DockNode) -> DockNode?): DockLayout {
        fun map(frames: List<DockFrame>) = frames.mapNotNull { frame ->
            transform(frame.root)?.let { frame.copy(root = it) }
        }
        return copy(root = checkNotNull(transform(root)), floating = map(floating), detached = map(detached))
    }

    fun replace(node: DockNode, next: DockNode) = mapTrees { it.replace(node, next) }

    fun front(id: String): DockLayout {
        val frame = floating.firstOrNull { it.root.tabs(id) != null } ?: return this
        return if (frame === floating.last()) this else copy(floating = (floating - frame) + frame)
    }

    fun select(id: String): DockLayout {
        val tabs = tabs(id) ?: return this
        return replace(tabs, tabs.copy(active = id, collapsed = false)).front(id)
    }

    fun collapse(id: String, collapsed: Boolean): DockLayout {
        val tabs = tabs(id) ?: return this
        return replace(tabs, tabs.copy(collapsed = collapsed))
    }

    fun remove(ids: Set<String>) = mapTrees { it.without(ids) }.copy(closed = closed - ids)
    fun close(ids: Set<String>) = remove(ids).copy(closed = closed + ids)

    fun placeFrame(key: Int, bounds: Rect): DockLayout {
        fun move(frames: List<DockFrame>) = frames.map { if (it.key == key) it.copy(bounds = bounds) else it }
        return copy(floating = move(floating), detached = move(detached))
    }

    /** Resolve the target *after* pruning the source. A missing target never loses the source. */
    fun move(group: DockTabs, drop: DockDrop, activate: Boolean = true): DockLayout {
        val next = remove(group.ids.toSet())
        val stack = group.copy(collapsed = false)
        return when (drop) {
            is DockDrop.Edge -> {
                val target = when (drop.target) {
                    null -> if (drop.frame == 0) next.root else next.frame(drop.frame)?.root
                    "" -> DockCenter
                    else -> next.tabs(drop.target)
                } ?: return this
                next.replace(target, DockSplit(drop.side, drop.size, stack, target)).front(stack.active)
            }
            is DockDrop.Tab -> {
                val target = next.tabs(drop.target) ?: return this
                val pos = target.ids.indexOf(drop.before).takeIf { it >= 0 } ?: target.ids.size
                val ids = target.ids.toMutableList().apply { addAll(pos, stack.ids) }
                val merged = if (activate) DockTabs(ids, stack.active) else target.copy(ids = ids)
                next.replace(target, merged).front(stack.active)
            }
            is DockDrop.Free -> {
                val old = frameOf(stack.active)
                val reuse = old != null && next.frame(old.key) == null && (old in detached) == drop.native
                val key = if (reuse) old!!.key else (1..MAX_PANELS).first { next.frame(it) == null }
                val frame = DockFrame(key, drop.bounds, stack)
                if (drop.native) next.copy(detached = next.detached + frame)
                else next.copy(floating = next.floating + frame)
            }
        }
    }

    fun open(panel: PanelSpec, activate: Boolean = true): DockLayout {
        if (tabs(panel.id) != null) return select(panel.id)
        val drop = when (val at = panel.dock) {
            is Dock.Edge -> DockDrop.Edge(at.side, at.size, at.beside?.takeIf { tabs(it) != null })
            is Dock.Tab -> if (tabs(at.with) != null) DockDrop.Tab(at.with) else DockDrop.Edge(DockSide.RIGHT, 240.0)
            is Dock.Floating -> DockDrop.Free(at.bounds)
        }
        return move(DockTabs(listOf(panel.id)), drop, activate)
    }

    /** Also used to construct defaults. Closing an old panel is distinct from adding a new one. */
    fun reconcile(panels: Map<String, PanelSpec>): DockLayout {
        val known = panels().toSet() + closed
        var next = remove(known - panels.keys)
        for ((id, panel) in panels) {
            if (id !in known) next = if (panel.visible) next.open(panel, activate = false)
                else next.copy(closed = next.closed + id)
        }
        return next
    }
}
