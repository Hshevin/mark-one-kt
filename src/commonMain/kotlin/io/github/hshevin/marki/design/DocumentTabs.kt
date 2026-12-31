package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** 显示文档和关闭操作。窄窗列出当前文档和全部文档菜单。方向键移动焦点，空格选择，拖动时 onMove 报告目标索引，取消时回报原索引。onDrag 报告拖动位置，结束时在 onDrop 前传回 null。drawTab 只绘制，关闭按钮隐藏时仍可用键盘和读屏操作。 */
fun Ui.documentTabs(
    id: String, name: String, tabs: DocumentTabs, size: Size = Size.Natural,
    onSelect: (String) -> Unit, onClose: (String) -> Unit, onDrop: ((DocumentDrop) -> Unit)? = null,
    onMove: ((id: String, index: Int) -> Unit)? = null,
    onDrag: ((DocumentDrop?) -> Unit)? = null,
    drawTab: (ControlDraw.(DocumentTab, DocumentTabClose?) -> Unit)? = null,
) {
    require(name.isNotBlank())
    val height = maxOf(theme.sizes.control, theme.type.label.lineHeight, theme.type.body.lineHeight)
    val list = ItemCollection(ids[id], name, tabs.items.size)
    val group = Group(documentPolicy(tabs, height))
    group.collection = list
    val path = ids.scope(id)
    val draggable = onDrop != null || onMove != null || onDrag != null
    val row = Node(list.id, "DocumentTabs", theme, size, group)
    row.layer = GroupLayer(MotionPose.Identity)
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
            if (draggable) reserve(drag, "DocumentDrag")
            val closeKey = path["close.${doc.id}"]
            val card = Node(ids["face.${doc.id}"], "DocumentTab", theme, Size.Natural,
                Group(tabPolicy(tabs.style.closeWidth)), draw = paint@{ node, at, background ->
                    if (at.w <= 0 || at.h <= 0) return@paint
                    val status = control(key, true, selected, Role.ITEM, doc.id, list.id)
                    val close = if (doc.closable) control(closeKey, true, false, Role.BUTTON, doc.id) else null
                    ink {
                        val hovered = status.hovered || close?.hovered == true || draggable && active(drag)
                        val face = status.copy(hovered = hovered, pressed = status.pressed || draggable && pressedId == drag)
                        val visible = tabs.style.closeVisibility == CloseVisibility.ALWAYS || hovered ||
                            face.selected || close?.focused == true || close?.pressed == true
                        val button = if (visible && close != null) DocumentTabClose(
                            node.children[1].bounds.translate(-at.x, -at.y), close) else null
                        control(node.id, at, node.theme, background, face, false, true) {
                            if (drawTab == null) paintDocument(doc, button) else drawTab(doc, button)
                        }
                    }
                })
            add(card)
            val children = child(card)
            val body = Node(key, "DocumentSelect", theme, Size.Natural)
            body.controls = member
            body.register = { _, box ->
                action(member, box, doc.title, selected, doc.title, member, { onSelect(doc.id) }, null, null)
                if (draggable && box.w > 0 && box.h > 0)
                    registerDrop(drag, box, tabs, order.box, index, onSelect, onMove, onDrag, onDrop)
            }
            children.add(body)
            if (doc.closable) {
                val close = ControlEntry(closeKey, Role.BUTTON, doc.id)
                val label = MarkIStrings.closeNamed(doc.title)
                children.add(Node(close.id, "DocumentClose", theme, Size.Natural).also {
                    it.controls = close
                    it.register = { _, box ->
                        action(close, box, label, false, label, null, { onClose(doc.id) }, null, null)
                    }
                })
            }
        }
        if (tabs.items.size > 1) control("all", name, hint = name, measure = { ControlSize(0.0, 0.0) }, onPress = {
            openMenu(tabs.items.map { doc ->
                MenuEntry(doc.id, doc.title, checked = doc.id == tabs.selected) { onSelect(doc.id) }
            })
        }) {
            if (bounds.w > 0 && bounds.h > 0) {
                val paint = buttonPaint(ButtonStyle.QUIET, menuOpen)
                panel(bounds, paint.fill ?: background, paint.focus, theme.shape.corner, theme.shape.focus)
                icon(Icon.DOWN, bounds, paint.ink)
            }
        }
        if (tabs.insertion != null) add(Node(ids["insertion"], "DocumentInsertion", theme, Size.Natural) { node, at, _ ->
            if (at.w > 0 && at.h > 0) ink { fill(at, node.theme.palette.accent) }
        })
    }
}

private fun documentPolicy(tabs: DocumentTabs, height: Double) = LayoutPolicy { scope ->
    val slots = tabs.bounds(Rect(0.0, 0.0, scope.width, height))
    val byIndex = slots.visible.associateBy { it.index }
    val boxes = buildList<Rect?> {
        for (index in tabs.items.indices) add(byIndex[index]?.bounds)
        if (tabs.items.size > 1) add(slots.overflow)
        if (tabs.insertion != null) add(slots.insertionLine(tabs.insertion))
    }
    boxes.forEachIndexed { i, box -> scope.measure(i, box?.w ?: 0.0) }
    LayoutResult(height) {
        boxes.forEachIndexed { i, box -> place(i, box?.x ?: 0.0, 0.0, if (box == null) 0.0 else this.height) }
    }
}

private fun tabPolicy(closeWidth: Double) = LayoutPolicy { scope ->
    val close = if (scope.count == 2) minOf(closeWidth, scope.width) else 0.0
    val body = scope.width - close
    scope.measure(0, body)
    if (scope.count == 2) scope.measure(1, close)
    LayoutResult(0.0) {
        place(0, 0.0, 0.0, height)
        if (count == 2) place(1, body, 0.0, height)
    }
}

private fun ControlDraw.paintDocument(doc: DocumentTab, close: DocumentTabClose?) {
    val paint = theme.palette.button(ButtonStyle.QUIET, state)
    val surface = paint.fill ?: background
    panel(bounds, surface, paint.focus, theme.shape.corner, theme.shape.focus)
    val end = close?.bounds?.left ?: bounds.w
    val pad = minOf(theme.space.sm, end / 2)
    if (end > 2 * pad) text(doc.title, bounds.copy(x = pad, w = end - 2 * pad),
        if (state.selected) theme.type.label else theme.type.body, paint.ink, surface)
    if (close != null) {
        val button = theme.palette.button(ButtonStyle.QUIET, close.state)
        panel(close.bounds, button.fill ?: surface, button.focus, theme.shape.corner, theme.shape.focus)
        icon(Icon.CLOSE, close.bounds, button.ink)
    }
}

private fun ControlRegistration.registerDrop(
    key: String, box: Rect, tabs: DocumentTabs, row: Rect, index: Int, select: (String) -> Unit,
    move: ((String, Int) -> Unit)?, drag: ((DocumentDrop?) -> Unit)?, drop: ((DocumentDrop) -> Unit)?,
) {
    val owner = state
    val offset = origin
    val doc = tabs.items[index]
    val pitch = minOf(tabs.style.maxPitch, (row.w - tabs.reserved) / tabs.items.size)
    val reorder = move != null && tabs.items.size > 1 && !tabs.forceCompact && pitch >= tabs.style.minPitch
    // Controls retains the original preview callbacks for the entire press, across redraws.
    var pressedAt: Pt? = null
    var last: DocumentDrop? = null
    var geometry: DocumentTabBounds? = null
    var position = index
    fun endDrag() {
        pressedAt = null
        last = null
        if (geometry == null) return
        geometry = null
        drag?.invoke(null)
    }
    fun relocate(to: Int) {
        if (position == to) return
        position = to
        move?.invoke(doc.id, to)
        owner.invalidate()
    }
    preview(key, doc.title, box, doc.id, cancel = {
        endDrag()
        relocate(index)
    }, finish = {
        val destination = last
        endDrag()
        if (destination != null && drop != null) {
            drop(destination)
            owner.invalidate()
        }
    }) { point ->
        val start = pressedAt
        if (start == null) {
            pressedAt = point
            select(doc.id)
            owner.invalidate()
        } else {
            if (geometry == null && start.distanceTo(point) < 4.0) return@preview
            val bounds = geometry ?: tabs.bounds(row).also { geometry = it }
            if (drag != null || drop != null) {
                val at = point + offset
                // Release also samples the pointer, often at the exact last move.
                if (last?.point != at) {
                    val next = DocumentDrop(doc.id, bounds.tabAt(point)?.id, at, !row.contains(point))
                    last = next
                    drag?.invoke(next)
                }
            }
            if (geometry != null && reorder && kotlin.math.abs(point.y - row.centerY) <= row.h) {
                // Original press coordinates remain stable across host reorders.
                val to = kotlin.math.floor(index + (point.x - start.x) / pitch + .5).toInt()
                relocate(to.coerceIn(tabs.items.indices))
            }
        }
    }
}
