# 界面配方

先看[最小窗口](README.md#在自己的窗口中使用)。下列声明可以放进 `design.content(window) { … }`、`ui.paint(…) { … }` 或单文件预览返回的 `Ui` 块。参数与默认值以[生成的组件索引](components/README.md)为准。

## 工具栏与窄窗

复用[五项工具栏](components/Toolbar.md)。`title` 和 `searchField` 根据系统测量和主题下限缩短。放不下时优先在 `spacer()` 处分行，尽量保留搜索框与刷新按钮的组合。工具栏不需要宿主指定坐标、字号或状态色。

- `row` 沿水平方向分配宽度，`column` 从上到下安排高度。`align` 控制交叉轴，`gap` 是相邻间距，`padding` 是容器内边距。用 `Space.SM`、`Space.MD` 等语义值。
- 优先保持自然尺寸。`Size.Grow` 或 `Size(weight = 2.0)` 分配剩余空间，达到上限后其他项目继续增长。不可缩小的自绘区显式给 `minHeight`。不要为正文写死高度。
- 流式文本按空白或中日韩文字边界换行。过长的不可分割词仍交给系统省略，同时会被检查报告。全文必须可见时扩大容器或改用可滚动文档。列表行、搜索内容和默认标题允许尾部省略，读屏描述保留全名。
- 页面放不下会自动显示垂直滚动条。滚轮优先交给指针下的列表，抵达边缘后滚动页面。键盘可用 Page Up、Page Down 配合 F6 抵达下方控件。

## 查找与重复全选

在内容对象中持有 `val query = TextField("find", "查找")`。在 `UiState.paint` 的界面声明里使用 `searchField(query)`。让同一个 `WindowContent` 接收快捷键和字段按键。下面的 `find`、`cancelFind` 分别由应用实现结果切换和取消查找。

```kotlin
override fun key(event: Key): Boolean {
    if (event.command && event.name == "f") {
        window.focus(query, selectAll = true)
        return true
    }
    return ui.key(event)
}

override fun fieldKey(field: TextField, event: Key): Boolean {
    if (field !== query) return false
    when (event.name) {
        "enter" -> find(query.text, backwards = event.shift)
        "escape" -> {
            window.finishText()
            cancelFind()
        }
        else -> return false
    }
    return true
}
```

首次按 ⌘F 或 Ctrl+F 时全选现有文字，再次按下会在同一个编辑器里重新全选。只调用 `focus(query)` 会保留已有选区。如果快捷键还要展开查找栏，先更新可见状态并调用 `window.invalidate()`。嵌入宿主可改用 `surface.focus` 和 `surface.finishText`，在下一帧登记待显示的字段。

组字时输入法先处理按键。按住控件时 Esc 先取消指针操作。模态菜单打开时，底层字段不会收到菜单的回车或 Esc。处理后的按键不会再触发默认的 `onSubmit`，应用显式结束编辑时仍会调用一次 `onEnd`。

## 设置页

在窗口工厂中保存 `var sync = true` 和 `var alerts = false`。应用的数据持久化和确认逻辑仍在事件回调里。

```kotlin
column("page", padding = Space.LG) {
    settingsPanel("general", "通用") {
        switch("sync", "自动同步", sync) { sync = it }
        switch("alerts", "完成时通知", alerts, enabled = sync) { alerts = it }
    }
    row("buttons") {
        spacer()
        button("reset", "恢复默认") { sync = true; alerts = false }
        button("done", "完成", ButtonStyle.PRIMARY) { window.requestClose() }
    }
}
```

`switch` 发布 `CHECK_BOX` 和真实选中状态，禁用项没有动作。按钮的主要样式与 `selected` 是两个独立的属性。危险操作用 `ButtonStyle.DANGER`。操作对象可能在按下后改变时传 `subject = currentId`，提交时再次核对对象。

## 主从浏览和虚拟列表

参考[可交互主从示例](../../gallery/src/commonMain/kotlin/gallery/Recipes.kt)和[列表用例](components/List.md)。`masterDetail` 只在自己的区域内排版。宽度低于 `stackBelow` 时先显示主列表，再显示详情，恢复宽度后回到两列。默认布局由应用固定，列表选择、键盘和响应式重排一直可用。用户自定义停靠、重排或浮动必须由应用另行显式开启。设计系统不负责这些能力。

列表行用内容的稳定键，不能把当前下标作为可重排对象的身份。列表只查询可见行，读屏时多查询相邻行用于滚入视区。每次选中新对象后，窗口原有的输入布局机制会刷新目标。异步替换整页前，调用 `window.finishText()` 和 `window.cancelPointer()`，更新状态后 `window.invalidate()`。

## 多列与层级数据

[表格与树](data.md)共用跨帧的 `DataModel`。用稳定键处理选择、排序和数据刷新。树的 `parent` 给出上级键，筛选会保留匹配路径。列可以附带比较器和原生编辑的转换函数。运行 `./marki preview Table` 或 `./marki preview Tree`，用 `./marki inspect Table --row 100000 --tree` 检查末行和实际布局数。

## 应用品牌和局部覆盖

```kotlin
var compact = false
var reduceMotion = false
val brand = Rgba(32, 108, 94)
val design = DesignSystem { dark ->
    val density = if (compact) Density.COMPACT else Density.COMFORTABLE
    val base = Theme(dark).withDensity(density).branded(brand)
    base.copy(motion = base.motion.copy(reduced = reduceMotion))
}
```

将同一个 `design` 用于窗口选项和内容。跟随系统是 `Appearance.SYSTEM`，需要强制配色时设 `window.appearance = Appearance.DARK` 或 `LIGHT`。应用在外部回调更新密度或动效后请求重绘。每个应用或窗口都可有独立的解析函数。

- `theme.palette` 提供语义色，`branded` 同时计算按钮前景、选区与焦点色。自定义色板时重新检查对比度。使用 `themed(local) { panel(...) { … } }` 可局部切换背景、文字和状态色。
- `theme.type` 中的每种样式包括字号、字重和行高。按当前 `Canvas` 的实际字宽布局。宿主提供普通与粗体系统字体。原生编辑期间使用 MarkI 编辑器已有的平台字号。自定义画布若没有 `labelWidth`，布局使用保守估计，检查会报告缺失的真实测量。
- `theme.space`、`sizes`、`shape` 和 `icons` 管理留白、控件尺寸、圆角与描边、图标尺寸与线宽。密度和显示器像素倍率彼此独立。图标由矢量路径绘制，无需附带图标字体。
- `theme.motion` 控制悬停和开关过渡。每个区域最多保留一个计时器。减少动态效果时直接展示最终状态。键盘焦点与禁用立即更新。
- 独立窗口用 `DesignSystem().options(...)`。嵌入时用 `controls.scene(canvas, theme.palette, density)`。局部主题只影响设计区域，宿主配色仍由 `scene.colors` 提供。只依赖 Core 时可直接用 `controls.scene(canvas)`。

## 嵌入、自绘和键盘

普通独立窗口使用 `design.content` 会自动连接事件。已有 `WindowContent` 可跨帧保留 `val ui = UiState(window)`，在 `paint` 调用 `ui.paint(scene, bounds, design.theme(window.dark)) { … }`。已有 `Surface` 的宿主改用 `UiState(surface)`，继续通过 `surface.frame` 和 `surface.describe` 传入本帧场景。将原生事件交给 `surface`，替换区域时调用 `ui.clear()`。同一窗口中为各区域指定独立根标识，如 `UiState(window, regionId = "left")`，并确保所有控件 ID 全局唯一。根标识与其 `.scroll` 后缀由区域保留。[表面输入路由](extensions.md#同一表面的多个区域)统一处理焦点、菜单和滚轮。

F6 让独立窗口进入控件导航，Tab 和 Shift+Tab 按声明顺序前后切换可用控件，Enter 或空格执行，Esc 或 F6 退出。普通 Tab 只切换原生字段。页面、滚动区和弹窗会自动滚到目标，长表单提交时也会定位到第一个错误字段。Tab 可以进入视口外的列表、表格和树。用方向键、Home、End 和翻页键浏览更多行。嵌入模式沿用宿主快捷键约定。文字输入法组字时优先交给系统编辑器处理。

嵌入宿主可用 `surface.keyboardNavigationActive` 决定下一个按键交给谁。`keyboardNavigation` 控制是否启用，`keyboardNavigationActive` 只读当前遍历状态。按 F6 进入或 `focusItem` 成功后立即为真，等待目标滚入视口时仍为真。按 Esc 或 F6 退出时立即为假。读取不会触发布局。读屏单独请求 `FOCUS` 不会启动键盘遍历。`semantics.focus` 记录上一次发布的焦点，可能要到下一帧才变化。

下面的宿主在正文和工具栏之间分发按键。先处理宿主自己的快捷键和输入法组字，再将弹层、编辑器和活动遍历的按键交给对应表面。这里的 `dialogOpen` 由应用自己的弹窗状态提供。

```kotlin
fun route(event: Key, surface: Surface, ui: UiState, dialogOpen: Boolean, document: (Key) -> Boolean): Boolean {
    if (ui.menuOpen || dialogOpen || surface.focused != null) return surface.key(event)
    if (event.name == "f6" || surface.keyboardNavigationActive) {
        if (surface.key(event)) return true
    }
    return document(event)
}
```

多个嵌入视图共用一个窗口时，可以在侧栏的 `Surface` 上设置 `onKeyboardNavigationExit`。只有按 F6 或 Esc 明确结束当前非模态控件遍历时才会同步通知。回调时框架已经退出遍历，宿主可以检查活动页和原生焦点，再决定是否交回正文。无需记录第二份导航状态或等待松键。菜单、弹窗、字段编辑、失焦、对象撤销和关闭视图不会主动要求交接。设置为 `null` 可取消监听，关闭表面时自动清除。

```kotlin
sidebar.keyboardNavigation = true
sidebar.onKeyboardNavigationExit = {
    if (isCurrentPage() && sidebarHasNativeFocus()) focusDocument()
}
```

[自绘示例](components/Custom.md)在局部裁剪区域里直接使用 `Scene`。PDF、提交图或图形画布的坐标变换和业务模型继续由应用维护。用 `scene.item`、`scene.describe` 和 `scene.drag` 声明操作，拖动要处理取消。不要让回调捕获本帧的 `Scene`、原生绘制上下文或临时坐标指针。
