package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*
import kotlin.math.ceil

/** 单行搜索框。跨帧保留 TextField，在 onChange 或 onSubmit 中处理业务。 */
fun Ui.searchField(field: TextField, size: Size = Size.Natural) {
    require(!field.multiline && !field.password) { "Search needs a non-secret single-line field" }
    input(field, "SearchField", Icon.SEARCH, size)
}

/** 单行原生编辑器，支持只读和保密字段。密码在非编辑状态只绘制掩码。 */
fun Ui.textField(field: TextField, size: Size = Size.Natural) {
    require(!field.multiline) { "Use textArea for a multiline editor" }
    input(field, "TextField", null, size)
}

/** 多行原生编辑器。rows 指定自然高度的行数。回车换行，⌘/Ctrl+回车提交，Tab 移动焦点，Esc 结束编辑。 */
fun Ui.textArea(field: TextField, rows: Int = 4, size: Size = Size.Natural) {
    require(field.multiline) { "textArea requires a multiline TextField" }
    require(rows > 0) { "textArea needs at least one row" }
    input(field, "TextArea", null, size, rows)
}

private fun Ui.input(field: TextField, component: String, icon: Icon?, size: Size, rows: Int = 1) {
    val id = ids[field.id]
    registry.field(field, id)
    val face = theme.type.body
    val sizes = theme.sizes
    val inset = maxOf(2.0, theme.shape.focus)
    // Native editors use tighter leading than body paragraphs.
    val style = if (field.multiline) face.copy(lineHeight = minOf(face.lineHeight, ceil(face.size * 1.2))) else face
    val height = if (field.multiline) rows * style.lineHeight + 2 * inset else face.lineHeight + 4
    add(Node(id, component, theme, size, ink = if (icon == null) InkBounds.field else InkBounds.search, measure = {
        Extent(sizes.field, maxOf(sizes.control, height), sizes.minField)
    }, draw = { _, at, _ ->
        val host = state.host
        val colors = theme.palette
        val padding = theme.space.sm
        val lead = if (icon == null) padding else padding + theme.icons.size + theme.space.xs
        val edit = Rect(at.x + lead, at.y + inset, (at.w - lead - padding).coerceAtLeast(0.0),
            (at.h - 2 * inset).coerceAtLeast(0.0))
        inputs.editor(id, field, at, edit, FieldStyle(theme.dark, colors.surface, colors.text))
        ink {
            val focus = host?.focused === field
            val edge = if (focus) colors.focus else if (active(id)) colors.muted else colors.outline
            outlined(at, colors.surface, edge, theme.shape.corner, if (focus) theme.shape.focus else theme.shape.border)
            if (icon != null) icon(icon, Rect(at.x + padding, at.y, theme.icons.size, at.h), colors.muted, theme.icons)
            if (host?.editing !== field) {
                val placeholder = field.text.isEmpty()
                val display = when {
                    placeholder -> field.label
                    field.password -> "•".repeat(field.text.length)
                    else -> field.text
                }
                val color = if (placeholder) colors.muted else colors.text
                if (field.multiline) {
                    areaPreview(id, display, edit, style, color, colors.surface)
                } else label(id, display, edit.outset(-1.0), face, color, colors.surface, Overflow.ELLIPSIS)
            }
        }
    }).also { it.controls = ControlEntry(id, Role.FIELD, field = field) })
}

private class ListBinding(
    private val state: UiState, private val id: String, val view: ListViewport, val scope: String?,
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
            state.input.reveal(id, bounds.y, bounds.bottom)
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
        } ?: ListViewport()
        val binding = ListBinding(owner, listId, view, scope, absolute(at), count, rowHeight, selected, row)
        bind(listId, at, binding)
        val frame = this
        val seen = itemIds?.let { mutableMapOf<String, Int>() }
        view.layout(scene, listId, name, at, count, rowHeight, selected, row = { index ->
            val raw = row(index)
            if (index == selected) binding.trackSelection(raw)
            val key = itemIds?.get(raw.id) ?: raw.id
            val first = seen?.put(key, index)
            require(first == null || first == index) { "Duplicate row '$key' at indices $first and $index" }
            ListRow(key, raw.name, raw.enabled, raw.hint ?: raw.name, raw.subject) { binding.choose(raw) }
        }, invalidate = owner::invalidate) { index, box, entry ->
            frame.ink {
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
        }
    }).also { it.controls = ControlEntry(listId, Role.GROUP, block = true) })
}
