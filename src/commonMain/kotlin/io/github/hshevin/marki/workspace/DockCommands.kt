package io.github.hshevin.marki

/** Keyboard and screen-reader equivalents for adjustments that normally require a drag.
 * Entries refer to one committed tree and expire if a different layout replaces it. */
internal fun DockView.adjustments(tabs: DockTabs): List<MenuEntry> {
    if (workspace.docking == null) return emptyList()
    val base = workspace.layout
    val id = tabs.active
    val result = mutableListOf<MenuEntry>()
    fun entry(key: String, name: String, enabled: Boolean = true, change: () -> DockLayout) {
        result += MenuEntry("${prefix}adjust/$key", name, enabled = enabled) {
            if (workspace.layout === base && !retired) workspace.update(change())
        }
    }

    val at = tabs.ids.indexOf(id)
    if (tabs.ids.size > 1) {
        for (offset in listOf(-1, 1)) {
            val next = at + offset
            entry("tab/$offset", if (offset < 0) "标签前移" else "标签后移", next in tabs.ids.indices) {
                val ids = tabs.ids.toMutableList()
                ids.add(next, ids.removeAt(at))
                base.replace(tabs, tabs.copy(ids = ids))
            }
        }
        val other = tabs.ids.first { it != id }
        for (side in listOf(DockSide.RIGHT, DockSide.BOTTOM)) {
            val horizontal = side == DockSide.RIGHT
            entry("split/$side", if (horizontal) "拆到标签组右侧" else "拆到标签组下方") {
                base.move(DockTabs(listOf(id)), DockDrop.Edge(side, if (horizontal) 200.0 else 160.0, other))
            }
        }
    }
    val area = workspace.geometry.areas(base, bounds, key).firstOrNull {
        it.leaves.any { leaf -> leaf.tabs?.active == id }
    } ?: return result
    for ((index, divider) in area.dividers.withIndex()) {
        if (!divider.adjustable) continue
        val split = divider.split
        val node = divider.node
        val inPane = node.pane.tabs(id) != null
        if (!inPane && node.rest.tabs(id) == null) continue
        val sign = if (inPane == node.side.first) 1 else -1
        val dimension = if (split.axis == Axis.HORIZONTAL) "宽度" else "高度"
        val title = workspace.panels.getValue(node.pane.panels().first()).title
        for (delta in listOf(24, -24)) {
            val value = (split.position + sign * delta).coerceIn(split.minimum, split.maximum)
            val label = if (delta > 0) "增加" else "减小"
            entry("divider/$index/$delta", "$label$dimension · ${title}分栏", value != split.position) {
                base.replace(node, divider.resized(value))
            }
        }
    }
    val frame = base.floating.firstOrNull { it.key == area.key }
    if (frame != null) {
        val box = area.bounds
        fun floating(name: String, proposed: Rect) {
            val next = proposed.fit(bounds, area.minimum)
            entry("float/${result.size}", name, next != box) {
                base.placeFrame(area.key, if (tabs.collapsed) next.copy(h = frame.bounds.h) else next)
            }
        }
        floating("浮窗左移", box.translate(-24.0, 0.0))
        floating("浮窗右移", box.translate(24.0, 0.0))
        floating("浮窗上移", box.translate(0.0, -24.0))
        floating("浮窗下移", box.translate(0.0, 24.0))
        if (!tabs.collapsed) {
            floating("增加浮窗宽度", box.copy(w = box.w + 24))
            floating("减小浮窗宽度", box.copy(w = box.w - 24))
            floating("增加浮窗高度", box.copy(h = box.h + 24))
            floating("减小浮窗高度", box.copy(h = box.h - 24))
        }
    }
    return result
}
