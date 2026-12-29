package io.github.hshevin.marki

/** Keyboard and screen-reader equivalents for adjustments that normally require a drag.
 * Entries refer to one committed tree and expire if a different layout replaces it. */
internal fun DockView.adjustments(tabs: DockTabs): List<MenuEntry> {
    if (workspace.docking == null) return emptyList()
    val base = workspace.layout
    val id = tabs.active
    val result = mutableListOf<MenuEntry>()
    fun entry(key: String, name: LocalizedString, enabled: Boolean = true, target: String? = null,
              compact: LocalizedString? = null, change: () -> DockLayout) {
        fun label() = if (target == null) name.text else name(target)
        val item = MenuEntry("${prefix}adjust/$key", label(), enabled = enabled) {
            if (workspace.layout === base && !retired) workspace.update(change())
        }.withLabel(::label)
        if (target != null && compact != null) item.withNarrowLabel { compact.text to target }
        result += item
    }

    val at = tabs.ids.indexOf(id)
    if (tabs.ids.size > 1) {
        for (offset in listOf(-1, 1)) {
            val next = at + offset
            entry("tab/$offset", if (offset < 0) DockStrings.previous else DockStrings.next, next in tabs.ids.indices) {
                val ids = tabs.ids.toMutableList()
                ids.add(next, ids.removeAt(at))
                base.replace(tabs, tabs.copy(ids = ids))
            }
        }
        val other = tabs.ids.first { it != id }
        for (side in listOf(DockSide.RIGHT, DockSide.BOTTOM)) {
            val horizontal = side == DockSide.RIGHT
            entry("split/$side", if (horizontal) DockStrings.splitRight else DockStrings.splitBelow) {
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
        val horizontal = split.axis == Axis.HORIZONTAL
        val title = workspace.panels.getValue(node.pane.panels().first()).title
        for (delta in listOf(24, -24)) {
            val value = (split.position + sign * delta).coerceIn(split.minimum, split.maximum)
            val label = if (horizontal) {
                if (delta > 0) DockStrings.increaseWidth else DockStrings.decreaseWidth
            } else if (delta > 0) DockStrings.increaseHeight else DockStrings.decreaseHeight
            val compact = if (horizontal) {
                if (delta > 0) DockStrings.widenPane else DockStrings.narrowPane
            } else if (delta > 0) DockStrings.raisePane else DockStrings.lowerPane
            entry("divider/$index/$delta", label, value != split.position, title, compact) {
                base.replace(node, divider.resized(value))
            }
        }
    }
    val frame = base.floating.firstOrNull { it.key == area.key }
    if (frame != null) {
        val box = area.bounds
        fun floating(name: LocalizedString, proposed: Rect) {
            val next = proposed.fit(bounds, area.minimum)
            entry("float/${result.size}", name, next != box) {
                base.placeFrame(area.key, if (tabs.collapsed) next.copy(h = frame.bounds.h) else next)
            }
        }
        floating(DockStrings.moveLeft, box.translate(-24.0, 0.0))
        floating(DockStrings.moveRight, box.translate(24.0, 0.0))
        floating(DockStrings.moveUp, box.translate(0.0, -24.0))
        floating(DockStrings.moveDown, box.translate(0.0, 24.0))
        if (!tabs.collapsed) {
            floating(DockStrings.wider, box.copy(w = box.w + 24))
            floating(DockStrings.narrower, box.copy(w = box.w - 24))
            floating(DockStrings.taller, box.copy(h = box.h + 24))
            floating(DockStrings.shorter, box.copy(h = box.h - 24))
        }
    }
    return result
}
