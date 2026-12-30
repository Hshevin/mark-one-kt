package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

private fun String.segment() = replace("%", "%25").replace(".", "%2E")

/** Event lifetime only. Independent viewports may share a projected model. Never retain a Frame. */
internal class DataBinding<T : Any>(
    private val owner: UiState, val id: String, val model: DataModel<T>, val tree: Boolean, val scope: String?,
) : InputTarget {
    private class Draft(val key: String, val column: String, val version: Long, val field: TextField)
    override fun owns(field: TextField) = draft?.field === field
    override val keyboard get() = true
    override var activation: Pair<String?, String>? = null
        private set
    override val whenAlone get() = true
    override val scrollable get() = true
    private var draft: Draft? = null
    private var onActivate: ((T) -> Unit)? = null
    private var followed = -1L
    private var ordered = -1L
    private var previousIndex = -1
    private var cursor: String? = null
    private var cursorColumn = -1
    private val live get() = owner.input[id] === this
    val viewport = DataViewport(model.columns)

    /** A draft editor keeps this binding's identity even if a later declaration aborts. */
    fun checkpoint(): () -> Unit {
        val oldSelection = activation
        val oldActivation = onActivate
        val oldFollowed = followed
        val oldOrdered = ordered
        val oldIndex = previousIndex
        val oldCursor = cursor
        val restore = viewport.checkpoint()
        return {
            activation = oldSelection
            onActivate = oldActivation
            followed = oldFollowed
            ordered = oldOrdered
            previousIndex = oldIndex
            cursor = oldCursor
            restore()
        }
    }

    fun rowId(key: String) = "$id.row.${key.segment()}"
    fun cellId(key: String, column: Int) = "${rowId(key)}.cell.${model.columns[column].id.segment()}"
    fun headerId(column: Int) = "$id.header.${model.columns[column].id.segment()}"

    fun rowName(row: DataModel.Entry<T>, index: Int, visibleText: String): String {
        val label = model.rowName?.invoke(row.value) ?: visibleText
        val title = label.ifBlank { DesignStrings.row(index + 1) }
        if (!tree) return title
        val branch = when (row.expanded) {
            true -> DesignStrings.expanded.text
            false -> DesignStrings.collapsed.text
            null -> ""
        }
        return DesignStrings.level(title, row.depth + 1, branch)
    }

    fun layout(area: Rect, height: Double, heading: Double, onActivate: ((T) -> Unit)?) {
        this.onActivate = onActivate
        activation = model.selectedKey to model.selectedColumn
        val previousHeight = viewport.rowHeight
        val offset = viewport.vertical.offset
        val inView = previousIndex >= 0 && (previousIndex + 1.0) * previousHeight > offset &&
            previousIndex * previousHeight < offset + viewport.body.h
        val resized = viewport.bounds.w != area.w || viewport.bounds.h != area.h || previousHeight != height
        viewport.layout(area, model.count, height, heading)
        if (viewport.body.h <= 0 || viewport.body.w <= 0) return
        if (previousHeight > 0 && height != previousHeight) {
            viewport.vertical.scrollTo(offset / previousHeight * height)
        }
        val selected = model.selectedIndex
        // Follow an explicit selection and a previously visible row that moved. Updating an
        // unrelated value or opening a branch must not undo a user's manual scroll.
        when {
            selected >= 0 && (followed != model.reveal || resized && draft != null) ->
                viewport.reveal(selected, model.columnIndex(model.selectedColumn))
            ordered != model.reordered ->
                if (selected < 0) viewport.vertical.scrollTo(0.0) else viewport.reveal(selected, -1)
            inView && (resized || previousIndex != selected) -> viewport.reveal(selected, -1)
        }
        if (followed != model.reveal || ordered != model.reordered) cursor = null
        followed = model.reveal
        ordered = model.reordered
        previousIndex = selected
    }

    private fun reveal(index: Int, column: Int) {
        viewport.reveal(index, column)
        val height = viewport.rowHeight
        val top = if (index < 0) viewport.bounds.y
            else viewport.bounds.y + viewport.body.y + index * height - viewport.vertical.offset
        owner.input.reveal(id, top, top + if (index < 0) viewport.body.y else height)
    }

    /** Reader focus moves the cursor without changing selection or triggering the application. */
    fun focus(key: String?, column: Int) {
        if (!live) return
        val index = if (key == null) -1 else model.indexOf(key).takeIf { it >= 0 } ?: return
        owner.input.activate(id)
        cursor = key
        cursorColumn = column
        reveal(index, column)
        owner.invalidate()
    }

    fun neighbor(key: String): Boolean {
        if (!live) return false
        val index = model.indexOf(key)
        if (index < 0) return false
        reveal(index, -1)
        owner.invalidate()
        return true
    }

    override fun wheel(dx: Double, dy: Double): Boolean {
        val x = viewport.horizontal.scroll(dx)
        val y = viewport.vertical.scroll(dy)
        if (x || y) owner.input.activate(id)
        return x || y
    }

    fun barMoved() {
        if (!live) return
        owner.input.activate(id)
        owner.invalidate()
    }

    fun sort(column: Int) {
        if (!live) return
        val target = model.columns[column].id
        val current = model.sort
        model.sortBy(when {
            current?.column != target -> DataSort(target)
            current.ascending -> DataSort(target, ascending = false)
            else -> null
        })
        owner.input.activate(id)
        owner.invalidate()
    }

    fun toggle(key: String) {
        if (!live || model.indexOf(key) < 0) return
        val row = model.row(key) ?: return
        if (!model.enabled(row)) return
        val open = model.expanded(key) ?: return
        model.setExpanded(key, !open)
        owner.input.activate(id)
        owner.invalidate()
    }

    private fun select(key: String, column: Int): Boolean {
        val target = model.columns[column].id
        if (!live || !model.select(key, target)) return false
        // A selection callback can replace rows or select another object before returning.
        if (!live || model.selectedKey != key || model.selectedColumn != target || model.selectedIndex < 0) {
            owner.invalidate()
            return false
        }
        activation = key to target
        owner.input.activate(id)
        cursor = null
        reveal(model.selectedIndex, column)
        owner.invalidate()
        return true
    }

    fun press(key: String, column: Int, cell: Boolean) {
        val again = model.selectedKey == key && model.selectedColumn == model.columns[column].id
        if (!select(key, column)) return
        if (cell && again) activate(key, column, editOnly = false)
    }

    private fun activate(key: String, column: Int, editOnly: Boolean) {
        val index = model.selectedIndex
        if (index < 0) return
        val entry = model.entry(index)
        if (entry.key != key || !model.enabled(entry.value)) return
        val row = entry.value
        val spec = model.columns[column]
        val host = owner.host
        if (host != null && spec.edit != null && spec.editable(row)) {
            val version = entry.version
            val initial = normalizeFieldText(spec.text(row), multiline = false)
            // An external sort can move the editor. Its native label must not retain a row number.
            val record = model.rowName?.invoke(row) ?: initial
            val name = if (record.isBlank()) spec.title else DesignStrings.description(spec.title, record)
            lateinit var field: TextField
            field = TextField("${cellId(key, column)}.editor", name, initial, onEnd = {
                if (draft?.field === field) draft = null
            }, onSubmit = {
                if (live && model.selectedKey == key && model.selectedColumn == spec.id && field.text != initial)
                    model.commit(key, spec, version, field.text)
            })
            draft = Draft(key, spec.id, version, field)
            owner.invalidate()
            host.focus(field, selectAll = true)
            if (host.focused !== field) draft = null
        } else if (!editOnly) {
            val action = onActivate
            if (action != null) action(row) else if (tree) toggle(key)
        }
    }

    fun editor(row: DataModel.Entry<T>, column: DataColumn<T>): TextField? {
        val active = draft ?: return null
        return active.field.takeIf {
            active.key == row.key && active.column == column.id && active.version == row.version &&
                active.key == model.selectedKey && active.column == model.selectedColumn &&
                model.enabled(row.value) && column.editable(row.value)
        }
    }

    private fun move(index: Int, column: Int) {
        val key = model.keyAt(index)
        if (!select(key, column)) return
        // Keep the native cursor on the cell reached by the keyboard when the host
        // can refresh its action list. Deferred hosts publish selection on the next frame.
        val host = owner.host ?: return
        if (host.semantics.nodes.isEmpty() || !host.refreshActions() || !live) return
        val target = cellId(key, column)
        val serial = host.semantics.nodes.firstOrNull { it.info.id == target }?.serial ?: return
        host.perform(serial, Act.FOCUS)
    }

    private fun branch(current: Int, column: Int, right: Boolean) {
        val key = model.keyAt(current)
        val open = model.expanded(key)
        if (open != null && open != right) {
            if (select(key, column)) toggle(key)
        } else if (!right) {
            var parent = model.parentKey(key)
            while (parent != null) {
                val index = model.indexOf(parent)
                if (index >= 0 && model.enabled(model[index])) return move(index, column)
                parent = model.parentKey(parent)
            }
        } else if (open == true) {
            val level = model.depthAt(current)
            var child = current + 1
            while (child < model.count && model.depthAt(child) > level) {
                if (model.enabled(model[child])) return move(child, column)
                child++
            }
        }
    }

    override fun key(event: Key, focus: KeyFocus): Boolean {
        if (!focus.active && focus.paging(event)) return false
        return navigate(event)
    }

    private fun navigate(event: Key): Boolean {
        if (!live || model.count == 0 || event.command || event.alt || event.control) return false
        val name = event.name
        val across = name == "left" || name == "right"
        if (event.shift && !(across && tree)) return false
        val focus = cursor?.let(model::indexOf)?.takeIf { it >= 0 }
        val current = focus ?: model.selectedIndex
        val column = if (focus != null && cursorColumn >= 0) cursorColumn else model.columnIndex(model.selectedColumn)
        if (across) {
            if (current < 0) return false
            val right = name == "right"
            if (tree && !event.shift) branch(current, column, right)
            else move(current, (column + if (right) 1 else -1).coerceIn(model.columns.indices))
            return true
        }
        if (name == "space" || name == "enter" || name == "f2") {
            if (current < 0) return false
            val key = model.keyAt(current)
            if (select(key, column)) {
                if (name != "space") activate(key, column, editOnly = name == "f2")
                else if (tree) toggle(key)
            }
            return true
        }
        val last = model.count - 1
        val step = when (name) {
            "home", "down", "pageDown" -> 1
            "end", "up", "pageUp" -> -1
            else -> return false
        }
        val page = (viewport.vertical.viewport / viewport.rowHeight).toInt().coerceAtLeast(1)
        val target = when {
            name == "home" -> 0
            name == "end" -> last
            current < 0 -> if (step > 0) 0 else last
            name == "pageUp" -> maxOf(0, current - page)
            name == "pageDown" -> current + minOf(last - current, page)
            else -> current + step
        }
        var i = target
        while (i in 0..last && !model.enabled(model[i])) i += step
        if (i !in 0..last && (name == "pageUp" || name == "pageDown") && current >= 0) {
            i = target
            while (i != current && !model.enabled(model[i])) i -= step
        }
        if (i in 0..last) move(i, column)
        return true
    }
}
