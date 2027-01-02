package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

internal class DropInput(val action: (List<String>) -> Boolean, val incoming: ((IncomingFiles) -> Boolean)?) : InputTarget

/** 包裹可接收文件的内容。目标可变时传稳定的 subject，投放前再次核对业务对象。 */
fun Ui.fileDropTarget(
    id: String, enabled: Boolean = true, subject: String? = null, size: Size = Size.Natural,
    onIncoming: ((IncomingFiles) -> Boolean)? = null,
    onDrop: (List<String>) -> Boolean, content: Ui.(over: Boolean) -> Unit,
) {
    val key = ids[id]
    registry.recording?.restrict(RegionPolicy.REDECLARE)
    val node = Node(key, "FileDropTarget", theme, size, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
    if (enabled) node.register = { _, at -> bind(key, at, DropInput(onDrop, onIncoming), subject) }
    add(node)
    child(node).content(enabled && registry.fileHover?.invoke(key, subject) == true)
}

/** Preserve the original positional arguments, including a parenthesized content lambda. */
public fun Ui.fileDropTarget(
    id: String, enabled: Boolean = true, subject: String? = null, size: Size = Size.Natural,
    onDrop: (List<String>) -> Boolean, content: Ui.(over: Boolean) -> Unit,
) = fileDropTarget(id, enabled, subject, size, null, onDrop, content)
