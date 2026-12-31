# MarkI

MarkI 是一个 Kotlin/Native 桌面 UI 框架。用同一份 Kotlin 代码描述窗口内容、输入和交互，运行在 macOS ARM64、Windows x64 和 Linux x64。可以创建独立窗口，也可以在宿主窗口中嵌入 `Surface`。应用保留业务状态、文件读写和保存策略。

在 MarkI 布局中嵌入已有的 AppKit、Win32 或 GTK 3 控件时，使用 [NativeViewHost](docs/native-views.md)。示例可通过 `./marki preview NativeView` 运行。

- [界面语言](docs/localization.md) 支持开放的语言标签、系统匹配、九种内置译文、应用注册和运行时切换。
- [可选设计系统](docs/design/README.md) 提供主题、声明式布局、组件与 [MarkI Gallery](gallery)。可从 [Agent 入口](AGENTS.md) 或 [公开 API 示例](checks/design) 开始，用 `./marki preview SettingsPanel` 预览，`./marki check` 检查。自绘用 `Scene.item` 登记操作，用 `theme.palette` 提供场景配色。
- [表格与树](docs/design/data.md) 共用可编辑的数据模型，支持排序、筛选、键盘导航和按可见行列绘制。用 `./marki preview Table --row 100000` 或 `./marki preview Tree` 试用。
- [局部更新](docs/design/regions.md) 说明可观察状态、区域复用和保留画面的条件。用 `./marki preview Region` 操作同一页里的两组按钮。普通滚动页面会[筛选可见内容](docs/design/paint-viewport.md)，布局会[复用文字测量结果](docs/design/text-measurement.md)。
- [宿主重画](docs/surface-damage.md)、[显示时钟](docs/frame-clock.md)和 [Windows 渲染后端](docs/windows-renderer.md) 说明原生窗口如何提交画面，以及裁剪、遮挡和软件回退的限制。可用[独立消费端](checks/ui-performance)对照实际绘制次数和画面。
- [图像、路径和离屏绘制](docs/drawing.md) 介绍 PNG、JPEG、原生像素、路径裁剪、仿射变换和局部重绘。[MarkI Lens](checks/drawing) 从窗口和导出命令复用同一段绘制代码。
- [无边框工具窗](docs/tool-windows.md) 可借用已有的 NSPanel、HWND 或 GTK 顶层窗口处理边缘缩放和可逆鼠标穿透。独立宿主可按需使用[颜色选择器](docs/design/color-picker.md)和[剪贴板](docs/clipboard.md)。
- [系统打印](docs/printing.md) 支持按纸张和可打印区域分页、选择页码、取消以及错误反馈。
- [MarkI Notes](sample/src/commonMain/kotlin/sample/Notes.kt) 演示列表、菜单、输入、滚动、拖动和关闭确认。便笺仅保存在内存中。文件选择和文件夹选择仅显示路径。
- [MarkI Studio](docs/workspace.md) 演示可选的面板停靠、独立窗口、布局预设和画布智能吸附。工作区默认固定，应用传入 `DockOptions()` 才允许用户调整布局。
- [等高线图块](docs/tiles.md) 演示按视口生成图像、后台交付、缩放预览与过期结果回收。它仅使用通用绘图接口。
- [可选 PDFium 模块](pdfium/README.md)可独立打开 PDF，或借用宿主已有的页面绘制图块。应用按需引入，Core 和普通窗口不加载 PDFium。
- [PDF 批注页查询](docs/pdf-annotations.md)按偏移读取不可变快照的页树，找出仍需核查的页面。独立 C 头文件可供已有阅读器使用，无需引入 PDFium 模块。
- [PDF 图片成本估算](docs/pdf-image-cost.md)借用宿主已加载的 PDFium 页面，按原始图像尺寸估算缓存成本，支持嵌套 Form。
- [可选 WebView 模块](webview/README.md)用系统引擎显示静态 HTML 或明确允许的 HTTPS 页面。运行 `./marki docs WebView` 查询签名，示例使用独立构建。
- [独立接入检查](checks/consumer) 是另一个 Gradle 构建。只通过公开 API 打开窗口、测量文字、绘制分栏并定时关窗。
- [三端验证与性能回归](docs/validation.md) 可对照指定提交，检查公开接口、旧应用、窗口交互、首帧、滚动、图块复用和内存。实机、虚拟机和 Wine 分开记录。
- [协作与升级](CONTRIBUTING.md) 说明如何固定依赖、联调和回退。项目保留[原始许可](LICENSE)及[上游声明](LICENSE-XNotes)，当前为私有开发版本。

## 在另一个应用里使用

使用 JDK 21、Gradle 8.13 和 Kotlin Multiplatform 2.2.21。先让应用把 MarkI 固定到已验证的 Git 提交。假设它位于应用目录下的 `vendor/mark-one-kt`，在应用的 `settings.gradle.kts` 中加入

```kotlin
includeBuild("vendor/mark-one-kt")
```

在应用的 `build.gradle.kts` 中给已有的 Kotlin Multiplatform 目标添加依赖

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT")
        }
    }
}
```

Gradle 会用本地组合构建替换该坐标。实际版本由固定的源码提交决定。示例见[项目设置](checks/consumer/settings.gradle.kts)和[消费端构建](checks/consumer/build.gradle.kts)。在 Kotlin 源码中使用 `import io.github.hshevin.marki.*`，`Pt`、`Rect`、`Rgba` 也在同一个包。首次接入的应用无需 Rhenium 工作树、Android SDK、PDFium、Compose 或 Rust。

## 运行示例

以下命令都在 MarkI 仓库根目录执行，用 JDK 21 和仓库的 Gradle Wrapper。只构建示例无需 Android SDK、PDFium、识别模型、Rust 或 Compose。第一次构建需下载 Kotlin/Native 工具链。程序运行使用系统字体，不附字体文件。按 F1 选择「输入与列表」，可拖动左右分隔条、选择目录、横向滚动等宽刻度、试用一万行虚拟列表及只读和保密输入。请勿输入真实密码。

### macOS ARM64

安装 Xcode 和命令行工具。生成的应用使用本地临时签名。

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
./gradlew :checkMarkIBoundary :macosArm64Test :sample:bundleMac
open "sample/build/MarkI Notes.app"
```

### Windows x64

在 Windows 10 或更新系统上用 PowerShell 执行。窗口使用 Win32、Direct2D 和 DirectWrite，界面使用 Segoe UI。

已经有 Direct2D 渲染循环的宿主可用 [withWinCanvas 借用目标](docs/drawing.md#借用-windows-宿主的原生画布)，沿用原有的绘制会话、DPI、变换与裁剪。

```powershell
.\gradlew.bat :checkMarkIBoundary :mingwX64Test :sample:linkReleaseExecutableMingwX64
.\sample\build\bin\mingwX64\releaseExecutable\MarkISample.exe
```

### Linux x64

Debian 与 Ubuntu 需要 `pkg-config` 和 `libgtk-3-dev`。系统要有能显示中文的字体。自动操作另需 `xvfb`、`xauth`、`xdotool` 和 `xclip`。

```sh
./gradlew :checkMarkIBoundary :linuxX64Test :sample:linkDebugExecutableLinuxX64
sample/check-linux.sh
GDK_SCALE=2 sample/check-linux.sh
sample/build/bin/linuxX64/debugExecutable/MarkISample.kexe
```

[窗口测试](sample/check-linux.sh) 每次启动专用的 Xvfb，使用其中的剪贴板。检查滚动选中、输入和换焦、中文粘贴、深浅切换、取消关闭后继续编辑和拖动取消。还会连续发送 Ctrl+N、Tab 和字母，确认输入落在新便笺，原来的标题不变。单行与多行输入框都用 GTK 自带的 Unicode 输入，按回车确认「拼」，按 Esc 取消「取」，再检查焦点和最终文字。

用 [AT-SPI 客户端](src/linuxX64Test/atspi.c) 从另一个进程检查控件时，另需 C 编译器、`libatspi2.0-dev`、`at-spi2-core` 和 `dbus-x11`。下面的脚本会先检查原生 GTK 控件，再通过私有 D-Bus 和 Xvfb 操作实际示例。检查项目包括选中和滚动、按坐标命中、弹出菜单、原生输入换焦、只读与密码保护、横向滚动条与分栏的方向和数值。

客户端还会分别打开文件和目录选择框。脚本在临时主目录中创建 `-历史 [v1].txt`，快速按下并松开 Ctrl+L，粘贴完整路径后按回车。两种选择框都要返回准确路径，再次打开并取消时保留原值。运行时启用 `G_DEBUG=fatal-criticals`，GTK 断言失败会中止测试。

```sh
sample/check-access-linux.sh
GDK_SCALE=2 sample/check-access-linux.sh
```

在 Wayland 桌面用 `GTK_THEME=Adwaita` 和 `GTK_THEME=Adwaita:dark` 分别启动示例，保留「跟随系统」。新建便笺并输入几行，按 Ctrl+W，确认对话框后面的文字仍在、配色没有反转。按 Esc 取消后应能接着编辑。切换到另一个窗口，再回到示例，重复检查。

在 Apple Silicon 上交叉编译可用 `:sample:linkReleaseExecutableMingwX64` 和 `:sample:linkReleaseExecutableLinuxX64`。Linux 目标须传 `-PlinuxSysroot=/绝对路径`，使用目标发行版的 x86_64 sysroot，包含 GTK 3、ATK、Pango、Cairo、GLib、对应开发头文件及链接库。目录下应有 `usr/include`、`usr/lib/x86_64-linux-gnu` 和 GLib 的 `glib-2.0/include`。交叉链接不能代替目标系统上的运行检查。

## 写一个窗口

运行时的声明异常、原生回调与显式重试见[绘制失败与恢复](docs/frame-recovery.md)。

在主线程调用 `runWindow(options) { window -> ... }`，返回一个 `WindowContent`。它会运行到窗口关闭。[示例](sample/src/commonMain/kotlin/sample/Notes.kt) 用 `DesignSystem().options(...)` 选择主题。只依赖 Core 时，`WindowOptions` 默认跟随深浅色，也可用 `SceneStyle(surface, text, accent)` 指定配色。下例可以直接替换示例的 `main`，复用它的窗口配置。

```kotlin
fun main() = runWindow(sample) { window ->
    object : WindowContent {
        val title = TextField("title", "标题")

        override fun paint(scene: Scene, bounds: Rect) {
            scene.fill(bounds, scene.colors.surface)
            window.field(scene, title, Rect(24.0, 24.0, bounds.w - 48, 32.0))
            val area = Rect(24.0, 72.0, 112.0, 32.0)
            val enabled = title.text.isNotEmpty()
            scene.label("复制标题", area, color = if (enabled) scene.colors.text else scene.colors.disabled)
            scene.item("copy", area, "复制标题", enabled = enabled, role = Role.BUTTON) {
                window.copy(title.text)
            }
        }
    }
}
```

- [Scene](src/commonMain/kotlin/io/github/hshevin/marki/Scene.kt) 只在当前绘制回调中有效。坐标从左上角开始，使用逻辑单位。`inside` 同时变换画面与命中区域，并在退出时恢复裁剪。状态改变后用 `window.invalidate()` 请求重绘。如果点击或 Tab 键先于新画面到达，框架会先调用 `paint` 重新确定控件和输入框的位置。这一次只计算布局。把保存、请求和编辑等操作放在事件回调里。
- [Controls](src/commonMain/kotlin/io/github/hshevin/marki/Controls.kt) 每帧重建命中列表。同一窗口中，控件标识要稳定且唯一。按钮在相同控件上按下并松开才执行。拖动以按下时的局部坐标为准，`finish` 提交，`cancel` 回滚预览。替换内容前调用 `window.cancelPointer()`。自行管理 `Controls` 的面板在移除时调用 `clear()`，让拖动取消并清掉旧的命中区域。破坏性操作还要由应用核对操作对象。在嵌入视图里，`surface.pressedId` 标识按住的控件，选区变化时可以用它取消特定按压。
- 自绘控件的外观由宿主绘制。用 `selected` 声明选中状态。用 `name` 给符号按钮起可读的名字，`hint` 提供悬停提示。提示延时半秒出现，不参与命中。独立窗口中按 F6 可切到控件导航，Tab 和 Shift+Tab 按声明顺序切换可用控件，滚动区自动露出目标，空格或回车执行，Esc 或 F6 退出。用上下方向键、Home、End 或翻页键操作普通列表时，焦点导航结束，后续回车交给列表。嵌入视图保留应用自己的快捷键。
- [独立滚动区和集合导航](docs/design/collection-navigation.md) 可在一页固定标题、分别滚动目录和正文。`navigableCollection` 让焦点随方向键和翻页键移动，支持多列、变高行与按需声明，回车仍执行当前项。
- [TextField 和 Window](src/commonMain/kotlin/io/github/hshevin/marki/Window.kt) 按对象身份复用编辑器。把字段存在内容对象中，避免每次重绘重新创建。普通 Tab 和 Shift+Tab 按声明顺序切换字段。设计层会把目标滚入视口，直接调用 `surface.focus(field)` 也一样。新增字段后先请求更新，再聚焦，框架会按新布局定位。多行编辑用 ⌘Enter 或 Ctrl+Enter 结束。组字时由系统处理按键。切换内容前调用 `finishText()`。Mac 的单行编辑器会横向滚动以显示光标。每次编辑都有独立的撤销记录，换焦时结束。`window.field` 和 `surface.field` 使用同一套 `FieldStyle`。`FieldStyle.selectAll` 只在进入编辑时生效，移动和换色保留原选区。`readOnly` 可选取并复制文字。`password` 仅支持单行，离开原生编辑器后只绘制掩码。
- 编辑中的「完成」操作可用 `scene.submitItem("done", box, "完成", field)` 登记，文字和背景另画。它与当前这次编辑绑定，读取系统仍未通知的最后文字，先调用 `onChange`（值改变时）和 `onEnd`，再调用字段的 `onSubmit`。支持多行。重开同一个字段时，旧按钮或读屏请求不能提交新会话。仅在焦点期间存在的临时编辑器可在首次布局前调用 `surface.focus(field, box, style)`。
- 点击编辑器旁的普通按钮时，先验证按下和松开，再结束编辑。若提交文本导致重新布局，框架只跟随当前可见、身份仍唯一的同一操作。保留稳定的 ID、作用域、`subject` 和角色。无法同步验证、目标更换或移到另一模态层时取消这次操作。不要用易变的行号作操作 ID。
- 需要[重复查找](docs/design/recipes.md#查找与重复全选)时，调用 `window.focus(field, selectAll = true)` 或 `surface.focus(field, selectAll = true)`，已打开的编辑器会再次全选。自管的 `SurfacePeer` 可实现 `selectAllText()`。在 `WindowContent` 或 `SurfaceContent` 中覆盖 `fieldKey(field, event)` 可先处理当前字段的 `enter` 和 `escape`。返回 `true` 时由应用决定是否结束编辑。默认返回 `false`，沿用原来的提交、换行和取消行为。
- [Key](src/commonMain/kotlin/io/github/hshevin/marki/Window.kt) 的 `command` 表示主快捷键修饰键，在 Mac 对应 ⌘，在 Windows 和 Linux 对应 Ctrl。`control` 始终报告真实的 Ctrl 状态。空格键名为 `space`，等号键与小键盘加号均用 `+`。需要按住一个键的操作，在 `keyUp` 时结束，窗口失焦时也要在 `blur` 里清除状态。组字以外，按住按钮时按 Esc 会先取消这次按压，保留编辑焦点。
- 空白处的 `press` 会收到点击次数、Shift 和中键信息。中键拖动从控件上开始时也交给内容。`wheel` 的 `zoom` 标明缩放意图，`dx`、`dy` 已换算为逻辑单位。独立窗口的离散滚轮每格 36，连续滚动不会再乘一次步长。
- 关闭时先结束编辑、取消手势，再调用 `mayClose`。应用可用 `window.confirm` 询问。返回 `false` 时保留窗口。Windows 注销查询可能被撤销，收到 `SESSION_END` 时应用应直接答复。实际销毁后 `closed()` 只调用一次。

## 绘制、文本测量与分栏

[原生另存为](docs/save-file.md) 通过 `window.chooseSaveFile(options) { path -> … }` 选择导出位置和文件类型，确认覆盖后只返回路径。

按钮或菜单中使用回调版 `chooseDirectory` 与 `chooseFile`。窗口先返回当前按键、指针或读屏请求，再打开系统面板，避免让读屏客户端卡在模态对话框中。操作排队成功时返回 `true`，已有面板请求或窗口已关闭时返回 `false`。用户取消会回调 `null`，关闭窗口会丢弃尚未送达的结果。收到结果时还要核对最初的操作对象。

```kotlin
window.chooseDirectory("打开目录") { path ->
    if (path != null) {
        selectedPath = path
        window.invalidate()
    }
}
```

也保留同步的 `window.chooseDirectory(title)` 和 `window.chooseFile(title)`，只在系统事件和读屏回调之外使用。

`scene.curve` 绘制三次贝塞尔曲线，`segment` 绘制直线。`labelWidth` 与 `fixedWidth` 分别测量普通文字和等宽文字的首行宽度。传入与 `label` 或 `fixed` 一致的字号和粗体选项，返回值使用逻辑单位。原生窗口在实际绘制和重绘前的输入布局中都可以测量。自定义 `Canvas` 若未实现测量会返回 `null`。混合中文和英文时请测量实际字符串，系统可能为部分字符换用其他字体。

[SplitPane](src/commonMain/kotlin/io/github/hshevin/marki/SplitPane.kt) 每帧计算两块区域。应用保存期望尺寸，调用 `handle` 登记分隔条并接收新尺寸。`Axis.HORIZONTAL` 表示沿水平方向调整左右两栏。上下两栏用 `Axis.VERTICAL`。先画内容，再登记分隔条，使拖动区域优先接收指针事件。

`runWindow`、`MacView` 和 `GtkView` 自动为可调整的分隔条显示系统光标。左右两栏显示左右双箭头，上下两栏显示上下双箭头。拖动中保留原方向。松开或取消后按当前位置重新命中。没有调整空间、受到裁剪或被弹层遮住的分隔条不请求光标。

自管指针的宿主在分发事件和重新布局后查询 `controls.resizeCursor(at)` 或 `surface.resizeCursor(at)`，传入本地逻辑坐标。`winView.resizeCursor(at)` 接收宿主客户区的逻辑坐标，宿主负责 [`WM_SETCURSOR`](https://learn.microsoft.com/en-us/windows/win32/menurc/wm-setcursor) 和捕获中的指针移动。返回的 `Axis` 表示移动方向，`null` 时恢复宿主自己的光标。不要替换原生文本框或非客户区的光标。

```kotlin
// sidebar 与 pan 放在 WindowContent 中，跨帧复用。
private var sidebar = 216.0
private val pan = ScrollState()

override fun paint(scene: Scene, bounds: Rect) {
    val panes = SplitPane(bounds, Axis.HORIZONTAL, sidebar, minFirst = 150.0, minSecond = 240.0)
    scene.label("导航", panes.first, center = true)
    val row = "0123456789  ".repeat(20)
    scene.inside(panes.second) {
        val width = scene.fixedWidth(row) ?: 0.0
        pan.layout(width, panes.second.w)
        scene.fixed(row, Rect(-pan.offset, 0.0, width + 1, 24.0))
        pan.bar(scene, "row-scroll", "横向滚动", Rect(0.0, 28.0, panes.second.w, 12.0),
            Axis.HORIZONTAL, window::invalidate)
    }
    panes.handle(scene, "split", "调整侧栏宽度") { sidebar = it; window.invalidate() }
}
```

`preferred` 是第一栏的期望宽度或高度。窗口太小时，两栏按各自最小尺寸的比例分配，恢复空间后再采用期望尺寸。需要保存比例时，在传入及回调处分别乘除可用长度。按 Esc 或丢失捕获会恢复拖动开始前的期望值。每个方向各用一个 `ScrollState`，通过 `scroll(dx)` 或 `scroll(dy)` 传递相应的滚轮位移。

## 系统打开和拖入本地文件

独立窗口通过 [FileWindowContent](src/commonMain/kotlin/io/github/hshevin/marki/Window.kt) 显式启用。原有 `WindowContent` 不登记文件拖入，`WindowOptions` 和嵌入式视图保持原样。

```kotlin
class Files : FileWindowContent {
    private var files = emptyList<String>()

    override fun openFiles(paths: List<String>): Boolean {
        files = paths
        return true
    }

    override fun paint(scene: Scene, bounds: Rect) {
        scene.label(files.firstOrNull() ?: "拖入文件", bounds, center = true)
    }
}

fun openFilesWindow(options: WindowOptions) = runWindow(options) { Files() }
```

- 每批在 UI 线程按来源顺序交给应用。收到的是本地绝对路径，文件名中的空格和非 ASCII 字符会保留。网页链接、远程主机和纯文本拖入不作为文件。框架不打开文件，不检查类型、可读性或目录。应用按需筛选，接收后返回 `true`，拒绝整批时返回 `false`。返回 `true` 会请求重绘。昂贵的读取应交给后台队列。
- macOS 应用在自己的 `Info.plist` 中声明 `CFBundleDocumentTypes`、`CFBundleTypeRole` 和 `LSItemContentTypes`。Finder 首次启动时可能先交付路径再绘制窗口。保留应用自己的文档状态。已运行时同一入口也接收系统打开事件。Finder 拖入只使用文件 URL 和复制操作。
- Windows 通过 `WM_DROPFILES` 接收本地驱动器路径，GTK 3 通过 `text/uri-list` 接收本地文件 URI。命令行启动参数仍由应用处理。嵌入已有窗口时，继续使用宿主原生的打开和拖放入口。

## 动态文档标签

需要管理多窗口、跨窗迁移或保存否决时，使用 [DocumentWindows 与三端原生入口](docs/document-windows.md)。应用可以沿用自己的事件循环和绘制会话。

用 [TabStrip](src/commonMain/kotlin/io/github/hshevin/marki/TabStrip.kt) 计算一帧的只读几何。传入标签条可用的 `Rect`、按宿主顺序排列的 `List<TabItem>` 和当前文档 ID。每次增删、改名、换序、切换或调整尺寸后重新计算。ID 须非空白且唯一，标题可以相同。无需创建 `Workspace` 或启用停靠。

```kotlin
val style = TabStripStyle(minPitch = 80.0, maxPitch = 180.0, compactMaxPitch = 260.0, gap = 3.0)
val strip = TabStrip(bar, tabs, selectedId, style, forceCompact = narrow)
if (scene.describing) scene.describe(ControlInfo("tabs", bar, "文档", Role.LIST))
for ((index, slot) in strip.visible.withIndex()) {
    val tab = slot.item
    scene.label(tab.title, slot.label, strong = slot.selected)
    scene.item("tab/${tab.id}", slot.bounds, tab.title, selected = slot.selected, parent = "tabs",
        index = if (strip.compact) tabs.indexOf(tab) else index,
        count = tabs.size, subject = tab.id) { select(tab.id) }
    slot.close?.let { box ->
        scene.label("×", box, center = true)
        scene.item("close/${tab.id}", box, "关闭${tab.title}", role = Role.BUTTON, subject = tab.id) { close(tab.id) }
    }
}
strip.overflow?.let { box ->
    scene.label("▾", box, center = true)
    scene.item("tabs/list", box, "切换文档", role = Role.BUTTON) { showList(box) }
}
```

- 示例中的 `select`、`close` 和 `showList` 由宿主提供。列表从全部标签生成，可用 `UiState.showMenu` 或系统菜单。用 `TabItem.closable` 控制该帧是否为关闭按钮留位。操作前按稳定 ID 复核文档。
- 独立窗口中按 F6 进入控件导航，Tab 或 Shift+Tab 切换，空格或 Enter 执行，Esc 退出。换序后焦点跟随原标签，隐藏或关闭后不会移给占用原位置的按钮。若关闭按钮在按住时消失，即使松开前又恢复显示，`Controls` 也会取消这次点击。嵌入时由宿主分发快捷键，标签条本身不拦截键盘。
- 标签等宽。`pitch` 是相邻起点的距离，包含末尾的 `gap`，`slot.bounds` 排除间隔。普通模式按可用宽度平分，步长上限为 `maxPitch`。多项平分后不足 `minPitch` 或传入 `forceCompact = true` 时进入紧凑模式。
- 多项紧凑模式会从传入区域内预留 `overflowWidth` 给列表按钮。当前项最多占 `compactMaxPitch`，剩余空间不足 `minPitch` 或当前 ID 已失效时只留列表。单项不生成列表，仍按 `closable` 提供关闭按钮。空列表没有热区。
- 宿主自管输入时，用同一逻辑坐标系调用 `strip.hit(at)`。只有 `TabHit.Body(id)` 可作为原生拖动起点。`TabHit.Close(id)` 优先于主体，`TabHit.Overflow` 打开列表，间隔和空白返回 `null`。宿主接管已按下的手势时调用 `surface.cancelPointer()` 或 `controls.cancel()`。标签条不持有指针、文档或窗口，也不会重排、拆分或关闭任何内容。

## 菜单、列表与滚动

带输入框的弹层可参考[页码示例](checks/consumer/src/commonMain/kotlin/consumer/Modal.kt)。在已经显示的独立窗口里，打开事件先设置弹层状态，调用 `window.invalidate()`，再调用 `window.focus(page, selectAll = true)`。框架会同步刷新布局，首次按键即可替换文本。绘制弹层时依次调用 `scene.modal()`、覆盖背景的 `scene.shield(...)` 和 `window.field(scene, page, box)`。把 `page` 保存在绘制回调之外。

只有最后一次 `modal()` 后登记的字段可以获得焦点或参与 Tab 导航。字段的 Enter 和 Esc 交给 `fieldKey`，组字期间由系统输入法处理。菜单没有活动字段时仍由 `key` 处理。在事件中关闭弹层时调用 `window.finishText()` 并重新请求绘制。切换层级会取消之前排队的读屏动作和未完成的控件按压。同层复用按钮操作不同对象时仍需传入不同的 `subject`。

- 固定入口用 [menuButton](docs/design/components/MenuButton.md)。上下文菜单在事件中调用 `ui.showMenu(id, name, anchor, entries)`，锚点使用表面坐标。菜单会接管方向键、Tab、滚轮和 Esc。每项使用稳定的 `MenuEntry.id` 和可读名称。自绘弹层用 `scene.modal()` 清掉底层命中、描述和字段顺序，用 `scene.shield` 拦截背景点击。
- 色板可用 `MenuEntry("ink", "靛蓝", checked = selected, swatch = Rgba(62, 78, 160)) { chooseInk() }`。色点与勾选标记分开绘制，空间不足时优先保留文字。为颜色提供明确名称，读屏仍使用 `label`、`detail` 和 `checked`。
- [list](docs/design/components/List.md) 按需取得等高行的名称、标识和操作。只绘制可见行。读屏时额外描述前后各一行，通过 `Act.REVEAL` 让相邻行进入视区。行的 `id` 跟随内容，插入、删除或排序后仍指向原对象。选中项放在应用中，列表只保留滚动状态。
- 不等高的内容直接使用 [ScrollState](src/commonMain/kotlin/io/github/hshevin/marki/Scroll.kt)。每帧用 `layout` 给出当前轴上的内容长度和视区长度，用 `scroll` 处理滚轮，`reveal` 显示指定区间，`bar` 声明可拖动和按页调整的滚动条。拖动取消后回到按下时的位置。

## 读屏与控件身份

[AccessibilitySource](src/commonMain/kotlin/io/github/hshevin/marki/Semantics.kt) 用一份控件描述连接 [AppKit](src/macosArm64Main/kotlin/io/github/hshevin/marki/MacAccess.kt)、[Windows UI Automation](src/nativeInterop/cinterop/winAccess.h) 和 [GTK ATK](src/nativeInterop/cinterop/gtkAccess.h)。第一次系统查询或 F6 导航触发采集，下一帧发布。普通绘制不创建语义节点。测试可用 `scene.describeControls { … }` 只读一次布局。

1. 设计层控件、`scene.item` 和原生输入框自带描述。需要自定义描述时，在 `scene.describing` 为真时调用 `scene.describe(ControlInfo(…))`。坐标相对当前 `inside`，父控件先于子控件声明。控件标识须在同一帧内唯一。重复标识、找不到父项的节点不发布。
2. 动作作用于可替换的内容时，用 `subject` 或 `scene.scope` 标明目标。例如切换选中的卡片后，「删除」按钮也要换目标。只要控件标识、角色、父节点、目标与字段对象不变，重画后就沿用原来的编号。节点离开布局或更换目标后，旧引用永久失效。应用仍需在写入前核实原对象。
3. 系统保存描述和编号，动作只在 UI 线程使用当前布局的回调。请勿在动作中捕获 `Scene` 或临时绘制上下文。独立窗口可重算布局。嵌入视图等待重绘时只接受一项待复核请求，交给绘制之后的事件循环处理。失焦、遮挡、关闭和新指针操作会取消它。
4. 输入框未编辑时可通过控件动作换焦或修改文字。读屏光标移到编辑器旁的按钮时保留会话，执行按钮动作时再结束编辑。编辑期间由原生控件处理选区、组字和文字操作，避免重复发布。只读字段拒绝改写，密码值不写进控件树。
5. 独立面板可以用 `controls.describe(scene, bounds) { … }`，在数据变化时调 `invalidateSemantics()` 并请求重绘。销毁前解除平台绑定并调用 `clear()`。与内容共用一个宿主的浮层可用 `surface.overlay(panel, origin)`，关闭后传 `null`。

### 同一窗口的多个常驻区域

标题栏、正文和侧栏共享一个原生读屏入口时，为宿主保留一个 [AccessRegions](src/commonMain/kotlin/io/github/hshevin/marki/AccessRegions.kt)。在 UI 线程按绘制顺序从底到顶提交完整列表。首次读屏查询前，合并器不会启用或读取子树。[独立消费示例](checks/consumer/src/commonMain/kotlin/consumer/Regions.kt) 演示了重名标签、可选侧栏与窄窗切换。

```kotlin
val merged = AccessRegions()
fun publish(tabs: Controls, body: Surface, origin: Pt, documentId: String, side: Controls?, focus: String?) {
    val regions = buildList {
        add(AccessRegion("tabs", tabs))
        add(AccessRegion("body", body, origin, documentId))
        if (side != null) add(AccessRegion("side", side, subject = documentId))
    }
    merged.update(regions, focusedRegion = focus)
}
```

- 使用宿主逻辑坐标的区域保留默认原点，使用局部坐标的区域只加一次 `origin`。各区域的控件可以同名，合并后控件和父项的 ID 会加区域前缀。给 `focusedRegion` 传入拥有键盘焦点的区域 ID。该区不存在或无焦点时不指定焦点。省略时优先使用最近接受读屏聚焦的区域，再选最上层有焦点的区域。
- 移动、换序和改名会保留同一控件的编号。移除、换源或更换区域 `subject` 会使旧动作失效。切换文档时立即 `update`，撤下全部区域时调用 `clear()`。二者都不会关闭子视图。子源仍自行请求重绘，宿主在实际绘制各区后再次提交列表。
- 弹窗接管输入时应立即切换原生读屏入口。下面三种切换都会取消等待嵌入视图绘制的旧操作。即使在同一轮事件中关闭弹窗，旧的按下、聚焦和编辑请求也不会在正文恢复后补执行。
- macOS 用 `MacView.accessibilityOverlay(child)`，关闭弹窗时传 `null`。宿主自行创建 `MacAccess` 时设置其 `overlay`，销毁时调用 `detach()`。
- Windows 用一个 `WinAccess(hwnd, merged)`，对完整客户区调用 `place(client, scale)`。把 `WM_GETOBJECT` 交给这个入口，每次更新后调用 `sync()`。弹窗独占时先 `hide()`，关闭后重新 `place`。不要把同一条查询继续转给正文的 `WinView`。
- GTK 3 将 `GtkAccess.widget` 放入容器，绘制后调用 `showRegions(merged)`。状态变化时用 `invalidate()` 立即挡住旧动作，并由宿主请求下一帧。独占面板沿用 `show(controls, offset)`，关闭后再 `showRegions(merged)`。用 `show(null)` 撤下当前树，移除控件前调用 `close()`。

## 嵌入已有窗口

[Surface](src/commonMain/kotlin/io/github/hshevin/marki/Surface.kt) 管理一个视图的输入和任务，独立窗口也使用它。每个标签持有自己的实例，应用继续运行原来的主循环。

1. 内容实现 `SurfaceContent`，接收控件动作、未被控件接住的手势和按键。平台宿主实现 `SurfacePeer`，负责请求重绘、复制文字，以及创建、移动和结束系统编辑器。可直接用现有的 [MacView](src/macosArm64Main/kotlin/io/github/hshevin/marki/MacView.kt)、[WinView](src/mingwX64Main/kotlin/io/github/hshevin/marki/WinView.kt) 或 [GtkView](src/linuxX64Main/kotlin/io/github/hshevin/marki/GtkView.kt)。
2. 在一次真实绘制中调用 `surface.frame(density)`，用回调给出的命中列表、悬停和按下标识构造 `Scene`。用 `surface.describe(scene, bounds) { … }` 包住界面声明，内部用 `surface.field` 登记编辑位置。预绘和缩略图不替换正在使用的命中与控件树。图形上下文在本次回调结束时归还，不能跨帧保存。
3. 已知输入框位置时，在打开编辑的事件中调用 `surface.focus(field, box, style)`，把视图内的逻辑坐标直接交给系统编辑器。下一帧仍用同一个 `field` 登记实际位置。尚无布局时可用 `surface.focus(field)` 等待首帧，此时系统还不能接收文字，但 `fieldKey` 已能处理 Enter 和 Esc。例如刚打开查找栏就按 Esc，宿主可在回调中关闭查找栏并调用 `surface.finishText()`。下一帧若未登记该字段，焦点请求随即失效。新字段首次登记前，Tab 和 Shift+Tab 不会跳回上一帧的旧字段。普通按钮在同一控件上松开时才结束输入并执行动作，拖出取消不打断编辑。点击画布或开始拖动前先结束输入。编辑器回传时携带本次编辑的编号。
4. 输入法组字期间把按下事件交给系统，松键仍要传给 `surface.keyUp()`，以便结束之前按住的操作。捕获丢失时调用 `cancelPointer()`，窗口失焦时调用 `blur()`。标签被隐藏、移走或关闭前由应用结束编辑并取消手势。需要询问能否关闭时，保留实例直到用户确认。销毁系统控件前调用 `surface.close()`，Mac 和 GTK 还须通过各自宿主的 `detach()` 或 `close()` 解除原生引用。

需要在用户明确操作时交换文本、HTML、本地文件列表和图片，参见[多格式剪贴板](docs/clipboard.md)。借用画布时也可直接放入[颜色选择器](docs/design/color-picker.md)。

### 两帧之间的输入和焦点

独立窗口与嵌入视图通过同一个 `Surface` 更新输入布局。按下和松开、右键、控件按键、字段命令、滚轮和读屏动作都可以在必要时请求有效目标。独立窗口使用测量画布。嵌入宿主通过 `surface.refreshForInput` 交付新帧。重新取得绘制上下文、完成 `surface.frame` 并归还上下文。不要缓存前一帧画布或绘制闭包，也不要在刷新中递归派发输入。普通悬停和标记失效不会触发宿主的同步绘制。无法安全刷新时直接返回，或把属性设为 `null`。

独立窗口默认启用 `window.keyboardNavigation`。嵌入视图默认由宿主分配快捷键。需要同样的 F6 导航和空闲状态下的字段遍历时，挂载后设置 `surface.keyboardNavigation = true`，再把宿主未接管的按键交给 `surface.key(event, composing)`。F6 进入或退出控件导航，Tab 和 Shift+Tab 在可操作项之间移动，空格或回车执行当前项。组字时按键、读屏操作和上下文菜单继续让给系统。只做测量的布局仍可核实滚轮或按钮目标，需要借用画布的同步出帧须等组字结束。关闭此选项会退出控件导航，不会取消正在编辑的字段。

- `MacView.attach` 请求 AppKit 显示当前视图，包含 IOSurface 路径。
- `GtkView` 每次映射后先等 GTK 完成首次正常绘制。在此之前，`surface.focus(field, box, style)` 可立即创建原生编辑器并接收文字，旧命中仍须等待新布局。之后按需使用 [GTK 3 的同步曝光入口](https://docs.gtk.org/gdk3/method.Window.process_updates.html)，不轮询事件队列。
- `WinView` 通过 [UpdateWindow](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-updatewindow) 派发可见宿主已有的绘制请求。窗口仍由宿主绘制。隐藏、最小化、区域移动、缩放变化或等待宿主调度时不能确认新命中。自管渲染循环可覆盖 `surface.refreshForInput`，调用自己的同步出帧入口。

只有新帧完成、界面仍挂载且按下位置的目标身份有效，才按新帧命中处理。旧控件消失、同名目标被替换、原空白处出现新控件或弹层时，按下和对应释放一起失效。可变目标仍需传稳定的 `subject`。结束原生编辑时如果 `onEnd` 改变对象，释放和读屏动作还会重新核对目标。无法刷新时，过期控件不能执行。读屏动作可以等下一帧按原编号复核，其他失效的点击和键盘动作不排队补发。嵌入的隐藏测试窗口需要显式同步出帧时，参见[宿主对照](docs/architecture/compatibility.md#嵌入式窗口在下一帧前收到按下事件)。

### 右键菜单与窗口首击

在 `WindowContent` 或 `SurfaceContent` 中覆盖 `context(at: Pt, hit: Hit?): Boolean`。应用用 `at` 定位菜单，用 `hit?.id` 或 `hit?.subject` 判断操作对象。命中取最上层控件或被动区域，空白处为 `null`。已处理时返回 `true`，默认返回 `false`。菜单动作执行前重新核实对象，不要保存整帧的 `Hit`。

- 独立窗口自动接收系统右键。嵌入的 `MacView` 也接收 Control+单击，未处理时保留主键行为。要让失焦窗口的首次点击同时操作视图，显式设置 `view.acceptsFirstClick = true`，默认关闭。`GtkView` 自动接收辅助键按下。
- 自管宿主调用 `surface.context(at)`，传入视图内的逻辑坐标。`WinView.context(at)` 和 `press` 一样接收宿主客户区逻辑坐标。处理 `WM_CONTEXTMENU` 时先排除原生编辑器、其他子窗口和键盘位置 `(-1, -1)`，用 `ScreenToClient` 转换屏幕点，再除以当前缩放。收到 `true` 后结束分发，避免再按鼠标消息打开一次菜单。
- 请求不会触发主键动作、接管拖动或结束编辑。组字、指针捕获、活动编辑框内部、`scene.modal()`、`surface.cover` 和 `surface.overlay` 会阻止向下层发送请求。自绘浮层应登记遮挡。独立窗口会先更新失效的布局，嵌入视图在 `invalidate()` 后需完成下一次 `frame` 才会再次接收请求。

### 自管 GTK 3 事件的 C 宿主

从应用锁定的 MarkI 源码取 `include` 目录，给 C 编译器加 `-I"$MARKI/include"`，其中 `MARKI` 是检出根目录。两个入口均为头文件实现，独立于 Kotlin 产物。使用 Gradle 自定义编译任务时，把所用头文件登记为任务输入。

- [宿主](checks/consumer/gtk/host.c) 引入 [`<marki/gtk-host.h>`](include/marki/gtk-host.h)，使用 `pkg-config --cflags --libs gtk+-3.0` 和 `-lm`。按下和松开按键都用 `marki_gtk_key_name`，为 ASCII 键提供两字节缓冲区。每个视图保留一份清零的 `KitGtkClick`，仅在 `GDK_BUTTON_PRESS` 时调用 `marki_gtk_double_click`。嵌入视图调用 `marki_gtk_scroll(event, &dx, &dy, NULL)` 直接取得逻辑位移。用 `marki_system_dark` 读取顶层窗口的系统主题。
- [外部测试客户端](checks/consumer/gtk/atspi.c) 单独引入 [`<marki/testing/atspi-client.h>`](include/marki/testing/atspi-client.h)，使用 `pkg-config --cflags --libs atspi-2 gobject-2.0`。在 `atspi_init()` 和 `atspi_exit()` 之间使用 `application`、`find`、`expect`、`state`、`box`、`click` 和 `tick`。用 `g_object_unref` 释放返回的控件，用 `g_free` 释放矩形。生产宿主无需引入此头文件或链接 AT-SPI 客户端库。

自管 `GtkDrawingArea` 的宿主可将 `surface.refreshForInput` 接到 `marki_gtk_refresh_canvas(GtkWidget *canvas)`。在 GTK 主线程传入有独立 GdkWindow 的实际绘图区，例如 `GtkAccess.widget`。使用 `GtkView` 时已自动接入。

- 宿主先核实当前页面仍挂载、绘制回调已退出、本次映射后已完成首帧。在 `unmap` 时清除首帧标记，销毁或换绑前撤销回调。控件可能在同步绘制中被卸载，返回后再使用时须核实归属。
- 该函数仅请求绘图区自己的曝光，不轮询主循环，不派发排队的按键。控件隐藏、没有独立绘图窗口或正在执行同一次同步刷新时直接返回。函数返回不代表绘制成功，只有正常完成的 `surface.frame` 能确认输入布局。
- 若正文翻页后立即按 F6，框架可借此取得新页面的布局。按 Esc 后将方向键还给正文时仍应读取 [`keyboardNavigationActive`](docs/design/recipes.md#嵌入自绘和键盘)，无需等待重绘。

宿主自行调用 `gtk_file_chooser_dialog_new` 时，在首次显示前对返回的 `GtkWidget *dialog` 调用 `marki_gtk_prepare_chooser(dialog)`。它处理快速松开 Ctrl+L 时路径输入框尚未就绪的情况。同一实例重复调用只连接一次。文件过滤、多选、保存选项、响应处理和销毁仍由宿主管理。`Window.chooseFile` 和 `Window.chooseDirectory` 已在内部调用。

## 主线程和后台队列

[MainLoop](src/commonMain/kotlin/io/github/hshevin/marki/Tasks.kt) 使用应用已有的主循环。创建视图时会在主线程调用 `start()`。要更早接收后台任务时，在主线程先调用一次。

- `window.post` 和 `surface.post` 可从任意线程调用，始终异步执行。关闭后丢弃排队中的回调。
- `after(毫秒)` 在主线程安排一次回调，返回的 `Cancellation` 也在主线程取消。零延时仍要等主循环再次分发。视图关闭会取消它的全部定时器。
- `SerialQueue.post` 串行执行后台工作。`run` 等待结果并把异常传给调用者，同一队列内再次调用会直接执行。需要无条件释放的图像等资源用 `MainLoop.post` 回收，再检查视图和文档是否仍接收结果。不要把唯一的释放操作放进可能被丢弃的回调。

## 依赖边界与许可

[编译模块](docs/architecture/modules.md)说明了核心库、设计层、工作区、文档窗口和主题适配的依赖关系。原有应用仍用同一坐标。[构建脚本](build.gradle.kts) 的 `checkMarkIBoundary` 检查公共源码归属和生产代码的导入。框架在仓库内维护坐标、矩形、颜色及其余源码。文件格式、Git、PDF、保存、账户和云同步由应用实现。

[AppKit 宿主](src/macosArm64Main/kotlin/io/github/hshevin/marki/MacWindow.kt) 直接使用系统绑定。[Win32](src/nativeInterop/cinterop/win32.cpp) 和 [GTK](src/nativeInterop/cinterop/gtk.c) 通过同一份 [C 接口](src/nativeInterop/cinterop/window.h) 连接 [Kotlin 回调](src/interopMain/kotlin/io/github/hshevin/marki/SystemWindow.kt)。cinterop 将相应实现编进 klib。

来源、版本管理和实机验收边界见[协作说明](CONTRIBUTING.md)。框架保留 [Rhenium 原许可](LICENSE)、[桌面许可及声明](licenses/Rhenium-Desktop) 和 [XNotes 的 MIT 许可](LICENSE-XNotes)。独立建仓未改变已有代码的许可或授予公开分发权限。
