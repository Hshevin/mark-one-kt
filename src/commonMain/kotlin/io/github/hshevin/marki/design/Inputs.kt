package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** 单行搜索框。跨帧保留 TextField，在 onChange 或 onSubmit 中处理业务。 */
fun Ui.searchField(field: TextField, size: Size = Size.Natural) {
    require(!field.multiline && !field.password) { "Search needs a non-secret single-line field" }
    input(field, "SearchField", Icon.SEARCH, size)
}

/** 单行原生编辑器，支持只读和保密字段。密码在非编辑状态只绘制掩码。 */
fun Ui.textField(field: TextField, size: Size = Size.Natural) {
    require(!field.multiline) { "Use Window.field or Surface.field for a multiline editor" }
    input(field, "TextField", null, size)
}

private fun Ui.input(field: TextField, component: String, icon: Icon?, size: Size) {
    val id = ids[field.id]
    registry.field(field, id)
    val face = theme.type.body
    val sizes = theme.sizes
    add(Node(id, component, theme, size, ink = if (icon == null) InkBounds.field else InkBounds.search, measure = {
        Extent(sizes.field, maxOf(sizes.control, face.lineHeight + 4), sizes.minField)
    }, draw = { _, at, _ ->
        val host = state.host
        val colors = theme.palette
        val focus = host?.focused === field
        val edge = if (focus) colors.focus else if (scene.active(id)) colors.muted else colors.outline
        scene.outlined(at, colors.surface, edge, theme.shape.corner, if (focus) theme.shape.focus else theme.shape.border)
        val padding = theme.space.sm
        val lead = if (icon == null) padding else padding + theme.icons.size + theme.space.xs
        if (icon != null) scene.icon(icon, Rect(at.x + padding, at.y, theme.icons.size, at.h), colors.muted, theme.icons)
        val inset = maxOf(2.0, theme.shape.focus)
        val edit = Rect(at.x + lead, at.y + inset, (at.w - lead - padding).coerceAtLeast(0.0),
            (at.h - 2 * inset).coerceAtLeast(0.0))
        val style = FieldStyle(theme.dark, colors.surface, colors.text)
        if (host != null) {
            val visible = host.namedField(scene, field, edit, style, id)
            if (visible != null && host.editing !== field) {
                scene.shield("$id.focus", at) { host.focus(field) }
                scene.fieldHit(field, visible, id) { host.focus(field) }
            }
        } else if (scene.describing) {
            scene.describe(ControlInfo(id, edit, field.label, Role.FIELD, readOnly = field.readOnly, password = field.password))
        }
        if (host?.editing !== field) {
            val placeholder = field.text.isEmpty()
            val display = when {
                placeholder -> field.label
                field.password -> "•".repeat(field.text.length)
                else -> field.text
            }
            label(id, display, edit.outset(-1.0), face,
                if (placeholder) colors.muted else colors.text, colors.surface, Overflow.ELLIPSIS)
        }
    }).also { it.field = field })
}

private class ListBinding(
    private val state: UiState, private val id: String, val view: ListView, val scope: String?,
    private val bounds: Rect, private val count: Int, private val height: Double,
    private val selected: Int, private val row: (Int) -> ListRow,
) : InputTarget {
    override val identity get() = view
    override val keyboard get() = true
    override val whenAlone get() = true
    override val scrollable get() = true

    override var activation: Pair<String, String?>? = null
        private set

    fun trackSelection(entry: ListRow) { activation = entry.id to entry.subject }

    fun choose(entry: ListRow) {
        if (state.input[id] !== this) return
        state.input.activate(id)
        trackSelection(entry)
        entry.choose()
        state.invalidate()
    }

    override fun key(event: Key, focus: KeyFocus): Boolean {
        if (!focus.focused && focus.paging(event)) return false
        val handled = view.key(event, count, height, selected) { index ->
            row(index).also { if (it.enabled) trackSelection(it) }
        }
        if (!handled) return false
        if (state.input[id] === this) {
            if (state.scroll.maximum > 0) state.input.reveal(bounds.y, bounds.bottom)
            state.invalidate()
        }
        return true
    }

    override fun wheel(dx: Double, dy: Double): Boolean {
        if (!view.scroll.scroll(dy)) return false
        state.input.activate(id)
        return true
    }
}

/** 等高虚拟列表。按内容给行分配稳定 ID，不能用排序后可能改变的下标作身份。 */
fun Ui.list(
    id: String, name: String, count: Int, selected: Int = -1,
    size: Size = Size(height = theme.sizes.row * 5), row: (Int) -> ListRow,
) {
    require(count >= 0)
    val rowHeight = maxOf(theme.sizes.row, theme.type.body.lineHeight)
    val listId = ids[id]
    val itemIds = if (ids === UiIds.Root) null else ids.scope(id)
    add(Node(listId, "List", theme, size, measure = {
        Extent(theme.sizes.field, rowHeight * minOf(5, count.coerceAtLeast(1)), theme.sizes.minField)
    }, draw = { _, at, background ->
        val owner = state
        val scope = scene.scoped(null)
        val previous = owner.input[listId] as? ListBinding
        val view = previous?.takeIf { it.scope == scope }?.view?.also {
            owner.onRollback(it.checkpoint())
        } ?: ListView()
        val binding = ListBinding(owner, listId, view, scope, absolute(at), count, rowHeight, selected, row)
        bind(listId, at, binding)
        val frame = this
        var current: ListRow? = null
        val seen = itemIds?.let { mutableMapOf<String, Int>() }
        view.paint(scene, listId, name, at, count, rowHeight, selected, row = { index ->
            val raw = row(index)
            if (index == selected) binding.trackSelection(raw)
            val entry = if (itemIds == null) raw else {
                val qualified = itemIds[raw.id]
                val first = seen?.put(qualified, index)
                require(first == null || first == index) { "Duplicate row '$qualified' at indices $first and $index" }
                ListRow(qualified, raw.name, raw.enabled, raw.hint, raw.subject, raw.choose)
            }
            current = entry
            ListRow(entry.id, entry.name, entry.enabled, entry.hint ?: entry.name, entry.subject) {
                binding.choose(raw)
            }
        }, invalidate = owner::invalidate) { index, box ->
            val entry = checkNotNull(current)
            val paint = frame.animatedPaint(entry.id, theme, ButtonStyle.QUIET,
                frame.control(entry.id, entry.enabled, index == selected, Role.ITEM, entry.subject, listId), background)
            val fill = paint.fill ?: background
            if (paint.fill != null || paint.focus != null) {
                outlined(box.outset(-1.0), fill, paint.focus, theme.shape.corner, theme.shape.focus)
            }
            val inset = theme.space.md
            val words = Rect(box.x + inset, box.y, (box.w - 2 * inset).coerceAtLeast(0.0), box.h)
            if (frame.observer != null) {
                val bounds = frame.absolute(box.translate(at.x, at.y))
                frame.observer.placed(Placement(entry.id, listId, "ListRow", bounds, frame.absolute(at),
                    0.0, rowHeight, Layer.SCROLL))
            }
            frame.label(entry.id, entry.name, words, theme.type.body, paint.ink, fill, Overflow.ELLIPSIS,
                entry.enabled, relativeTo = at.topLeft)
        }
    }))
}
