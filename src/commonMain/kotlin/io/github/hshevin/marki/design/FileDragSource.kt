package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

internal class DragInput(
    val paths: () -> List<String>, val image: RasterImage?, val ended: (Boolean) -> Unit,
) : InputTarget

/** 拖动超过阈值时读取现有本地文件路径。普通点击仍交给内容。 */
fun Ui.fileDragSource(
    id: String, paths: () -> List<String>, enabled: Boolean = true, subject: String? = null,
    image: RasterImage? = null, size: Size = Size.Natural, onEnd: (Boolean) -> Unit = {},
    content: Ui.() -> Unit,
) {
    val key = ids[id]
    val node = Node(key, "FileDragSource", theme, size, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
    if (enabled) node.register = { _, at -> bind(key, at, DragInput(paths, image, onEnd), subject) }
    add(node)
    child(node).content()
}
