package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** 固定表头、双向滚动的虚拟表格。选择跟随数据键，点可排序列切换顺序，按 F2 编辑。 */
fun <T : Any> Ui.table(
    id: String, name: String, model: DataModel<T>, size: Size = Size(minHeight = theme.sizes.row * 3, weight = 1.0),
    emptyText: String = DesignStrings.noData.text, onActivate: ((T) -> Unit)? = null,
) = dataControl(ids[id], name, model, size, emptyText, onActivate, tree = false, header = true)

/** 按层级缩进首列的虚拟树。左右键展开或返回父项，筛选保留匹配路径，支持多列与原生编辑。 */
fun <T : Any> Ui.tree(
    id: String, name: String, model: DataModel<T>, size: Size = Size(minHeight = theme.sizes.row * 3, weight = 1.0),
    showHeader: Boolean = model.columns.size != 1, emptyText: String = DesignStrings.noData.text, onActivate: ((T) -> Unit)? = null,
) = dataControl(ids[id], name, model, size, emptyText, onActivate, tree = true, header = showHeader)

private fun <T : Any> Ui.dataControl(
    id: String, name: String, model: DataModel<T>, size: Size, emptyText: String,
    onActivate: ((T) -> Unit)?, tree: Boolean, header: Boolean,
) {
    require(name.isNotBlank() && emptyText.isNotBlank())
    val height = maxOf(theme.sizes.row, theme.type.body.lineHeight + 2 * theme.space.xs, theme.icons.size)
    val heading = if (header) maxOf(theme.sizes.control, theme.type.label.lineHeight) else 0.0
    val component = if (tree) "Tree" else "Table"
    add(Node(id, component, theme, size, measure = {
        Extent(theme.sizes.field, heading + height * 8, theme.sizes.minField)
    }, draw = { _, at, _ ->
        val scope = scene.scoped(null)
        val previous = state.input[id] as? DataBinding<*>
        // The immutable model reference fixes the binding's generic type.
        @Suppress("UNCHECKED_CAST")
        val binding = if (previous?.model === model && previous.tree == tree && previous.scope == scope) {
            state.onRollback(previous.checkpoint())
            previous as DataBinding<T>
        } else DataBinding(state, id, model, tree, scope)
        bind(id, at, binding, model.subject)
        binding.layout(absolute(at), height, heading, onActivate)
        if (at.intersection(viewport) != null) scene.scope(model.subject) {
            paintData(theme, binding, name, emptyText, at)
        }
    }).also { it.controls = ControlEntry(id, Role.GROUP, model.subject, block = true) })
}

private fun <T : Any> Frame.paintData(
    theme: Theme, binding: DataBinding<T>, name: String, emptyText: String, at: Rect,
) {
    val model = binding.model
    val view = binding.viewport
    val body = view.body
    val id = binding.id
    val colors = theme.palette
    ink { fill(at, colors.surface) }
    if (scene.describing) scene.describe(ControlInfo(id, at, name, Role.LIST, count = model.count))
    val columns = view.columns()
    val header = Rect(0.0, 0.0, body.w, body.y)
    scene.inside(header.translate(at.x, at.y)) {
        ink { fill(header, colors.hover) }
        for (i in columns) paintHeader(theme, binding, at.topLeft, i)
        ink { fill(Rect(0.0, header.bottom - theme.shape.border, header.w, theme.shape.border), colors.divider) }
    }
    val origin = at.topLeft + body.topLeft
    observe("$id.body", id, "DataBody", body, at.topLeft, view.bounds)
    scene.inside(body.translate(at.x, at.y)) {
        if (model.count == 0) {
            val empty = Rect(0.0, 0.0, body.w, body.h)
            val status = "$id.empty"
            if (scene.describing) scene.describe(ControlInfo(status, empty, emptyText, Role.STATUS, parent = id))
            ink {
                label(status, emptyText, empty, theme.type.body, colors.muted, colors.surface,
                    Overflow.ELLIPSIS, center = true, relativeTo = origin)
            }
        } else if (!columns.isEmpty()) {
            val rows = view.rows(model.count, area)
            if (!rows.isEmpty()) {
                if (scene.describing && rows.first > 0) neighbor(binding, rows.first - 1)
                // All rows use the same clipped body. Keep the scroll offset in logical
                // coordinates and avoid stacking one native clip/transform per row.
                for (i in rows) paintRow(theme, binding, columns, i, origin)
                if (scene.describing && rows.last < model.count - 1) neighbor(binding, rows.last + 1)
            }
        }
    }
    view.bars(scene, id, name, at.topLeft, binding::barMoved)
    val line = minOf(theme.shape.border, at.h)
    ink { fill(Rect(at.x, at.bottom - line, at.w, line), colors.divider) }
}

private fun <T : Any> Frame.neighbor(binding: DataBinding<T>, i: Int) {
    val view = binding.viewport
    val row = binding.model.entry(i)
    val key = row.key
    val y = i * view.rowHeight - view.vertical.offset
    val at = Rect(0.0, y, view.body.w, view.rowHeight)
    // Neighbours are descriptions only. Do not resolve cells or create layout, draw or hit work.
    val name = binding.rowName(row, i, "")
    scene.describe(ControlInfo(binding.rowId(key), at, name, Role.ITEM, enabled = binding.model.enabled(row.value),
        selected = key == binding.model.selectedKey, parent = binding.id, index = i, count = binding.model.count,
        offscreen = true, acts = setOf(Act.REVEAL), subject = key)) { act, _ ->
        act == Act.REVEAL && binding.neighbor(key)
    }
}

private fun <T : Any> Frame.paintHeader(theme: Theme, binding: DataBinding<T>, origin: Pt, i: Int) {
    val view = binding.viewport
    val column = binding.model.columns[i]
    val id = binding.headerId(i)
    val sort = binding.model.sort?.takeIf { it.column == column.id }
    val sortable = column.comparator != null
    val box = view.cell(i, 0.0, view.body.y)
    observe(id, binding.id, "ColumnHeader", box, origin, view.bounds)
    val direction = sort?.ascending
    ink {
        val palette = theme.palette
        val fill = when {
            sortable && active(id) -> if (pressedId == id) palette.pressed else palette.selected
            sort != null -> palette.selected
            else -> palette.hover
        }
        fill(box, fill)
        val pad = minOf(theme.space.md, box.w / 4)
        val arrow = if (sortable) minOf(theme.icons.size, box.w / 3) else 0.0
        val words = Rect(box.x + pad, 0.0, box.w - 2 * pad - arrow, box.h)
        val ink = palette.text
        label(id, column.title, words, theme.type.label, ink, fill, Overflow.ELLIPSIS, relativeTo = origin)
        val border = theme.shape.border
        fill(Rect(box.right - border, box.h / 4, border, box.h / 2), palette.outline)
        if (sortable) {
            val marker = Rect(words.right, 0.0, arrow, box.h)
            if (direction == null) {
                chevron(marker.translate(0.0, -arrow / 5), -1, palette.muted, theme, .16)
                chevron(marker.translate(0.0, arrow / 5), 1, palette.muted, theme, .16)
            } else chevron(marker, if (direction) -1 else 1, ink, theme)
        }
    }
    if (sortable) {
        val status = when (direction) {
            null -> DesignStrings.sortAscending.text
            true -> DesignStrings.sortDescending.text
            false -> DesignStrings.sortReset.text
        }
        scene.item(id, box, DesignStrings.description(column.title, status), parent = binding.id, index = i, count = binding.model.columns.size,
            role = Role.BUTTON, hint = status, subject = column.id, onFocus = { binding.focus(null, i) }) { binding.sort(i) }
    } else if (scene.describing) {
        scene.describe(ControlInfo(id, box, column.title, Role.TEXT, parent = binding.id, index = i,
            count = binding.model.columns.size))
    }
}

private fun <T : Any> Frame.paintRow(
    theme: Theme, binding: DataBinding<T>, columns: IntRange, index: Int, origin: Pt,
) {
    val model = binding.model
    val view = binding.viewport
    val row = model.entry(index)
    val key = row.key
    val id = binding.rowId(key)
    val selected = key == model.selectedKey
    val enabled = model.enabled(row.value)
    val palette = theme.palette
    val box = Rect(0.0, index * view.rowHeight - view.vertical.offset, view.body.w, view.rowHeight)
    val background = when {
        selected -> palette.selected
        index % 2 == 1 -> palette.surface.mix(palette.hover, .32)
        else -> palette.surface
    }
    ink { fill(box, background) }
    val first = model.columns[columns.first].text(row.value)
    val name = binding.rowName(row, index, first)
    val component = if (binding.tree) "TreeRow" else "TableRow"
    val viewport = view.body.translate(view.bounds.x, view.bounds.y)
    observe(id, "${binding.id}.body", component, box, origin, viewport)
    scene.item(id, box, name, selected, enabled, binding.id, index, model.count, key,
        onFocus = { binding.focus(key, columns.first) }) { binding.press(key, columns.first, cell = false) }
    for (i in columns) {
        val value = if (i == columns.first) first else model.columns[i].text(row.value)
        paintCell(theme, binding, row, enabled, i, value, origin, background, view.cell(i, box.y, box.h), viewport)
    }
    ink { fill(Rect(0.0, box.bottom - theme.shape.border, box.w, theme.shape.border), palette.divider) }
}

private fun <T : Any> Frame.paintCell(
    theme: Theme, binding: DataBinding<T>, row: DataModel.Entry<T>, enabled: Boolean, i: Int,
    value: String, origin: Pt, background: Rgba, box: Rect, viewport: Rect,
) {
    val model = binding.model
    val column = model.columns[i]
    val key = row.key
    val id = binding.cellId(key, i)
    val rowId = binding.rowId(key)
    val selected = key == model.selectedKey && column.id == model.selectedColumn
    val editable = enabled && column.edit != null && column.editable(row.value)
    val colors = theme.palette
    val active = enabled && scene.active(id)
    val fill = when {
        active && state.host?.pressedId == id -> colors.pressed
        active -> if (selected) colors.pressed else colors.hover
        else -> background
    }
    observe(id, rowId, "DataCell", box, origin, viewport)
    ink {
        if (fill != background) fill(box, fill)
        if (selected) outlined(box.outset(-theme.shape.border), fill, colors.focus,
            theme.shape.corner / 2, theme.shape.focus)
    }
    val pad = minOf(theme.space.md, box.w / 5)
    val ink = if (enabled) colors.text else colors.disabled
    var start = box.x
    if (binding.tree && i == 0) {
        val size = minOf(theme.sizes.control, box.w / 3)
        val shift = minOf(row.depth * theme.icons.size, (box.w * .6 - size).coerceAtLeast(0.0))
        val marker = Rect(box.x + shift, box.y, size, box.h)
        start = marker.right
        val expanded = row.expanded
        if (expanded != null) {
            val toggle = "$rowId.toggle"
            val title = (if (expanded) DesignStrings.collapse else DesignStrings.expand)(value.ifBlank { key })
            observe(toggle, id, "Disclosure", marker, origin, viewport)
            ink {
                if (enabled && active(toggle)) {
                    rounded(marker.outset(-theme.space.xs), colors.pressed, theme.shape.corner)
                }
                chevron(marker, if (expanded) 1 else 0, ink, theme)
            }
            scene.item(toggle, marker, title, enabled = enabled, parent = rowId, subject = key,
                role = Role.BUTTON, hint = title, onFocus = { binding.focus(key, i) }) { binding.toggle(key) }
        }
    }
    val left = if (start == box.x) start + pad else start
    val field = binding.editor(row, column)
    val editor = if (field != null) state.host else null
    if (field != null && editor != null) {
        val inset = minOf(maxOf(theme.shape.focus, 2.0), box.h / 4)
        val edit = Rect(left, box.y + inset, (box.right - left - pad).coerceAtLeast(0.0), box.h - 2 * inset)
        ink { fill(edit, colors.surface) }
        editor.field(scene, field, edit, FieldStyle(theme.dark, colors.surface, colors.text))
        ink {
            if (editor.editing !== field) {
                label(id, field.text, edit, theme.type.body, ink, colors.surface, Overflow.ELLIPSIS, relativeTo = origin)
            }
        }
        return
    }
    ink {
        val end = box.right - pad
        val pencil = if (selected && editable && end - left > theme.icons.size * 3) theme.icons.size else 0.0
        val words = Rect(left, box.y, (end - left - pencil).coerceAtLeast(0.0), box.h)
        label(id, value, words, theme.type.body, ink, fill, Overflow.ELLIPSIS, enabled, relativeTo = origin)
        if (pencil > 0) {
            val p = Pt(end - pencil / 2, box.centerY)
            val d = pencil / 4
            segment(Pt(p.x - d, p.y + d), Pt(p.x + d, p.y - d), ink, theme.icons.stroke * 1.6)
            segment(Pt(p.x - d, p.y + d * 1.6), Pt(p.x + d, p.y + d * 1.6), ink, theme.icons.stroke)
        }
    }
    val name = DesignStrings.description(column.title, value.ifBlank { DesignStrings.empty.text }) +
        if (editable) DesignStrings.editable.text else ""
    val hint = if (editable) DesignStrings.editCell.text else value
    scene.item(id, Rect(start, box.y, box.right - start, box.h), name, selected, enabled, rowId,
        i, model.columns.size, key, Role.BUTTON, hint = hint,
        onFocus = { binding.focus(key, i) }) { binding.press(key, i, cell = true) }
}

private fun Frame.observe(id: String, parent: String, type: String, box: Rect, origin: Pt, clip: Rect) {
    observer?.placed(Placement(id, parent, type, absolute(box.translate(origin.x, origin.y)), clip,
        0.0, 0.0, Layer.SCROLL))
}

private fun ControlInk.chevron(at: Rect, direction: Int, color: Rgba, theme: Theme, ratio: Double = .26) {
    val d = minOf(at.w, at.h, theme.icons.size) * ratio
    val x = at.centerX
    val y = at.centerY
    fun point(u: Double, v: Double) = if (direction == 0) Pt(x + v * d, y + u * d)
        else Pt(x + u * d, y + direction * v * d)
    val middle = point(0.0, .5)
    for (edge in listOf(-1.0, 1.0)) segment(point(edge, -.5), middle, color, theme.icons.stroke)
}
