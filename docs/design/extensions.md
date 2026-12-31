# 自定义布局与控件

列表或多列网格需要保留焦点、自动翻页和虚拟化时，参见[页内滚动与集合键盘导航](collection-navigation.md)。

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

## 控件自己决定尺寸和交互

单个可操作控件用 [control](components/Control.md)。用 [inputGroup](components/InputGroup.md) 可以组合已有控件和原生字段，为整组设置后备按键和滚轮。下例中选择值归应用，菜单只维护本次展开的临时状态。

```kotlin
val value = density.value
control("spacing", "行距 · $value", subject = documentId, measure = {
    val natural = textWidth(value) + 48.0
    ControlSize(natural, theme.sizes.control, minOf(84.0, natural))
}, onPress = {
    openMenu(listOf("紧凑", "标准", "宽松").map { option ->
        MenuEntry("spacing/$option", option, checked = value == option) {
            if (currentDocumentId() == documentId) density.value = option
        }
    })
}) {
    val colors = theme.palette.button(ButtonStyle.SECONDARY, state)
    val paper = colors.fill ?: background
    panel(bounds, paper, colors.focus ?: colors.border)
    text(value, bounds.outset(-4.0), color = colors.ink, on = paper, center = true)
}
```

- `ControlMeasure.width` 为 `null` 时返回自然宽度和最小宽度。宽度分配后再次调用，使用本次高度。可能先以页面全宽试排，再扣除滚动条重测。`textWidth` 用当前宿主的文字测量与缓存。测量和绘制时只读取状态。
- 只刷新输入布局时，框架登记控件并跳过 `control` 的绘图回调。比较绘制差异时仍会调用它。不要用绘图回调初始化交互状态。`custom` 仍可在同一个 `Scene` 中登记和绘图。
- `ControlDraw.bounds` 从控件左上角的零点开始，超出部分被裁剪。`state` 同时给出启用、悬停、按下、选择和焦点。`menuOpen` 表示此按钮的菜单是否打开。`text` 处理单行，公开绘制方法保留主题、图标和布局诊断。跨回调不能使用测量、绘图或操作作用域。需要自行注册多个命中区时可选 `custom` 或组合多个子控件。
- `name` 作为读屏名称。按钮、复选框、普通选项和菜单项支持按下操作。按下、回车、空格和读屏激活使用同一个 `onPress`。菜单项在展开时取一次快照，选择时仍要核实业务对象。禁用项保留读屏描述，没有操作。
- 控件的 `onKey` 和 `onWheel` 优先于外层 `inputGroup`。返回 `false` 表示仍需继续处理。原生编辑器只向 `onFieldKey` 传递 Enter 和 Esc，合成中的文字优先留给输入法。回调改变模型、打开菜单或卸载当前页面后，不再沿旧路由继续传递。

[独立的网格和下拉选择工程](../../checks/extensions) 展示了按宽度换行、系统字段、菜单取消、跳过禁用项和宿主快捷键。它可以直接用原有的单一坐标编译。

## 让卡片和网格保留集合语义

只读行用 [collectionText](components/CollectionText.md) 表达一条完整名称，例如命令和对应键位。支持相邻行揭示，不产生按钮或 Tab 停靠点。

用 [collection](components/Collection.md) 声明名称和总数，再把 [collectionItem](components/CollectionItem.md) 放进 `row`、`column` 或自定义 `layout`。集合本身按无间距纵列排列，不增加 ID 前缀，也不创建第二份选择或滚动状态。选择值、数据和封面加载由应用管理。条目可以与独立的“更多”按钮、图标及自绘区域一起排版。

```kotlin
collection("library", "文件", files.size) {
    layout("grid", gridPolicy) {
        for ((index, file) in files.withIndex()) {
            val key = file.id
            collectionItem("file-$key", file.title, index, subject = key, selected = key == selectedId,
                measure = { ControlSize(154.0, 84.0, 96.0) },
                onPress = { openIfPresent(key) }) {
                val paint = buttonPaint()
                val fill = paint.fill ?: background
                panel(bounds, fill, paint.focus ?: paint.border)
                text(file.title, bounds.outset(-8.0), color = paint.ink, on = fill, center = true)
            }
        }
    }
}
```

- `count` 是完整数据集的大小。`index` 从零开始，在同一个集合中唯一。排序后按新位置更新索引，保留业务 ID 和 `subject`。屏内条目共享 `control` 的测量、绘制、键盘、指针和读屏动作。`Role.LIST` 提供总数，`Role.ITEM` 带父项、索引和选中状态。
- 大集合可按 `ui.scroll.offset` 和当前视口高度只声明可见行及上、下各一行。`LayoutPolicy` 返回完整内容高度，并将这些子项放到内容坐标对应的位置。页面会扣除滚动偏移。若列数随宽度变化，应计算滚动条占宽后的列数，并在数据缩减时将首行限制在新范围内。不要在绘制中修改滚动位置。
- 读屏启用时，框架按行顶边分组，仅为视口上、下最接近的已声明行发布屏外条目。启用的相邻项只支持 `REVEAL`，不绘制、不命中。揭示只滚动当前 `UiState.scroll` 并请求更新。重新取得屏内条目后才能按下。部分可见项保留裁剪后的实际命中范围。
- 自动揭示适用于页面和 `scrollArea` 内的纵向滚动，会从最内层逐级向外调整。仿射变换和退出动画内不推断相邻位置。嵌套布局自身裁掉的内容不能通过页面滚动恢复。集合整组可用 `region` 复用，分开缓存条目时按当前集合重新登记。

[独立消费端](../../checks/extensions/src/commonTest/kotlin/extensions/ExtensionsTest.kt) 在三种缩放下核对了网格条目、揭示动作和程序唤起的菜单。

## 可拖动的数值

[rangeControl](components/RangeControl.md) 与按钮使用相同的 `ControlMeasure` 和 `ControlDraw`。在自绘区里也可直接调用 `scene.rangeInput` 注册手势和读屏，选色器的四条通道用的是同一实现。应用在声明时提供当前值、最小值、最大值、步长和方向。

- `valueAt` 收到按下时控件的完整局部矩形和相对它的坐标，拖出边缘时坐标可能超出范围。这里定义轨道内边距、方向和取整方式。框架把结果限定在区间内。键盘和读屏按 `ControlRange.step` 增减。
- 从按下开始预览，`onChange` 更新业务对象。松开时 `onCommit` 提交一次，Esc 或中断时 `onCancel` 收到初始值，默认用 `onChange` 还原。需要保存组合草稿时在 `onBegin` 记录快照。目标可替换时传 `subject`，回调捕获当前对象，不能按可变下标回写。
- 调节控件保留 `Role.DRAG_HANDLE` 并提供 `range`。原生读屏将这个组合识别为滑块，普通拖动柄保持原角色。按 F6、Tab 聚焦后，方向键按步长改变，Home 和 End 移到两端。读屏可以指定范围内的值，或递增、递减。禁用项只提供描述。

[独立消费端](../../checks/extensions/src/commonMain/kotlin/extensions/Quality.kt) 包含带边距和步长的导出质量示例。

## 输入经过哪些目标

同一份布局产生控件、按键目标、滚动范围和字段命令。只有完整声明成功后才替换上一份路由。被撤下的页面不能执行旧动作。宿主在输入法组合期间保留按键，弹出菜单从打开当次就接管导航，模态对话框只允许自己这一层的控件参与。原生编辑器的 Enter 或 Esc 优先交给拥有该字段的控件。

- 键盘跟随显式焦点及其读屏父项。用 F6 和 Tab 进入列表后，方向键可交回该列表。没有显式焦点时，最近操作的集合可以继续处理按键。只有一张列表或表格时，它也能接收首次方向键。
- 滚轮按当前指针、绘制顺序、祖先裁剪和逆变换命中。上层普通按钮会遮住下层列表。内层滚到底后，剩余事件交给它的祖先或页面，不能穿透到重叠的兄弟控件。
- 滚动另一张列表会改变下一次集合按键的去向，读屏光标仍保留原位置。读屏再次请求焦点时，即使仍是同一项，也会重新取得按键。

## 同一表面的多个区域

每个区域跨帧持有一个 `UiState(surface, regionId)` 或 `UiState(window, regionId)`。独立窗口在 `WindowContent.paint` 中绘制。嵌入视图在同一次 `surface.frame` 的 `surface.describe` 内绘制，把原生按键、失焦、指针和滚轮交给 `surface` 一次即可。不同区域使用独立根标识和全局唯一的控件 ID。一个区域被成功布局移除时自动撤销输入；要在下一帧前撤下它，可立即调用 `ui.clear()`。

- 模态内容优先。普通菜单和对话框在同一场景收尾时统一提交图形，正文晚画也不会盖住它们。登记命中和读屏、调用声明和绘制函数都仍在原位置同步执行。多个模态层同时声明时由最后一个接管。需要覆盖整个窗口时用未变换的最外层 `Scene` 和完整的 `popupBounds`。捕获为图层的子场景、绘图变换以及显式委托的工作区保留自己的局部绘制顺序。
- 具有显式焦点或已选集合的区域先接收无修饰的方向键、Home、End、翻页、回车和空格。未处理时继续交给宿主。其他按键和快捷键优先交给宿主。仅点按一个按钮不会保留键盘焦点或让之后的回车和空格重复执行。字段命令按正在编辑的对象分发，输入法组合优先。焦点所在区域或最近一次操作的列表优先于其他区域。没有焦点且候选不唯一时不会猜测第一张列表。嵌入应用可通过 `surface.keyboardNavigation = true` 开启 F6 和起始 Tab。
- 滚轮按指针选择最上面的区域。在 `custom` 中嵌入另一份 `UiState` 时，子区域先接收指针所在位置的滚轮。内层不能继续滚动时依次交给实际父区域和宿主。后绘制的上层控件可以遮住子区域。缩放手势留给应用。旧宿主在回调内显式转交事件时，同一事件只能由命中或聚焦的区域处理一次。裸 `Controls`、没有绑定表面的预览及自行路由坐标的工作区仍由调用方负责输入。

## 弹层里借用原生绘图上下文

`Scene` 的普通图形、文字和图像跟随弹层顺序，文字仍用当前宿主的测量缓存。直接调用宿主的原生绘图方法会立即执行，可能被稍后提交的弹层背景覆盖。用 `scene.drawNative { ... }` 把这段绘制插到图层的正确位置。即使其他区域在后面声明，操作也使用原先的原点和裁剪。只测量布局时不会执行。

```kotlin
custom("document", Size(height = 160.0)) { box ->
    fill(box, paper)
    drawNative { drawPage(hostContext, box) }
    label("预览", box, color = ink)
}
```

宿主必须保证 `hostContext` 和文档数据在本次 `surface.describe` 返回前有效。块可能在 `custom` 返回后执行，不能捕获 `Scene`、注册操作、修改状态或提前关闭借用的资源。无法保持上下文时，先画到 `RasterImage`，用 `scene.image` 提交。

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
- `menuOpen` 从打开动作起就可读。菜单替换同一场景中的命中、字段及读屏内容，独占未关闭前的普通按键和滚轮。外点、Esc、读屏的 `DISMISS` 或 `ui.blur()` 都可以关闭菜单。带 Command、Ctrl 或 Alt 的应用快捷键先关闭菜单并返回 `false`，方便宿主继续处理。
- `Surface` 仍负责指针、编辑器和组合输入。窗口失焦时调用 `surface.blur()`，卸载时调用 `ui.clear()`。业务目标可能变化时使用 `scene.scope(subject)`，动作里仍要核对当前对象。自管窗口应在状态变化时请求重绘，遵循[输入刷新约定](../../README.md#两帧之间的输入和焦点)。

### 从右键或程序打开

在 `SurfaceContent.context` 或 UI 线程事件中调用 `ui.showMenu`。把右键位置作为宽高均为零的矩形传入，也可以传一个控件矩形。锚点使用整个表面的逻辑坐标，嵌入原点和滚动偏移由框架处理。按钮与右键可以调用同一个菜单项工厂。

```kotlin
override fun context(at: Pt, hit: Hit?): Boolean {
    val target = currentDocumentId() ?: return false
    val entries = listOf(MenuEntry("reset", "恢复默认行距") {
        if (currentDocumentId() == target) setSpacing(target, 1.0)
    })
    return ui.showMenu("spacing", "行间距", Rect(at.x, at.y, 0.0, 0.0), entries)
}
```

先在该表面挂载 `ui.paint` 或 `ui.paintOverlay`。菜单可以超出工具栏，锚点须落在 `popupBounds` 与外层实际裁剪的交集内。普通 `paint` 使用页面范围。使用未做仿射变换的宿主绘制菜单，可以在其内部自由排版控件。菜单固定在表面位置，切换外层 `scene.scope`、移除区域或失去锚点时自动关闭。业务对象变化时也可主动调用 `ui.blur()`。

返回 `true` 表示本次菜单已接管输入。未挂载、绘制中、已有模态层、指针被捕获、输入法组字中、位置无效或菜单项为空时返回 `false`。首次绘制前同样可以按 Esc 取消。菜单项列表在打开时复制，ID 必须唯一且名称不能为空。使用不同的菜单标识和菜单项标识。

### 选择命令后打开另一个菜单

同一个 `UiState` 可以在当前菜单项的 `choose` 回调中直接调用一次 `showMenu`。第一层可以来自 `menuButton`、`openMenu` 或 `showMenu`。传入当前的表面锚点，框架会保留输入遮挡，直到新菜单接管或回调结束。

```kotlin
fun more(ui: UiState, anchor: Rect, move: () -> Unit): Boolean {
    val position = MenuEntry("position", "位置") {
        ui.showMenu("position-menu", "位置", anchor, listOf(MenuEntry("center", "居中", choose = move)))
    }
    return ui.showMenu("tools", "更多", anchor, listOf(position))
}
```

在回调入口 `menuOpen` 已为 `false`，接续成功后立即为 `true`。按 Esc 关闭当前菜单，不会退回第一层。无需调用 `blur()`、手动刷新或排队重试。失焦、切换作用域、撤下区域或关闭窗口会撤销接续。需要区分文档时，绘制区域使用稳定的 `scene.scope`，实际执行命令前仍应核对业务对象。回调返回以后再次调用遵循普通菜单规则。

[完整的嵌入菜单示例](../../checks/design/src/commonMain/kotlin/starter/EmbeddedMenu.kt) 可用同一份 MarkI 库单独编译。
