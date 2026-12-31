package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** The only design object that borrows a Scene. Event handlers must capture UiState instead. */
@FrameDsl
internal class Frame(
    val scene: Scene, val state: UiState, val area: Rect, val observer: LayoutObserver?,
    private val overlay: Rect? = null, scroll: ScrollState = state.scroll,
) {
    val viewport = Rect(0.0, 0.0, area.w, area.h)
    val pageScroll get() = overlay == null
    var port = ScrollPort(scroll, overlay ?: viewport)
        private set
    private val focus = if (state.popup == null) state.host?.visualFocus else null
    private var clip: PaintClip? = null
    internal val paintViewport get() = clip?.pixels

    fun absolute(box: Rect) = box.translate(area.x, area.y)

    fun paint(node: Node, parent: String?, background: Rgba, nestedScrolls: Boolean = false) = clipped(viewport) {
        if (scene.acceptsInput && state.host != null && (port.scrollable || nestedScrolls))
            node.tabs?.let { state.input.tabs(TabLayout(it, port, scene.scoped(null))) }
        visit(node, parent, background)
    }

    // Read the clip after inside/groupLayer, including any enclosing embedded region or dialog.
    // Diagnostics and retained layers need the whole source. A drawing-only transform keeps
    // the input clip in its original coordinates, so it cannot bound the transformed ink.
    private inline fun clipped(box: Rect, draw: () -> Unit) {
        val previous = clip
        clip = if (observer != null || !scene.directDrawing) null
            else PaintClip(scene, box)
        try { draw() } finally { clip = previous }
    }

    private fun visit(node: Node, parent: String?, background: Rgba) {
        val limit = clip?.pixels
        if (limit != null && node.paintBounds?.overlaps(limit) == false) return
        val layout = node.layoutMotion
        layout?.place(node, scene, port.scroll.offset)
        val layer = node.layer
        if (layer != null) composite(node, layer) {
            clipped(node.bounds) { paintContent(node, parent, background) }
        } else if (layout != null) {
            val box = node.bounds
            if (box.w <= 0 || box.h <= 0) return
            scene.clippedGroup(box) {
                clipped(box) { paintContent(node, parent, background) }
            }
        } else paintContent(node, parent, background)
    }

    val inputs = ControlRegistration(this)
    private val visuals = ControlInk(this)

    // A retained host may also be measuring damage during a layout pass.
    // Only that pass borrows an ink trace. Normal paints run directly.
    inline fun ink(crossinline paint: ControlInk.() -> Unit) {
        if (scene.measuringLayout) state.layoutInk.paint(scene, false) { visuals.paint() }
        else visuals.paint()
    }

    private var ancestor: InputRoute? = null

    fun bind(id: String, box: Rect, target: InputTarget, subject: String? = null) {
        if (!scene.acceptsInput) return
        val route = InputRoute(id, scene.scoped(subject), target, ancestor, scene.nativeClip(box), scene.inputProjection, port)
        state.input.bind(route)
        ancestor = route
    }

    private fun paintContent(node: Node, parent: String?, background: Rgba) {
        val outer = ancestor
        try {
            if (scene.acceptsInput) {
                if (outer != null) state.input.enclose(node.id, node.field, outer)
                node.register?.invoke(inputs, node, node.bounds)
            }
            val branch = node.tabs
            if (branch?.block == true && scene.describing && scene.acceptsInput) {
                val pending = state.binding.destination as? TabStop
                if (pending?.block == true && pending.id == node.id && pending.revision == branch.revision &&
                    pending.subject == scene.scoped(branch.subject) && scene.nativeClip(node.bounds) != null)
                    state.binding.acceptFocus(scene, pending, node.id)
                scene.tabBlock(node.id) { paintNode(node, parent, background) }
            } else paintNode(node, parent, background)
        } finally {
            ancestor = outer
        }
    }

    private fun paintNode(node: Node, parent: String?, background: Rgba) {
        val box = node.bounds
        if (observer != null) {
            val layer = when {
                overlay != null -> Layer.OVERLAY
                node.customDrawing -> Layer.CUSTOM
                node.id == port.contentId || parent == null && state.scroll.maximum > 0 -> Layer.SCROLL
                else -> Layer.CONTENT
            }
            val visible = if (overlay == null) box else box.intersection(overlay)
            if (visible != null) {
                val view = if (port.outer == null) area else {
                    val clip = scene.nativeClip(port.box)
                    val origin = scene.offset
                    if (clip == null) Rect(area.x, area.y, 0.0, 0.0)
                    else absolute(clip.translate(-origin.x, -origin.y))
                }
                observer.placed(Placement(node.id, parent, node.component, absolute(visible), view,
                    node.minimum, node.minHeight, layer))
            }
        }
        val theme = node.theme
        val panel = node.group?.panel == true
        val fill = if (panel) theme.palette.surface else background
        val limit = clip?.pixels
        if (node.group == null || paintsBox(box)) {
            if (panel) ink { outlined(box, fill, theme.palette.divider, theme.shape.panel, theme.shape.border) }
            // An ordinary foreground action can occlude a sibling scroll view. Do not
            // duplicate every hit inside the scroll view or retain its callback.
            val first = if (state.input.needsCover(ancestor)) scene.hitCount else -1
            node.draw(this, node, box, fill)
            if (first >= 0) state.input.cover(ancestor, scene, first)
        }
        node.group?.scroll?.let { return paintScroll(it, fill) }
        val following = if (scene.describing && scene.acceptsInput)
            node.group?.collection?.describe(this, node) else null
        val index = node.paintIndex
        if (limit != null && index != null) {
            index.visit(node.children, limit) { visit(it, node.id, fill) }
        } else for (child in node.children) visit(child, node.id, fill)
        following?.publish(this)
    }

    private fun paintScroll(plan: ScrollPlan, background: Rgba) {
        val node = plan.node
        val box = node.bounds
        val inner = box.copy(w = plan.content.width)
        val previous = port
        port = ScrollPort(plan.scroll, inner, previous, plan.content.id)
        try {
            scene.clippedGroup(inner) {
                clipped(inner) { visit(plan.content, node.id, background) }
            }
        } finally { port = previous }
        val owner = state
        plan.scroll.bar(scene, "${node.id}.scroll", MarkIStrings.scrollBar(plan.name),
            Rect(inner.right, box.y, box.w - inner.w, box.h), owner::invalidate)
    }

    fun paintsBox(box: Rect): Boolean {
        val limit = clip?.pixels ?: return true
        return box.overlaps(limit)
    }

    fun paintsLabel(box: Rect, style: TextStyle, origin: Pt = Pt.ZERO) =
        clip?.containsLine(box, origin, style.size) != false

    fun paragraph(
        id: String, lines: List<String>, box: Rect, style: TextStyle, color: Rgba, background: Rgba,
        overflow: Overflow, alwaysPaint: List<Int> = emptyList(),
    ) {
        val range = clip?.lines(box, style, lines.size) ?: lines.indices
        fun line(index: Int) {
            val at = Rect(box.x, box.y + index * style.lineHeight, box.w, style.lineHeight)
            label(id, lines[index], at, style, color, background, overflow)
        }
        // Merge the exceptional indices with the ordinary slice in source order. Ink can
        // overlap in either direction. Even a full diagnostic pass must draw each line once.
        var next = 0
        while (next < alwaysPaint.size && alwaysPaint[next] < range.first) line(alwaysPaint[next++])
        for (index in range) line(index)
        while (next < alwaysPaint.size) {
            val index = alwaysPaint[next++]
            if (index > range.last) line(index)
        }
    }

    fun label(
        id: String, value: String, at: Rect, style: TextStyle, color: Rgba, background: Rgba,
        overflow: Overflow = Overflow.ERROR, enabled: Boolean = true, center: Boolean = false,
        relativeTo: Pt = Pt.ZERO,
    ) {
        if (paintsLabel(at, style, relativeTo) || value.hasUnboundedInk()) {
            scene.label(value, at, style.size, color, style.strong, center, style.italic)
        }
        if (observer != null) {
            val width = scene.labelWidth(value, style.size, style.strong, style.italic)
            observer.label(LabelMetrics(id, absolute(at.translate(relativeTo.x, relativeTo.y)), width, style, color,
                background, overflow, enabled))
        }
    }

    fun control(
        id: String, enabled: Boolean, selected: Boolean, role: Role, subject: String?, listId: String? = null,
    ): ControlState {
        val over = enabled && scene.active(id)
        val focused = enabled && matchesFocus(id, role, subject, listId)
        return ControlState(enabled, over, over && state.host?.pressedId == id, selected, focused)
    }

    // The serial is live, but its node still describes the last published frame. Match the
    // identity being painted now, including the list owning a row. Labels and indices may move.
    private fun matchesFocus(id: String, role: Role, subject: String?, listId: String?): Boolean {
        if (listId != null && state.input.acceptsFocus(scene, listId, id)) return true
        val pending = state.binding.destination as? TabStop
        if (pending != null && !pending.block && pending.parent == listId && pending.id == id && pending.role == role &&
            pending.subject == scene.scoped(subject) && state.binding.acceptFocus(scene, pending, id)) return true
        val node = focus ?: return false
        val old = node.info
        if (old.id != id || old.role != role || old.parent != listId || old.subject != scene.scoped(subject)) return false
        if (listId == null) return node.parent == 0L
        val list = state.host?.semantics?.nodes?.firstOrNull { it.serial == node.parent } ?: return false
        return list.parent == 0L && list.info.subject == scene.scoped(null) &&
            (list.info.role == Role.LIST || state.input[listId] is FocusTarget)
    }
}

internal fun Scene.outlined(at: Rect, fill: Rgba, stroke: Rgba?, radius: Double, width: Double) {
    if (stroke == null || width <= 0) return rounded(at, fill, radius)
    rounded(at, stroke, radius)
    rounded(at.outset(-width), fill, (radius - width).coerceAtLeast(0.0))
}
