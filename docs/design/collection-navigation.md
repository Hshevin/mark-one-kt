# 页内滚动与集合键盘导航

一个 `UiState` 可以同时管理固定标题、多个滚动区和页面弹层。滚动位置由各自的 `ScrollState` 持有。键盘焦点属于当前 `Surface`，选择和打开文件等业务动作仍由应用管理。示例可用 `./marki preview ScrollArea` 和 `./marki preview NavigableCollection` 运行。

## 在布局内分配视口

```kotlin
fun Ui.reader(side: ScrollState, pages: ScrollState, chapters: Ui.() -> Unit, body: Ui.(ScrollViewport) -> Unit) {
    title("heading", "阅读")
    row("panes", wrap = false, align = Align.STRETCH, size = Size.Grow) {
        column("side", gap = Space.NONE, size = Size(width = 160.0)) {
            title("chapters", "目录")
            scrollArea("outline", "目录", side) { chapters() }
            text("hint", "用方向键浏览")
        }
        scrollArea("pages", "页面", pages, content = body)
    }
}
```

- [scrollArea](components/ScrollArea.md) 只滚动纵向内容。`Size.Grow` 分配剩余高度，在横向父布局里配合 `Align.STRETCH` 撑满该行。在列表、对话框或其他滚动区内嵌套时，给内层明确高度，例如 `Size(height = 180.0)`。
- 每个区使用不同的 `ScrollState`，在页面外持有，或通过 [remember](components/Remember.md) 按局部键持有。页面的 `UiState.scroll` 已由根布局占用。撤下区域后旧输入和读屏动作失效。重新挂载时，外部传回的同一个状态保留位置，并按新内容长度收窄范围。
- 子项的 ID 保持原样。区域名为 `pages` 时，内容布局和滚动条分别保留 `pages.content`、`pages.scroll` 两个 ID。使用 `idScope` 隔离重复的局部名。
- 内容声明发生在外层分配尺寸后，每次布局一次。`ScrollViewport.bounds` 相对本次 `UiState.paint` 的内容原点，`width`、`height` 是可用尺寸，已预留宽 10 个逻辑单位的滚动条槽，极窄时至多留四分之一。`offset` 是声明时的滚动位置。若要嵌入另一个宿主，可通过 `LayoutObserver.placed` 取分配位置，观察器的 `bounds` 包含传给 `paint` 的原点。
- 滚轮先交给命中位置的最内层，不能再滚动时交给祖先，最后交给页面或宿主。子内容、命中、读屏和字段注册共用同一裁剪范围。指针拖动滚动条时按 Esc 恢复。页面弹层使用自己的输入优先级。

**只读面板**　使用 `Controls.scene` 和 `UiState(animate = false)` 时，可由宿主转交 `ui.key(event)` 和 `ui.wheel(point, dx, dy, false)`，然后主动安排绘制。也可以用 `UiState(onRedraw = { controls.invalidateSemantics(); redraw() })` 同时接收读屏滚动、按键和滚轮触发的重画请求。滚轮使用场景根坐标和逻辑单位。在没有焦点或此前目标时，优先交给唯一的列表或表格。没有这类控件且只有一个可见、可滚动的区域时，它可以接收首个翻页键。多个区域并列时先让滚轮选定其中一个。完整的 F6 导航、原生编辑和延后激活需要挂载到 `Surface`。

## 只声明可见行和相邻行

[完整单列用例](components/NavigableCollection.md) 与[多列网格](../../gallery/src/commonMain/kotlin/gallery/ScrollingRecipes.kt) 都直接使用公开组件。给 `layout` 传完整的内容高度，按全局行号放置实际声明的子项。对于按行排列的多列网格，`rows` 接收总行数，`navigableCollection` 接收总条目数。

```kotlin
val visible = viewport.rows(rowCount, rowHeight, gap, top)
val materialized = viewport.rows(rowCount, rowHeight, gap, top, extra = 1)
```

在 `materialized` 中为可操作项声明 `collectionItem`，只在 `visible` 内解码缩略图。首尾相邻行用于读屏 `REVEAL`，未滚入前不会接受点击、聚焦或激活。不要先用 `map` 读取整个数据源。相邻行也要提供与可见时相同的 ID、上下文、启用状态和全局序号。

对于目录和批注等变高行，可以复用已有的单调行位置索引。`rows` 二分查找首末位置。此例集合从滚动区顶部开始，`tops` 包含末尾高度。

```kotlin
val bounds: (Int) -> Rect = { r ->
    Rect(0.0, tops[r], viewport.width, tops[r + 1] - tops[r])
}
val rows = viewport.rows(count, extra = 1, rowBounds = bounds)
val keys = CollectionNavigation(
    rowHeight = 40.0, revision = orderVersion, rowBounds = bounds,
    indexOf = { id -> indices[id] ?: -1 },
) { index -> CollectionTarget(ids[index], subject = subjects[index], enabled = enabled(index)) }
```

[collectionRows](components/CollectionRows.md) 可以直接根据这些矩形放置可见行。`collectionItem(hit = …, custom = …)` 可以保留宿主整行自绘，同时缩小点击和读屏区域。完整用例见[阅读器迁移](migration.md)。

等宽网格的 `rowBounds` 参数是行号，使用矩形的 y 和高度。每行列数不同时保持 `columns = 1`，按顺序提供每个条目的矩形。相同 y 的条目从左到右排列，上下键移动到相邻行内横向中心最近的可用项。传给导航时相对集合顶部，传给 `viewport.rows` 时相对滚动内容顶部。若集合前还有固定内容，取可见行时加上这段内容的高度。等高模式将 `rowHeight`、`rowGap`、`top` 分开传入。传入 `rowBounds` 后以实际位置为准，`rowHeight` 仍需为正。

## 键盘焦点、选择与激活

快捷键、对照表等只读内容可以在普通 `collection` 中使用 [collectionText](components/CollectionText.md)。一个条目可在 `draw` 里画多列，只发布一条完整的 `Role.TEXT` 名称、全局索引和总数。它没有点击、聚焦或回车动作，Tab 会跳过，屏外相邻行仅支持 `REVEAL`。对于可操作集合，`CollectionNavigation.item` 只指向主操作，独立的辅助按钮和说明文字放在索引之外。

1. 保留原来的 `collectionItem`、自绘和辅助按钮。将需要键盘移动的 `collection` 改为 `navigableCollection`，给出列数、位置和按全局序号查询的 `CollectionTarget`。普通 `collection` 中，Tab 可逐个到达已声明的可操作条目。离屏条目先滚入，再获得焦点。辅助按钮仍有自己的 Tab 位置，不占集合索引。
2. `CollectionTarget` 和对应条目的本地 `id`、`subject`、`enabled` 必须一致。用稳定键标识数据，按键回调只查询轻量元数据。排序、过滤或换数据源时更新不可变的 `revision`，让上一批未完成的按键失效。业务数据变化仍应使用 `stateOf` 或显式请求更新。
3. 独立窗口按 F6 进入，Tab 和 Shift+Tab 按声明顺序切换可用控件，首尾循环。页面和嵌套滚动区会把目标滚入视口。普通 Tab 只在字段间移动。滚动后若没有当前焦点，正向从视口内第一项进入，反向从最后一项进入。嵌入宿主设置 `surface.keyboardNavigation = true`，将未接管的按键传给 `surface.key(event, composing)`。输入法组字和原生编辑保持原有优先级。左右按全局顺序跨行，上下按列移动，Home、End、PageUp、PageDown 按可用目标移动。回车和空格由框架执行当前项的 `onPress`。Esc 或再次按 F6 退出。
4. 若需从事件中显式定位，可用 `ui.focusItem("files", 42)` 或 `ui.focusItem("files", "file-abc")`。前者按全局零基序号，后者按条目本地 ID。离屏身份查询须提供 `indexOf`。传入作用域解析后的集合 ID。返回 `true` 表示接受请求，下一次有效布局仍会核实目标。不要在声明、测量或绘制时发焦点命令。
5. 当前控件的 `ControlDraw.state.focused` 与语义焦点使用同一目标。`selected` 只表示业务选择。焦点移动时不触发选择或打开。无需自行缓存读屏序号、排队补焦点或模拟 F6。
6. 有同步输入布局时，快速回车会先核实新目标。暂时不能出帧的嵌入宿主可以继续合并移动，激活要等发布新布局并回到主事件循环。撤下目标、替换身份、禁用、切换焦点、打开菜单或关闭表面会撤销不再有效的动作。没有可用布局时不会回放旧坐标。

遇到离屏的列表、表格、树、`navigableCollection` 或自绘区域，Tab 先滚到区域顶部，进入第一个可操作项。Shift+Tab 从底部进入最后一项。没有可操作项就跳过。虚拟控件内部只遍历已显示的可操作项，更远的行用方向键到达。

在打开的 `dialog` 里也可以放置集合和独立滚动区。F6 先到关闭按钮，用 Tab 进入集合后，方向键和翻页键只移动这个弹窗中的焦点。显式定位时可在弹窗正文里用 `ids["files"]` 取得完整集合 ID，传给事件里的 `ui.focusItem`。相同区域、外层作用域和弹窗身份在下一次布局时延续导航。首开、退出、替换 `subject` 或换到另一个区域会撤销未完成的移动与激活。不要在不同对象间复用同一弹窗身份。

键盘示例和三端测试使用同一份公开编译契约，见[独立扩展测试](../../checks/extensions/src/commonTest/kotlin/extensions/ExtensionsTest.kt)。
