package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** The only design object that borrows a Scene. Event handlers must capture UiState instead. */
internal class Frame(
    val scene: Scene, val state: UiState, val area: Rect, val observer: LayoutObserver?,
) {
    val viewport = Rect(0.0, 0.0, area.w, area.h)

    fun absolute(box: Rect) = box.translate(area.x, area.y)

    fun paint(node: Node, parent: String?, background: Rgba) {
        val box = node.bounds
        if (observer != null) {
            val layer = when {
                node.component == "Custom" -> Layer.CUSTOM
                parent == null && state.scroll.maximum > 0 -> Layer.SCROLL
                else -> Layer.CONTENT
            }
            observer.placed(Placement(node.id, parent, node.component, absolute(box), area, node.minimum, node.minHeight, layer))
        }
        val theme = node.theme
        val fill = if (node.group?.panel == true) {
            scene.outlined(box, theme.palette.surface, theme.palette.divider, theme.shape.panel, theme.shape.border)
            theme.palette.surface
        } else background
        node.draw(this, node, box, fill)
        for (child in node.children) paint(child, node.id, fill)
    }

    fun label(
        id: String, value: String, at: Rect, style: TextStyle, color: Rgba, background: Rgba,
        overflow: Overflow = Overflow.ERROR, enabled: Boolean = true, center: Boolean = false,
        relativeTo: Pt = Pt.ZERO,
    ) {
        scene.label(value, at, style.size, color, style.strong, center)
        if (observer != null) {
            val width = scene.labelWidth(value, style.size, style.strong)
            observer.label(LabelMetrics(id, absolute(at.translate(relativeTo.x, relativeTo.y)), width, style, color,
                background, overflow, enabled))
        }
    }

    fun control(id: String, enabled: Boolean, selected: Boolean): ControlState {
        val surface = state.host
        val over = enabled && scene.active(id)
        val focused = surface?.semantics?.let { tree ->
            tree.focus?.let { serial -> tree.nodes.firstOrNull { it.serial == serial }?.info?.id == id }
        } == true
        return ControlState(enabled, over, over && surface?.pressedId == id, selected, focused)
    }
}

internal fun Scene.outlined(at: Rect, fill: Rgba, stroke: Rgba?, radius: Double, width: Double) {
    if (stroke == null || width <= 0) return rounded(at, fill, radius)
    rounded(at, stroke, radius)
    rounded(at.outset(-width), fill, (radius - width).coerceAtLeast(0.0))
}
