package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

private class GroupInput(
    private val onKey: ((Key) -> Boolean)?,
    private val onWheel: ((Double, Double) -> Boolean)?,
    private val onFieldKey: ((TextField, Key) -> Boolean)?,
    private val state: UiState,
) : InputTarget {
    override val keyboard get() = onKey != null
    override val scrollable get() = onWheel != null
    override fun key(event: Key, focus: KeyFocus) = handled(onKey?.invoke(event))
    override fun fieldKey(field: TextField, event: Key) = handled(onFieldKey?.invoke(field, event))
    override fun wheel(dx: Double, dy: Double) = onWheel?.invoke(dx, dy) == true

    private fun handled(used: Boolean?): Boolean {
        if (used == true) state.invalidate()
        return used == true
    }
}

/** 按焦点或命中接收子项未处理的按键、字段命令和滚轮。返回 false 可传给外层，子项按无间距纵列排列。 */
fun Ui.inputGroup(
    id: String, size: Size = Size.Natural, onKey: ((Key) -> Boolean)? = null,
    onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    onFieldKey: ((TextField, Key) -> Boolean)? = null, content: Ui.() -> Unit,
) {
    val key = ids[id]
    val node = Node(key, "InputGroup", theme, size, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
    node.register = { _, at -> bind(key, at, GroupInput(onKey, onWheel, onFieldKey, state)) }
    add(node)
    child(node).content()
}
