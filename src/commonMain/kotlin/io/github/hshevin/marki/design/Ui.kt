package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

@DslMarker
annotation class UiDsl

/** A declaration scope. Keep application state, TextField and callbacks outside the paint. */
@UiDsl
class Ui internal constructor(
    private val container: Node, val theme: Theme, internal val registry: IdRegistry, val ids: UiIds = UiIds.Root,
    internal val stretchedColumn: Boolean = true,
) {
    internal fun add(node: Node) {
        reserve(node.id, node.component)
        container.children += node
    }

    internal fun reserve(id: String, type: String) = registry.register(id, type, container)

    internal fun scoped(path: UiIds, type: String): Ui {
        registry.register(path.prefix, type, container, scope = true)
        return Ui(container, theme, registry, path, stretchedColumn)
    }

    internal fun child(
        node: Node, path: UiIds = ids, stable: Boolean = node.layer == null && node.layoutMotion == null,
    ) = Ui(node, theme, registry, path,
        stretchedColumn && stable && node.group?.axis == Axis.VERTICAL && node.group.align == Align.STRETCH)

    internal fun group(
        id: String, component: String, size: Size, group: Group, content: Ui.() -> Unit,
    ) {
        val node = Node(ids[id], component, theme, size, group)
        add(node)
        child(node).content()
    }

    /** 局部替换主题。只影响此块内的声明，跨深浅色时用 panel 同时提供背景。 */
    fun themed(theme: Theme, content: Ui.() -> Unit) {
        val local = if (this.theme.motion.reduced && !theme.motion.reduced)
            theme.copy(motion = theme.motion.copy(reduced = true)) else theme
        Ui(container, local, registry, ids, stretchedColumn).content()
    }

    /** 沿横向分配宽度，按子项最小宽度换行。关闭 wrap 前先检查窄窗。 */
    fun row(
        id: String, gap: Space = Space.SM, padding: Space = Space.NONE,
        align: Align = Align.CENTER, wrap: Boolean = true, size: Size = Size.Natural, content: Ui.() -> Unit,
    ) = group(id, "Row", size, Group(Axis.HORIZONTAL, align, theme.space[gap], theme.space[padding], wrap), content)

    /** 从上到下排列，默认撑满可用宽度。用 align 指定短内容的水平位置。 */
    fun column(
        id: String, gap: Space = Space.MD, padding: Space = Space.NONE,
        align: Align = Align.STRETCH, size: Size = Size.Natural, content: Ui.() -> Unit,
    ) = group(id, "Column", size, Group(Axis.VERTICAL, align, theme.space[gap], theme.space[padding]), content)

    /** 带主题表面色与边框的列。嵌套时优先用普通 column 减少视觉层次。 */
    fun panel(
        id: String, gap: Space = Space.MD, padding: Space = Space.LG, size: Size = Size.Natural, content: Ui.() -> Unit,
    ) = group(id, "Panel", size, Group(Axis.VERTICAL, Align.STRETCH, theme.space[gap], theme.space[padding],
        panel = true), content)

    /** 沿父容器主轴按权重分掉剩余空间。固定留白用 gap 或 padding。 */
    fun spacer(weight: Double = 1.0) {
        require(weight > 0)
        add(Node("${container.id}.spacer.${container.children.size}", "Spacer", theme, Size(weight = weight), ink = InkBounds.box, wrapsAfter = true))
    }

    /** 窄窗中先缩短标题和搜索框，再将放不下的操作移到下一行。 */
    fun toolbar(id: String = "toolbar", size: Size = Size.Natural, content: Ui.() -> Unit) =
        group(id, "Toolbar", size, Group(Axis.HORIZONTAL, Align.CENTER, theme.space.sm, theme.space.md,
            wrap = true, panel = true), content)

    /** 设置区域自动添加标题。注入开关与操作，应用保留每个值和保存策略。 */
    fun settingsPanel(
        id: String, title: String, size: Size = Size.Natural, content: Ui.() -> Unit,
    ) = group(id, "SettingsPanel", size, Group(Axis.VERTICAL, Align.STRETCH, theme.space.md, theme.space.lg,
        panel = true)) {
        title("$id.title", title, style = theme.type.heading)
        content()
    }

    /** 宽窗显示两列，窄窗按声明顺序纵向堆叠。用稳定行 ID 保存选择。 */
    fun masterDetail(
        id: String, sideWidth: Double = 224.0, stackBelow: Double = 620.0, size: Size = Size.Natural,
        master: Ui.() -> Unit, detail: Ui.() -> Unit,
    ) {
        require(sideWidth.isFinite() && sideWidth > 0 && stackBelow.isFinite() && stackBelow > sideWidth + theme.space.md)
        group(id, "MasterDetail", size, Group(Axis.HORIZONTAL, Align.STRETCH, theme.space.md, 0.0,
            stackBelow = stackBelow, sideWidth = sideWidth)) {
            column("$id.master", content = master)
            column("$id.detail", content = detail)
        }
    }

    /** 在裁剪后的局部坐标绘制画布。内部的语义和命中由绘制者通过 Scene 注册。 */
    fun custom(id: String, size: Size, draw: Scene.(Rect) -> Unit) {
        add(Node(ids[id], "Custom", theme, size, ink = InkBounds.box, customDrawing = true, draw = { _, at, _ ->
            scene.inside(at) { scene.draw(Rect(0.0, 0.0, at.w, at.h)) }
        }))
    }
}
