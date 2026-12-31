# 从自绘阅读器迁到设计层

在窗口外或窗口工厂里持有文档、选择、比例和字段。每次布局只读快照，回调按稳定 ID 核对当前窗口仍拥有该文档。

| 原接口 | 迁移写法 |
| --- | --- |
| `ListView` | 等高行用 [list](components/List.md)。自绘目录用 [scrollArea](components/ScrollArea.md)、[navigableCollection](components/NavigableCollection.md) 和 [collectionRows](components/CollectionRows.md)。 |
| `TabStrip` | 用 [documentTabs](components/DocumentTabs.md) 声明标签栏，传入 `DocumentTabs` 快照。宿主通过同一快照的 `bounds(area)` 查询位置。 |
| `TabStripStyle` | 用 `DocumentTabStyle`。紧凑宽度上限改为 `compactPitch`，关闭区域用 `closeWidth`，自绘标题用 `drawTab`。 |
| `TabItem` | 用 `DocumentTab(id, title, closable)`，标题可重复，ID 唯一且稳定。 |
| `TabSlot` | 从 `DocumentTabBounds.visible` 取 `DocumentTabSlot`，用 `index` 查快照中的原文档。 |
| `TabHit` | 先判断 `overflow`，再用 `tabAt(point)` 查标签，区分标签内的 `close` 和主体。标题栏空白用 `draggable(point)`。 |
| `SplitPane` | 用 [splitView](components/SplitView.md)。从可用长度扣除 `divider` 再换算比例，比例限制在 0 到 1。原生范围值也改用比例。 |
| `MenuState` | 固定入口用 [menuButton](components/MenuButton.md)，上下文菜单用 `UiState.showMenu`。需要预先测量遮挡区时用 `ui.menuBounds(viewport)`。 |
| `Scene.button` | 用 [button](components/Button.md) 或 [iconButton](components/IconButton.md)。自绘时单独绘制文字并用 `scene.item` 登记操作。 |
| `Scene.submitButton` | 用 `scene.submitItem(id, area, name, field)` 登记当前编辑会话的完成操作，外观另画。 |
| `Colors` | 设计层直接用 `theme.palette`。只用 Core 时可传 `SceneStyle(surface, text, accent)`，或采用默认配色。 |
| `Scheme.colors()` | 直接传 `Scheme`，它已实现 `SceneStyle`。 |

## 场景配色与完成编辑

独立窗口用 `DesignSystem().options(...)`。自绘宿主将原来的底色、文字和强调色传给 `SceneStyle`，其余颜色按三色派生。需要精确匹配已有主题时用 `Scheme`。旧字段 `paper`、`secondary`、`hairline`、`strong`、`onStrong` 分别对应 `surface`、`muted`、`divider`、`accent`、`onAccent`。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun readerScene(controls: Controls, canvas: Canvas, theme: Theme, scale: Double) =
    controls.scene(canvas, theme.palette, scale)

fun hostScene(controls: Controls, canvas: Canvas, paper: Rgba, ink: Rgba, accent: Rgba) =
    controls.scene(canvas, SceneStyle(paper, ink, accent))

fun Scene.done(box: Rect, field: TextField) {
    label("完成", box, center = true)
    submitItem("done", box, "完成", field)
}
```

在活动字段所在的场景中登记完成操作。先读取原生编辑器的最后文字，再执行字段的 `onSubmit`。字段结束编辑或重新打开后，旧操作失效。

## 双文档和批注

[完整消费端](../../checks/design/src/commonMain/kotlin/preview/Reader.kt) 可直接离屏运行。窄窗上下分栏，拖动标签可排序。宿主通过 `Reader` 构造参数处理拖出请求。

```sh
./marki check --recipe checks/design/src/commonMain/kotlin/preview/Reader.kt --json
```

- 用 `LayoutObserver.placed` 取标签栏的实际矩形，传给同一快照的 `bounds`。用 `tabAt` 查标签，`close` 和 `overflow` 给出操作位置。仅 `draggable` 返回真的点可作系统拖动区。宿主先判断原生标题栏按钮。拖动距离达到相邻标签起点间距的一半时，`onMove(id, index)` 报告新的零基位置。宿主按 ID 移动文档，重新布局时保持 ID，Esc 或取消捕获会回报起始位置。紧凑模式不换位。`onDrop` 给出释放点和按下时布局中的目标，已实时换位时只处理拆窗，避免重复排序。
- `DocumentTabStyle(closeVisibility = CloseVisibility.SELECTED_OR_HOVERED)` 仅在选中、悬停或关闭操作有焦点时显示关闭图标。读屏操作始终保留。`drawTab` 收到整张标签的 `ControlDraw`、文档和可见的 `DocumentTabClose`，可用自己的字号、图像和底色。关闭框坐标相对标签，隐藏时传入 null。
- 分栏的 `onPreview` 只更新画面，Esc 会传回按下前的偏好。用 `onCommit` 更新并保存。自绘宿主可用 `SplitLayout.bounds(area, ratio)` 取两侧矩形，也可在两栏里用 `custom` 和 `Size.Grow`。纯布局夹限不会改写偏好。示例给每栏左侧留出与右侧滚动槽相同的宽度，避免分隔条两边留白不等。
- 锚定浮层的坐标相对当前页面视口。跨工具栏展示批注时，让浮层所在的 `paintOverlay` 使用整个文档区作为页面。浮层独立滚动，点外面或 Esc 关闭，焦点在事件循环下一轮归还。一个区域同时只开一个浮层或对话框。长内容和滚动条位于同一圆角面板内。Page Down 和 End 交给当前区域，宿主无需再滚一次。

将复制等常用操作放入 `actions`。标题过长时会省略，读屏保留完整名称。标题、操作和关闭按钮固定，分隔线下方只有正文滚动。窗口有空间时，即使 `maxHeight` 很小，也会为标题栏和一行正文留出高度。

```kotlin
fun Ui.exampleAnchoredPopup(open: Boolean, anchor: Rect, note: String, copy: (String) -> Unit, dismiss: () -> Unit) {
    anchoredPopup("comment", open, "批注", anchor,
        actions = { button("copy", "复制", ButtonStyle.QUIET) { copy(note) } },
        onDismiss = dismiss) {
        text("words", note)
    }
}
```

## 自绘批注行和摘录

[独立消费端](../../checks/design/src/commonMain/kotlin/starter/BookRows.kt) 直接组合 [collectionRows](components/CollectionRows.md) 和 [collectionItem](components/CollectionItem.md)，无需叠放空控件。每个索引声明一个根节点。行高由布局分配。单独使用时用 `size` 或 `measure` 给出高度。

- `hit` 是行内局部矩形，裁到行框后用于点击、焦点和读屏。只绘图用 `draw`。需要原宿主的 Scene 或行内独立操作时用 `custom`，它与 `Ui.custom` 一样也会在输入布局执行。不要保存 Scene。
- `viewport.rows`、`collectionRows` 和 `CollectionNavigation` 可共用按内容坐标计算的 `rowBounds`。不等宽网格保持 `columns = 1`，按从上到下、从左到右提供每项矩形。顶部相同的项属于同一行，上下键按水平中心选最近可用项。只查询相邻行，不预先读取整个集合。固定列数的网格仍按列移动。为读屏多声明完整的相邻行，标题也计入可见范围。
- 独立 `Controls` 可用 `UiState(onRedraw = { controls.invalidateSemantics(); redraw() })` 接收重画请求。宿主转交 `ui.key` 和 `ui.wheel`。完整的 F6 导航和原生编辑仍使用 Surface。

## 嵌入式菜单

[可编译菜单示例](../../checks/design/src/commonMain/kotlin/starter/EmbeddedMenu.kt) 展示了点锚、矩形锚和连续菜单。在同一次 `surface.describe` 里调用 `ui.paintOverlay(scene, toolbar, viewport, theme)`。菜单可以越过工具栏，在视口内避让边缘。首次挂载成功后才能调用 `showMenu`，其锚点使用 Surface 坐标。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun showNote(ui: UiState, at: Pt, open: () -> Unit) =
    ui.showMenu("selection", "选区", Rect(at.x, at.y, 0.0, 0.0),
        listOf(MenuEntry("annotate", "添加批注", choose = open)))
```

开启 `surface.keyboardNavigation`，将指针、滚轮、按键各交给 Surface 一次。F6 进入导航，Tab 到关闭按钮，左右键移动标签焦点，空格选择。菜单关闭后继续处理未消费的快捷键。宿主自管的 F1、F11 可先调用 `ui.blur()` 收起菜单。卸载用 `ui.clear()`。

若窗口分开绘制文档和菜单，先调用 `ui.menuBounds(viewport)`，把返回值作为底层视图的遮挡区。传入裁剪后的 Surface 视口。该查询只适用于 `showMenu`，按钮菜单的锚点在布局中产生。参见 [Windows 消费端](../../checks/design/native/mingwX64/ReaderOverlay.kt)。

Win32 下 `WinView` 负责 `textField` 的 EDIT 和 UI Automation。宿主转交 WM_GETOBJECT 给 `WinView.accessibility`。自有 EDIT 可用 [nativeView](../native-views.md) 与[原生适配器](../../checks/design/native/mingwX64/Entry.kt)，用 `WinView.observeEditor` 设置名称，输入法组字期间不要重复转发按键。
