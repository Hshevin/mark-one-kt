# 工作区、面板停靠和画布吸附

普通 `runWindow` 保持原有行为。使用 `Window.workspace` 或嵌入式 `Workspace` 后，**默认固定布局**，用户可以选择标签、编辑内容，分栏随窗口尺寸响应。只有显式传入 `docking = DockOptions()` 才允许用户改变结构。画布吸附独立使用。

工作区面板在构造时声明一次。文档随打开和关闭动态增删时，可在固定区域中使用[只读文档标签条](../README.md#动态文档标签)。宿主自行管理文档、原生标签和拆窗，工作区结构保持固定。

## 先试 MarkI Studio

在仓库根目录用 JDK 21 构建。系统依赖和交叉链接要求见[运行示例](../README.md#运行示例)。[Studio.kt](../sample/src/commonMain/kotlin/sample/workspace/Studio.kt) 声明工作区、工具条和属性，[Artwork.kt](../sample/src/commonMain/kotlin/sample/workspace/Artwork.kt) 只处理图层与对齐。原有 Notes 程序仍用原来的命令运行。

```sh
# macOS ARM64
./gradlew :sample:linkWorkspaceDebugExecutableMacosArm64
sample/build/bin/macosArm64/workspaceDebugExecutable/MarkIStudio.kexe

# Linux x64
./gradlew :sample:linkWorkspaceDebugExecutableLinuxX64
sample/build/bin/linuxX64/workspaceDebugExecutable/MarkIStudio.kexe
```

```powershell
# Windows x64
.\gradlew.bat :sample:linkWorkspaceDebugExecutableMingwX64
.\sample\build\bin\mingwX64\workspaceDebugExecutable\MarkIStudio.exe
```

给可执行文件追加 `--fixed` 可试固定布局。普通启动时，示例显式开启了自定义。可以按下面的顺序试用。

1. 拖动画布里的太阳，观察边缘、中心线、等间距和距离数字。左侧可以逐项开关，网格间距为 24 个文档单位。S 切换吸附，按住空格暂时释放，Esc 取消。方向键微调，Shift 加方向键每次移动 10 个单位。用画布上方的按钮或带缩放意图的滚轮调整比例。
2. 将「属性」拖到「图层」的标签栏，松手合并。拖标签到画布内部可变成浮窗，右下角可调整大小。标题左侧的点阵或标题栏空白处可拖动整组。拖到工作区外边缘在该侧停靠，拖到某一栏的边缘在栏内继续分割。
3. 将标签拖出**原生客户区**，松手创建独立系统窗口。用窗口内的面板标签拖回主窗或其他面板窗口。操作系统标题栏只负责移动系统窗口。也可从「…」选择独立窗口或回靠位置。
4. 改图层名，保存布局 A，切到 B 再切回 A。示例只在内存保留两套预设。名称、颜色、图层位置不跟着布局回滚。F3 切换深浅色。
5. 「−」折叠整个标签组，「×」关闭活动标签。F2 打开面板列表，可以找回已关闭的面板或恢复默认布局。编辑器有焦点时先用 Esc 结束编辑。独立窗口中用 F6、Tab、Shift+Tab、回车或空格操作控件。菜单支持上下键、Home、End、Tab、回车与 Esc。「排列与尺寸」也能移动标签、拆分标签组、调整分栏和浮窗。

## 两种接入方式

下例接收应用现有的 `WindowOptions`。在窗口工厂中声明一次即可，工作区本身实现了 `WindowContent`。保留 `TextField`、滚动状态、选择和文档对象的实例。

```kotlin
import io.github.hshevin.marki.*

fun openEditor(options: WindowOptions, allowDocking: Boolean = false) = runWindow(options) { host ->
    val name = TextField("properties.name", "图层名称", "太阳")
    val layout: WorkspaceBuilder.() -> Unit = {
        center(320.0, 240.0) { scene, box -> scene.label("画布", box, center = true) }
        panel("tools", "工具", Dock.left(168.0)) { scene, box ->
            scene.label("移动", box, center = true)
        }
        panel("layers", "图层", Dock.right(252.0)) { scene, box ->
            scene.label(name.text, box, center = true)
        }
        panel("colors", "色板", Dock.Tab("layers")) { scene, box ->
            scene.fill(box.outset(-16.0), scene.colors.strong)
        }
        panel("properties", "属性", Dock.bottom(180.0, "layers")) { scene, box ->
            checkNotNull(window).field(scene, name, Rect(12.0, 12.0, box.w - 24, 30.0))
        }
    }
    if (allowDocking) host.workspace("editor", docking = DockOptions(), build = layout)
    else host.workspace("editor", build = layout)
}
```

| 入口 | 用户可以做什么 |
| --- | --- |
| `host.workspace("editor", build = layout)` | 使用应用声明的固定布局，选择已有标签和操作内容。没有面板拖动、分隔条调整、折叠、关闭、F2 面板菜单、跨窗或预设恢复。宿主声明的浮动矩形也固定在原位 |
| `host.workspace("editor", docking = DockOptions(nativeWindows = false), build = layout)` | 在同一窗口内停靠、浮动、组合、拆分、调整、保存和恢复布局 |
| `host.workspace("editor", docking = DockOptions(), build = layout)` | 另外允许在支持的系统宿主上创建独立窗口 |
| `Workspace("editor", invalidate = ::redraw, build = layout)` | 嵌入自管的 Surface 或 Controls，默认同样固定。传入 `docking = DockOptions()` 可开启单窗自定义。使用宿主自己的字段登记，不要在嵌入模式中调用上例的 `checkNotNull(window)` |

- `panel` 的 ID 是持久化身份，标题可以翻译或改名。ID 在同一工作区内唯一、非空白，最多 256 个 UTF-16 代码单元。最多声明 256 个面板。每个窗口中的内容控件 ID 也应唯一，建议加上面板前缀。框架保留 `<工作区 ID>/dock/` 前缀。
- `Dock.left/right/top/bottom` 从相应边缘量取首选宽度或高度。省略第二个参数会包住原有布局，提供较早声明的面板 ID 只分割它所在的区域。`Dock.Tab("layers")` 加到它的标签组，默认选择组内最先声明的标签。`Dock.Floating(Rect(...))` 相对工作区左上角定位。`visible = false` 初始关闭。
- `minWidth`、`minHeight` 是整块面板的最小尺寸，包含标签栏。组内取各面板最小值的上限。空间不足时沿用 `SplitPane` 的比例压缩，窗口放大后恢复首选值。浮窗显示位置限制在当前可用区域。
- `WorkspaceStyle(header = 32.0, accent = ...)` 控制外观。默认使用 `Scene.colors`，不需要额外主题依赖。`DockOptions(dragThreshold = 4.0, edge = 24.0, grip = 8.0)` 控制拖动启动距离、边缘热区和分隔条命中宽度。均使用逻辑单位。
- 面板绘制收到原有 `Scene` 和从零开始的局部 `Rect`，内容会被裁剪。接收者 `PanelContext.window` 指向**当前宿主**。同窗重排复用编辑器。跨窗时先确认旧编辑器的文本，再在目标重新登记同一个字段后请求焦点。目标已经换焦、换布局或撤掉字段时放弃请求。跨原生窗口不迁移输入法组字、系统选区和原生撤销栈。
- `center`、`panel` 接受可选的 `input = mySurfaceContent`。滚轮、未被控件接住的按压、中键手势和拖动使用面板内容坐标。拖动保留按下时的原点。面板隐藏或换窗会取消旧捕获。菜单和没有输入接收方的上层面板都会挡住下层。按键交给当前活动的内容，框架先处理编辑器、控件导航和菜单。
- `input.context(at, hit)` 也使用面板内容坐标。标题栏和布局手柄不会触发内容菜单，面板空白处的 `hit` 为 `null`。命中控件时传回原始 `Hit`，其 `at` 矩形仍以所属视图为准。
- 正在编辑字段的 Enter 和 Esc 优先交给登记该字段的面板 `input.fieldKey(field, event)`。按对象身份判断字段归属，程序主动聚焦时也无需先单击面板。[查找示例](design/recipes.md#查找与重复全选)展示了保留编辑焦点的用法。
- 面板内的 `MenuState.paint` 会调用 `scene.modal()`。自绘模态内容也可在绘制控件前调用它。同窗其他面板照常绘制，暂停响应指针、滚轮、键盘和读屏操作。请把处理菜单按键的对象传给该面板的 `input`，让 Esc 可以关闭菜单。若多个面板同时声明模态内容，最后声明的模态层接管输入。关闭时调用 `invalidate()`，下一次布局恢复普通输入。
- 点击和拖动回调可以调用 `PanelContext.invalidate()` 或 `workspace.invalidate()` 刷新关联窗口。不要跨帧持有 Scene。绘制也可能用于输入前的布局复核，避免在绘制中写入文件、编辑模型或启动任务。
- 如果应用自绘工具条，用 `object : WindowContent by workspace` 复用事件和关闭流程，覆盖 `paint` 并在最后调用 `workspace.paint(scene, area)`。覆盖按键或滚轮时先处理工作区的菜单。在自管 Surface 下把输入和失焦交给工作区，移除前取消指针、结束编辑并调用 `workspace.closed()`。单独使用 Controls 时还要由宿主负责 Esc、丢失捕获和重绘。

## 可选主题适配

在已有的[设计系统](design/README.md)中，导入 `io.github.hshevin.marki.integration.workspaceStyle` 即可将 `Theme` 转为 `WorkspaceStyle`。标签栏高度取自 `sizes.control`，限制在 22–96 个逻辑单位内。无参数调用会使用该主题的强调色。窗口需要跟随系统切换深浅色时，可传 `accent = null`，让每一帧使用当前 `Scene.colors.strong`。

下面是一个独立的 Kotlin 文件。搜索框保留原生编辑和滚动功能，右侧面板的位置固定。若应用要开放布局调整，在 `window.workspace` 中另外传入 `docking = DockOptions()`。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.integration.workspaceStyle

fun openSearch() {
    val design = DesignSystem()
    runWindow(design.options("org.example.search", "查找")) { window ->
        val query = TextField("search.query", "关键词")
        val page = UiState(window, "search")
        val style = design.theme(false).workspaceStyle(accent = null)
        window.workspace("files", style = style) {
            center(input = page) { scene, box ->
                page.paint(scene, box, design.theme(window.dark)) {
                    column("search.body", padding = Space.MD) {
                        searchField(query)
                        text("search.summary", query.text.ifEmpty { "全部文件" })
                    }
                }
            }
            panel("help", "帮助", Dock.right(220.0)) { scene, box ->
                scene.label("输入关键词查找文件", box, center = true)
            }
        }
    }
}
```

中心区域始终属于主窗。若把设计组件放在可拆出的面板中，使用 `PanelContext.window` 获取实际宿主。换窗时清理旧 `UiState`，用新的宿主创建区域状态，继续使用原来的 `TextField` 和业务数据。需要转发按键或滚轮时，让 `input` 指向当前区域状态。可参考[跨窗编辑测试](../src/macosArm64Test/kotlin/io/github/hshevin/marki/integration/MacWorkspaceThemeTest.kt)。

## 保存、恢复和预设

`workspace.save()` 产生带版本号的字符串，`workspace.restore(value)` 返回是否恢复成功。只保存树、分栏首选尺寸、标签次序和选择、折叠和关闭状态、浮动及原生窗口的位置与大小。应用持有文档、控件内容、历史记录和文件读写策略。框架不会自动访问磁盘，也不会在启动时自动应用上次布局。

- 用 `savePreset("绘图")`、`restorePreset("绘图")` 管理多套布局。名称非空白，按工作区 ID 隔离。默认的 `MemoryWorkspaceStore` 跟随实例。也可在窗口之间共享一个存储对象。
- 宿主实现 `WorkspaceStore.read(workspace, preset): String?` 和 `write(workspace, preset, layout)` 可接入已有的偏好设置。读取不到时返回 null。调用发生在界面线程，建议用内存缓存接收更新，耗时的持久化由宿主调度。
- 下面的函数与上例位于同一个 Kotlin 文件。首次打开时用 `post` 等待原生窗口就绪，关闭前记录当前各窗的客户区。若应用会询问是否保存文档，应在用户同意关闭后写入布局。系统会话结束的询问仍可能被撤销。

```kotlin
fun openSavedEditor(options: WindowOptions, settings: WorkspaceStore, layout: WorkspaceBuilder.() -> Unit) =
    runWindow(options) { host ->
        val desk = host.workspace("editor", docking = DockOptions(), store = settings, build = layout)
        host.post { desk.restorePreset("last") }
        object : WindowContent by desk {
            override fun mayClose(reason: CloseReason): Boolean {
                desk.savePreset("last")
                return true
            }
        }
    }
```

- 未知版本、截断、重复 ID、无效树或非法尺寸均整份拒绝。丢弃应用已移除的面板，新增面板按声明补入。原来关闭的面板仍然关闭。旧标签目标找不到时，面板回到右侧。用 `reset()` 回到当前版本的默认布局。它不删除已保存的预设。
- 屏幕变小或副屏移除后，显示时会将窗口约束在可用工作区。仅支持单窗的可定制宿主会把原来的独立窗口子树停靠到右边。原生窗口创建失败会撤销本次布局更改。固定模式拒绝 `restore` 和 `restorePreset`，`savePreset` 不写存储。
- 可以用 `panelIds`、`isOpen`、`isSelected`、`isCollapsed`、`isFloating`、`isDetached` 更新应用菜单。可定制模式下，`show(id)` 选择或按初始位置重开面板，`close(id)` 关闭单个面板，`collapse(id)` 折叠整组，`dock(id, Dock.Tab("layers"))` 等操作移动单个面板。先用 `canDetach` 判断原生能力，再调用 `detach(id)`。关闭一个独立窗口会关闭其中所有面板，主窗口仍运行。

## 独立使用智能吸附

无需先创建工作区。在窗口、面板或自绘组件中，每帧使用已提交的矩形注册 `Scene.snapDrag`。预览时只改变绘制位置，保留原控件的 ID、作用域和命中区域。按下、取消或原目标消失都不会提交一次编辑。松手时位置确实改变才会调用一次 `commit`。宿主可在此处记录撤销，并让画布失效。

```kotlin
class Shape(private val redraw: () -> Unit) {
    var box = Rect(48.0, 48.0, 96.0, 64.0)
    var bypass = false
    private var preview: SnapResult? = null
    private val options = SnapOptions(grid = SnapGrid(24.0))

    fun paint(scene: Scene, zoom: Double, others: List<SnapTarget>) {
        val view = SnapTransform(zoom, Pt(12.0, 12.0))
        scene.snapDrag("sun", box, others, view, options, name = "太阳",
            bypass = { bypass },
            preview = { preview = it },
            commit = { next ->
                box = next
                redraw()
            })
        scene.fill(view.screen(preview?.bounds ?: box), scene.colors.strong)
        preview?.let { scene.snapGuides(it, view) }
    }
}
```

`Scene.snapDrag` 在手势开始时取得变换、选项和参照物。若目标或缩放会在拖动中改变，直接持有一个 `SnapSession`，每次传入当前参照物和**未吸附**的提议矩形。拖动结束或取消时调用 `reset()` 或丢弃会话。每个手势单独持有实例。

```kotlin
fun align(session: SnapSession, proposal: Rect, zoom: Double, bypass: Boolean): SnapResult {
    val refs = listOf(
        SnapTarget("page", Rect(0.0, 0.0, 800.0, 600.0), priority = 1, measure = false),
        SnapTarget("left", Rect(40.0, 80.0, 90.0, 90.0)),
        SnapTarget("right", Rect(340.0, 80.0, 90.0, 90.0)),
    )
    return session.solve(proposal, refs, zoom, movingId = "sun", bypass = bypass)
}
```

- 所有矩形、网格间距、网格原点和返回值都用文档坐标。目标 ID 应稳定且唯一。会自动排除 `movingId`。可把选区的外接框当作一个移动对象，对所有选中元素应用同一位移。
- `zoom` 是每个文档单位对应的屏幕逻辑单位数。系统已经把 MarkI 的指针和绘制坐标转为逻辑单位，不需要再乘 `Scene.density`。若应用用物理像素，`SnapTransform.fromPixels(pixelsPerUnit, density, originPixels)` 会同时换算比例与原点。
- 横纵轴分别选择目标。默认进入距离为 6，离开距离为 10，均为逻辑单位。已经吸住的特征在离开阈值内优先保留。新候选先筛出进入范围内与最近项相差至多 `tie`（默认 1）的项，再按较大 `priority`、边缘、中心、等距、网格、距离和稳定 ID 排序。换掉或移除目标时会重新计算。
- `edges` 对齐任意两条同方向边，`centers` 对齐中心，`grid` 约束左上角。默认没有网格。等距会在同行或同列的两个相邻物体间居中，也可向外延续两个物体已有的间距。`measure = false` 的目标只参与对齐。
- `SnapResult.x`、`y` 记录各轴修正，`guides`、`distances` 给出线段和距离。建议在画布裁剪范围内最后绘制 `scene.snapGuides(result, view)`，可自定义 `color` 和 `format`。线与标注不登记命中。用 `distances = false` 单独关闭距离数字，`enabled = false` 关闭全部吸附。`bypass = true` 会临时清除两轴吸附，下一次移动重新判断。

## 原生窗口与验证

| 系统 | 支持范围 |
| --- | --- |
| macOS ARM64 | AppKit 的独立 NSWindow，共用应用事件循环。面板位于文档上层，切换到其他应用时隐藏。按屏幕可用区域放置，使用点坐标 |
| Linux x64，GTK 3 / X11 | 独立 GTK 顶层窗口，支持跨窗拖动，使用 GDK 逻辑坐标。窗口管理器可以约束或取整最终位置 |
| Linux x64，GTK 3 / Wayland | 仍可请求独立窗口。位置由合成器决定，无法用全局坐标判定另一窗口的落点。使用面板选项中的停靠、合并或主窗口内浮动命令返回 |
| Windows x64 | 独立 Win32 窗口。按各窗口和目标显示器的 DPI 换算客户区与桌面坐标，适配负坐标显示器 |
| 仅有 Surface / Controls 的宿主 | 在当前区域内停靠与浮动，不创建系统窗口 |

在对应系统运行 `:macosArm64Test`、`:linuxX64Test` 或 `:mingwX64Test`。通用测试覆盖树变更、快照、拖动与取消、键盘和无障碍操作、模拟不同 DPI 的显示器及多窗口生命周期。AppKit 测试还会向独立窗口发送鼠标事件并检查原生编辑器。Linux 上构建 Studio 后可以在私有 Xvfb 中额外运行以下脚本。依赖同[原示例的 Linux 检查](../README.md#linux-x64)，装有 Openbox 时可加测带装饰的窗口。

```sh
sample/check-workspace-linux.sh
GDK_SCALE=2 sample/check-workspace-linux.sh
MARKI_TEST_OPENBOX=1 GDK_SCALE=2 sample/check-workspace-linux.sh
sample/check-workspace-access-linux.sh
GDK_SCALE=2 sample/check-workspace-access-linux.sh

# 装有 Weston 和 X11 后端时，再运行 GTK 原生 Wayland 客户端
MARKI_TEST_WESTON=1 sample/check-workspace-access-linux.sh
MARKI_TEST_WESTON=1 GDK_SCALE=2 sample/check-workspace-access-linux.sh
```

[鼠标和键盘检查](../sample/check-workspace-linux.sh) 验证拆窗、回靠、焦点、预设位置与固定模式。Openbox 模式另测两个窗口重叠时的标签合并。[AT-SPI 检查](../sample/check-workspace-access-linux.sh) 使用[独立进程](../sample/tests/workspace-atspi.c) 操作实际的分隔条、菜单、字段和面板。在 X11 下，客户端还会读取固定工作区中的图形坐标，核对吸附预览、Esc 取消、提交与空格绕过。

`MARKI_TEST_WESTON=1` 在私有 Xvfb 内运行 Weston，不使用 Xwayland。被测应用通过 Wayland 连接合成器。此项验证拆窗、菜单回靠、跨窗编辑、固定布局和退出，不依赖跨窗指针坐标。

模拟环境无法覆盖所有系统策略。实机验收可把独立窗口移到另一缩放比的屏幕，在两边各拖一次，保存预设并移除副屏，再检查标题栏是否可见、能否回靠、Esc 是否取消，以及关闭主窗后是否还有子窗。
