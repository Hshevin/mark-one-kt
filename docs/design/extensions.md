# 自定义布局与控件

先用已有组件组合。要改变子控件的测量或排列，可以实现 [LayoutPolicy](../../src/commonMain/kotlin/io/github/hshevin/marki/design/LayoutPolicy.kt)。按钮、原生字段、列表等继续负责自己的绘制和交互。只绘制一幅固定尺寸的图时，用 [custom](components/Custom.md)。

## 按可用宽度排版

以下容器把一组子项居中排列。标题和按钮都参与测量，每项只占一行布局空间，标题内部仍可换行。宽度、位置和高度均为逻辑单位。

```kotlin
val centered = LayoutPolicy { measure ->
    val offsets = DoubleArray(measure.count)
    var top = 0.0
    for (i in measure.indices) {
        offsets[i] = top
        val w = minOf(measure.width, measure.preferredWidth(i))
        top += measure.measure(i, w)
    }
    LayoutResult(top) {
        for (i in indices) place(i, (width - childWidth(i)) / 2, offsets[i])
    }
}
layout("actions", centered) {
    title("heading", "准备导出报告")
    button("export", "导出") { exportReport() }
}
```

1. `intrinsic` 返回首选宽度和最小宽度。默认取各自最宽的子项。需要横向并排的容器可以重写此方法。`size(i)` 包含用户指定的固定值、上下界和权重。
2. `measure` 接收本轮可用宽度。按声明顺序从零编号，给每个直接子项分配一个介于零和可用宽度之间的有限值，调用一次 `measure(i, w)`。返回值是子项在这个宽度下的高度。调用后可以读取 `minimumHeight(i)`。`LayoutResult` 返回整组的首选和最小高度。默认两者相等。
3. `LayoutResult` 的末尾函数在父项分配最终高度后执行。用 `place(i, x, y)` 逐项放置，原点是容器左上角。第四个参数可以调整子项高度。放置顺序不改变绘制顺序或 Tab 顺序。框外的绘制、命中和读屏范围受容器裁剪。
4. 页面出现滚动条时可能用较小的宽度重测。输入预布局和区域复用也会改变调用次数。测量和放置都应无副作用。每次进入一个回调只使用它自己的作用域。保存数组或数字即可，跨回调访问子项、从子项重入父项、遗漏或重复放置都会使本次布局失败。

用 `./marki preview Layout` 打开[响应式双栏样例](../../gallery/src/commonMain/kotlin/gallery/Policies.kt)，调窄至 480 个逻辑单位以下检查堆叠。只需一个子项时，可直接复制[最小消费端用例](components/Layout.md)。

## 输入经过哪些目标

同一份布局产生控件、按键目标、滚动范围和字段命令。只有完整声明成功后才替换上一份路由。被撤下的页面不能执行旧动作。宿主在输入法组合期间保留按键，弹出菜单从打开当次就接管导航，模态对话框只允许自己这一层的控件参与。原生编辑器的 Enter 或 Esc 优先交给拥有该字段的控件。

- 键盘跟随显式焦点及其读屏父项。用 F6 和 Tab 进入列表后，方向键可交回该列表。没有显式焦点时，最近操作的集合可以继续处理按键。只有一张列表或表格时，它也能接收首次方向键。
- 滚轮按当前指针、绘制顺序、祖先裁剪和逆变换命中。上层普通按钮会遮住下层列表。内层滚到底后，剩余事件交给它的祖先或页面，不能穿透到重叠的兄弟控件。
- 滚动另一张列表会改变下一次集合按键的去向，读屏光标仍保留原位置。读屏再次请求焦点时，即使仍是同一项，也会重新取得按键。

## 在已有画面上放置菜单按钮

同一窗口已经绘制了文档、图片或画布时，保留一个 `UiState(surface, "tools")`，在该表面的 `describe` 块中先画正文，再画菜单入口。以下两个矩形都使用调用方 `Scene` 当前的局部坐标。

```kotlin
scene.scope(documentId) {
    ui.paintOverlay(scene, buttonArea, viewport, theme) {
        menuButton("spacing", "行间距", size = Size(height = buttonArea.h)) {
            listOf(
                MenuEntry("normal", "标准", checked = normal) { setSpacing(documentId, 1.0) },
                MenuEntry("double", "双倍", checked = !normal) { setSpacing(documentId, 2.0) },
            )
        }
    }
}
```

- `bounds` 约束控件。根背景透明，按钮仍按主题绘制。普通 `paint` 仍填充根背景。把 `popupBounds` 设为完整的可交互视口，菜单及其外点关闭区域受这个范围和外层裁剪的共同限制。不要先用只包住按钮的 `scene.inside` 把视口裁掉。
- `menuOpen` 从打开动作起就可读。菜单替换同一场景中先前登记的命中、字段及读屏内容。菜单打开时先转发按键和滚轮给这个 `UiState`。外点、Esc、读屏的 `DISMISS` 或 `ui.blur()` 都可以关闭菜单。带 Command、Ctrl 或 Alt 的应用快捷键先关闭菜单并返回 `false`，方便宿主继续处理。
- `Surface` 仍负责指针、编辑器和组合输入。窗口失焦时转发 `blur`，卸载时调用 `ui.clear()`。业务目标可能变化时使用 `scene.scope(subject)`，动作里仍要核对当前对象。自管窗口应在状态变化时请求重绘，遵循[输入刷新约定](../../README.md#两帧之间的输入和焦点)。

[完整的嵌入菜单示例](../../checks/design/src/commonMain/kotlin/starter/EmbeddedMenu.kt) 可用同一份 MarkI 库单独编译。
