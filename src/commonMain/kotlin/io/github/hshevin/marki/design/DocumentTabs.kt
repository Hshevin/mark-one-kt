package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** 显示文档和关闭操作。窄窗列出当前文档和全部文档菜单。方向键移动焦点，空格选择，拖放只报告意图。 */
fun Ui.documentTabs(
    id: String, name: String, tabs: DocumentTabs, size: Size = Size.Natural,
    onSelect: (String) -> Unit, onClose: (String) -> Unit, onDrop: ((DocumentDrop) -> Unit)? = null,
) {
    require(name.isNotBlank())
    val height = maxOf(theme.sizes.control, theme.type.label.lineHeight, theme.type.body.lineHeight)
    val list = ItemCollection(ids[id], name, tabs.items.size)
    val group = Group(documentPolicy(tabs, height))
    group.collection = list
    val row = Node(list.id, "DocumentTabs", theme, size, group)
    row.layer = GroupLayer(MotionPose.Identity)
    val path = ids.scope(id)
    val order = ControlEntry(list.id, revision = tabs.items.map { it.id })
    row.controls = order
    row.register = { _, at ->
        if (tabs.items.isNotEmpty() && at.h > 0) {
            val visible = tabs.bounds(at).visible.mapTo(mutableSetOf()) { it.index }
            val navigation = CollectionNavigation(at.h, tabs.items.size, revision = order.revision) {
                val doc = tabs.items[it]
                CollectionTarget("tab.${doc.id}", doc.id, it in visible)
            }
            bind(list.id, at, CollectionInput(state, list, navigation, path, scoped(null), order, port))
        }
    }
    add(row)
    child(row).idScope(id) {
        tabs.items.forEachIndexed { index, doc ->
            val key = ids["tab.${doc.id}"]
            val selected = doc.id == tabs.selected
            val member = CollectionMember(key, list.id, index, list.count, doc.title, Role.ITEM, true,
                selected, doc.title, doc.id)
            list.items[key] = member
            val drag = ids["drag.${doc.id}"]
            if (onDrop != null) reserve(drag, "DocumentDrag")
            val body = Node(key, "DocumentTab", theme, Size.Natural, ink = InkBounds.box, draw = { node, at, background ->
                val status = control(key, true, selected, Role.ITEM, doc.id, list.id)
                ink {
                    val face = if (onDrop != null && active(drag))
                        status.copy(hovered = true, pressed = pressedId == drag) else status
                    control(key, at, node.theme, background, face, false, true) { paintDocument(doc) }
                }
            })
            body.controls = member
            body.register = { _, box ->
                action(member, box, doc.title, selected, doc.title, member, { onSelect(doc.id) }, null, null)
                if (onDrop != null && box.w > 0 && box.h > 0) {
                    val owner = state
                    registerDrop(drag, box, tabs, order.box, doc, { onSelect(doc.id); owner.invalidate() }) {
                        onDrop(it)
                        owner.invalidate()
                    }
                }
            }
            add(body)
            if (doc.closable) tabIcon("close.${doc.id}", MarkIStrings.closeNamed(doc.title), Icon.CLOSE,
                doc.id, selected) { onClose(doc.id) }
        }
        if (tabs.items.size > 1) tabIcon("all", name, Icon.DOWN, null, false) {
            openMenu(tabs.items.map { doc ->
                MenuEntry(doc.id, doc.title, checked = doc.id == tabs.selected) { onSelect(doc.id) }
            })
        }
    }
}

private fun documentPolicy(tabs: DocumentTabs, height: Double) = LayoutPolicy { scope ->
    val slots = tabs.bounds(Rect(0.0, 0.0, scope.width, height))
    val byIndex = slots.visible.associateBy { it.index }
    val boxes = buildList<Rect?> {
        tabs.items.forEachIndexed { index, doc ->
            val slot = byIndex[index]
            add(slot?.bounds?.let { it.copy(w = it.w - (slot.close?.w ?: 0.0)) })
            if (doc.closable) add(slot?.close)
        }
        if (tabs.items.size > 1) add(slots.overflow)
    }
    boxes.forEachIndexed { i, box -> scope.measure(i, box?.w ?: 0.0) }
    LayoutResult(height) {
        boxes.forEachIndexed { i, box -> place(i, box?.x ?: 0.0, 0.0, if (box == null) 0.0 else this.height) }
    }
}

private fun ControlDraw.paintDocument(doc: DocumentTab) {
    if (bounds.w <= 0 || bounds.h <= 0) return
    val paint = theme.palette.button(ButtonStyle.QUIET, state)
    val surface = paint.fill ?: background
    panel(bounds, surface, paint.focus, theme.shape.corner, theme.shape.focus)
    if (doc.closable && state.selected && !state.focused && !state.hovered) {
        val seam = minOf(theme.shape.corner, bounds.w / 2)
        fill(bounds.copy(x = bounds.right - seam, w = seam), surface)
    }
    val pad = minOf(theme.space.sm, bounds.w / 2)
    if (bounds.w > 2 * pad) text(doc.title, bounds.copy(x = pad, w = bounds.w - 2 * pad),
        if (state.selected) theme.type.label else theme.type.body, paint.ink, surface)
}

private fun Ui.tabIcon(
    id: String, name: String, icon: Icon, subject: String?, highlighted: Boolean,
    action: ControlAction.() -> Unit,
) = control(id, name, hint = name, subject = subject, measure = { ControlSize(0.0, 0.0) },
    onPress = action) {
    if (bounds.w > 0 && bounds.h > 0) {
        val paint = buttonPaint(ButtonStyle.QUIET, highlighted || menuOpen)
        panel(bounds, paint.fill ?: background, paint.focus, theme.shape.corner, theme.shape.focus)
        if (highlighted && !state.focused && !state.hovered) {
            fill(bounds.copy(w = minOf(bounds.w / 2, theme.shape.corner)), paint.fill ?: background)
        }
        icon(icon, bounds, paint.ink)
    }
}

private fun ControlRegistration.registerDrop(
    key: String, box: Rect, tabs: DocumentTabs, row: Rect, doc: DocumentTab,
    select: () -> Unit, drop: (DocumentDrop) -> Unit,
) {
    val offset = origin
    var pressedAt: Pt? = null
    var last = Pt.ZERO
    var dragging = false
    preview(key, doc.title, box, doc.id, cancel = {}, finish = {
        if (dragging) drop(DocumentDrop(doc.id, tabs.bounds(row).tabAt(last)?.id, last + offset, !row.contains(last)))
    }) { point ->
        val start = pressedAt
        last = point
        if (start == null) {
            pressedAt = point
            select()
        } else if (start.distanceTo(point) >= 4.0) dragging = true
    }
}
