# 从自绘阅读器迁到设计层

在窗口外或窗口工厂里持有文档、选择、比例和字段。每次布局只读快照，回调按稳定 ID 核对当前窗口仍拥有该文档。

| 原写法 | 设计层写法 |
| --- | --- |
| `ListView` | 等高行用 [list](components/List.md)。自绘目录用 [scrollArea](components/ScrollArea.md) 和 [navigableCollection](components/NavigableCollection.md)。 |
| `TabStrip`、`TabStripStyle` | [documentTabs](components/DocumentTabs.md) 读取 `DocumentTabs` 快照。配置 `DocumentTabStyle` 和右侧 `reserved`。标题可重复，ID 不可重复。 |
| `SplitPane` | [splitView](components/SplitView.md) 先扣除固定宽度的分隔条，再按比例分配。水平轴并排，垂直轴上下排列。 |
| `MenuState` | 工具栏用 [menuButton](components/MenuButton.md)，右键和程序菜单用 `UiState.showMenu`。 |
| 长批注、F1 | 批注用 [anchoredPopup](components/AnchoredPopup.md)，居中的快捷键表用 [dialog](components/Dialog.md)。 |
| `Scene.button` 和手填颜色 | [button](components/Button.md)、[iconButton](components/IconButton.md) 和 `theme.palette`。保留自绘部分用 [custom](components/Custom.md)。 |

## 双文档和批注

[完整消费端](../../checks/design/src/commonMain/kotlin/preview/Reader.kt) 可直接离屏运行。窄窗上下分栏，拖动标签可排序。宿主通过 `Reader` 构造参数处理拖出请求。

```sh
./marki check --recipe checks/design/src/commonMain/kotlin/preview/Reader.kt --json
```

- 用 `LayoutObserver.placed` 取标签栏的实际矩形，传给同一快照的 `bounds`。用 `tabAt` 查标签，`close` 和 `overflow` 给出操作位置。仅 `draggable` 返回真的点可作系统拖动区。宿主先判断原生标题栏按钮。拖放按按下时的布局报告目标 ID 和释放点，宿主决定排序、开窗或忽略。
- 分栏的 `onPreview` 只更新画面，Esc 会传回按下前的偏好。用 `onCommit` 更新并保存。自绘宿主可用 `SplitLayout.bounds(area, ratio)` 取两侧矩形，也可在两栏里用 `custom` 和 `Size.Grow`。纯布局夹限不会改写偏好。
- 锚定浮层的坐标相对当前页面视口。跨工具栏展示批注时，让浮层所在的 `paintOverlay` 使用整个文档区作为页面。浮层独立滚动，点外面或 Esc 关闭，焦点在事件循环下一轮归还。一个区域同时只开一个浮层或对话框。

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
