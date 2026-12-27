package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** 单行搜索框。跨帧保留 TextField，在 onChange 或 onSubmit 中处理业务。 */
fun Ui.searchField(field: TextField, size: Size = Size.Natural) {
    require(!field.multiline && !field.password) { "Search needs a non-secret single-line field" }
    val id = field.id
    val face = theme.type.body
    val sizes = theme.sizes
    add(Node(id, "SearchField", theme, size, measure = {
        Extent(sizes.field, maxOf(sizes.control, face.lineHeight + 4), sizes.minField)
    }, draw = { _, at, _ ->
        val host = state.host
        val colors = theme.palette
        val focus = host?.focused === field
        val edge = if (focus) colors.focus else if (scene.active(id)) colors.muted else colors.outline
        scene.outlined(at, colors.surface, edge, theme.shape.corner, if (focus) theme.shape.focus else theme.shape.border)
        val padding = theme.space.sm
        val lead = padding + theme.icons.size + theme.space.xs
        scene.icon(Icon.SEARCH, Rect(at.x + padding, at.y, theme.icons.size, at.h), colors.muted, theme.icons)
        val inset = maxOf(2.0, theme.shape.focus)
        val edit = Rect(at.x + lead, at.y + inset, (at.w - lead - padding).coerceAtLeast(0.0),
            (at.h - 2 * inset).coerceAtLeast(0.0))
        val style = FieldStyle(theme.dark, colors.surface, colors.text)
        if (host != null) {
            val visible = host.field(scene, field, edit, style)
            if (visible != null && host.editing !== field) {
                scene.shield("$id.focus", at) { host.focus(field) }
                scene.fieldHit(field, visible) { host.focus(field) }
            }
        } else if (scene.describing) {
            scene.describe(ControlInfo(id, edit, field.label, Role.FIELD, readOnly = field.readOnly))
        }
        if (host?.editing !== field) {
            val placeholder = field.text.isEmpty()
            label(id, if (placeholder) field.label else field.text, edit.outset(-1.0), face,
                if (placeholder) colors.muted else colors.text, colors.surface, Overflow.ELLIPSIS)
        }
    }))
}

/** 等高虚拟列表。按内容给行分配稳定 ID，不能用排序后可能改变的下标作身份。 */
fun Ui.list(
    id: String, name: String, count: Int, selected: Int = -1,
    size: Size = Size(height = theme.sizes.row * 5), row: (Int) -> ListRow,
) {
    require(count >= 0)
    val rowHeight = maxOf(theme.sizes.row, theme.type.body.lineHeight)
    add(Node(id, "List", theme, size, measure = {
        Extent(theme.sizes.field, rowHeight * minOf(5, count.coerceAtLeast(1)), theme.sizes.minField)
    }, draw = { _, at, background ->
        val owner = state
        val view = owner.bindList(id, absolute(at), count, rowHeight, selected, row)
        val frame = this
        var current: ListRow? = null
        view.paint(scene, id, name, at, count, rowHeight, selected, row = { index ->
            val entry = row(index)
            current = entry
            ListRow(entry.id, entry.name, entry.enabled, entry.hint ?: entry.name, entry.subject) {
                owner.choose(id, entry.choose)
            }
        }, invalidate = owner::invalidate) { index, box ->
            val entry = checkNotNull(current)
            val paint = frame.animatedPaint(entry.id, theme, ButtonStyle.QUIET,
                frame.control(entry.id, entry.enabled, index == selected), background)
            val fill = paint.fill ?: background
            if (paint.fill != null || paint.focus != null) {
                outlined(box.outset(-1.0), fill, paint.focus, theme.shape.corner, theme.shape.focus)
            }
            val inset = theme.space.md
            val words = Rect(box.x + inset, box.y, (box.w - 2 * inset).coerceAtLeast(0.0), box.h)
            if (frame.observer != null) {
                val bounds = frame.absolute(box.translate(at.x, at.y))
                frame.observer.placed(Placement(entry.id, id, "ListRow", bounds, frame.absolute(at),
                    0.0, rowHeight, Layer.SCROLL))
            }
            frame.label(entry.id, entry.name, words, theme.type.body, paint.ink, fill, Overflow.ELLIPSIS,
                entry.enabled, relativeTo = at.topLeft)
        }
    }))
}
