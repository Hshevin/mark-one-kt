# Kotlin/Native 桌面框架

`kit` 把界面绘制、控件命中、输入和关闭流程写在一份 Kotlin 里。窗口、文本框、剪贴板和文件选择器使用各系统的原生实现。可以运行一个独立窗口，也可以把内容嵌入已有的原生窗口。接口仍在试用。分阶段安排与验收条件见[总体规划](../NATIVE_FRAMEWORK.md)。

有两个入口供对照。

- [Kit Notes](sample/src/commonMain/kotlin/sample/Notes.kt) 是独立示例，三端用同一份界面和事件处理。便笺只保存在内存中。选择文件只显示路径，不打开文件。示例不随 Rhenium 打包。
- Rhenium 的[画布与项目](../light/src/readerMain/kotlin/com/rheniumnote/light/workbench/BookView.kt)把指针、快捷键分发和系统文本框交给 `Surface`。阅读器继续管理标签、保存和文档绘制。[F1 快捷键面板](../light/src/readerMain/kotlin/com/rheniumnote/light/workbench/DeskShortcuts.kt)、[批注侧栏](../light/src/readerMain/kotlin/com/rheniumnote/light/workbench/MarkPanel.kt)和 [GTK 首页、PDF 的自绘控件](../light/src/linuxMain/kotlin/linux/Content.kt)复用 `Controls`。

在示例中按 F1 打开「外观与示例」，选择「输入与列表」可试用一万行列表、只读文本和安全输入。按 Esc 先结束编辑，再返回便笺。安全输入用来检查遮蔽和焦点，不要输入真实密码。

## 运行示例

以下命令都在 `desktop/` 执行，用 JDK 21 和仓库的 Gradle Wrapper。只构建示例无需 Android SDK、PDFium、识别模型、Rust 或 Compose。第一次构建需下载 Kotlin/Native 工具链。程序运行使用系统字体，不附字体文件。

### macOS ARM64

安装 Xcode 和命令行工具。生成的应用使用本地临时签名。

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
./gradlew -p kit :checkKitBoundary :macosArm64Test :sample:bundleMac
open "kit/sample/build/Kit Notes.app"
```

### Windows x64

在 Windows 10 或更新系统上用 PowerShell 执行。窗口使用 Win32、Direct2D 和 DirectWrite，界面使用 Segoe UI。

```powershell
.\gradlew.bat -p kit :checkKitBoundary :mingwX64Test :sample:linkReleaseExecutableMingwX64
.\kit\sample\build\bin\mingwX64\releaseExecutable\KitSample.exe
```

### Linux x64

Debian 与 Ubuntu 需要 `pkg-config` 和 `libgtk-3-dev`。系统要有能显示中文的字体。自动操作另需 `xvfb`、`xauth`、`xdotool` 和 `xclip`。

```sh
./gradlew -p kit :checkKitBoundary :linuxX64Test :sample:linkDebugExecutableLinuxX64
kit/sample/check-linux.sh
GDK_SCALE=2 kit/sample/check-linux.sh
kit/sample/build/bin/linuxX64/debugExecutable/KitSample.kexe
```

[窗口测试](sample/check-linux.sh) 每次启动专用的 Xvfb，使用其中的剪贴板。检查滚动选中、输入和换焦、中文粘贴、深浅切换、取消关闭后继续编辑和拖动取消。还会连续发送 Ctrl+N、Tab 和字母，确认输入落在新便笺，原来的标题不变。单行与多行输入框都用 GTK 自带的 Unicode 输入，按回车确认「拼」，按 Esc 取消「取」，再检查焦点和最终文字。

用 [AT-SPI 客户端](src/linuxX64Test/atspi.c) 从另一个进程检查控件时，另需 C 编译器、`libatspi2.0-dev`、`at-spi2-core` 和 `dbus-x11`。下面的脚本会先检查原生 GTK 控件，再通过私有 D-Bus 和 Xvfb 操作实际示例。检查项目包括选中和滚动、按坐标命中、弹出菜单、原生输入换焦、只读与密码保护。

```sh
kit/sample/check-access-linux.sh
GDK_SCALE=2 kit/sample/check-access-linux.sh
```

在 Wayland 桌面用 `GTK_THEME=Adwaita` 和 `GTK_THEME=Adwaita:dark` 分别启动示例，保留「跟随系统」。新建便笺并输入几行，按 Ctrl+W，确认对话框后面的文字仍在、配色没有反转。按 Esc 取消后应能接着编辑。切换到另一个窗口，再回到示例，重复检查。

在 Apple Silicon 上交叉编译可用 `:sample:linkReleaseExecutableMingwX64` 和 `:sample:linkReleaseExecutableLinuxX64`。Linux 目标须传 `-PlinuxSysroot=/绝对路径`，目录结构见 [Linux 构建说明](../light/LINUX.md)。交叉链接不能代替目标系统上的运行检查。

## 写一个窗口

在主线程调用 `runWindow(options) { window -> ... }`，返回一个 `WindowContent`。它会运行到窗口关闭。主题由应用提供，示例中的 [palette](sample/src/commonMain/kotlin/sample/Notes.kt) 给出了完整颜色表。下例可以直接替换示例的 `main`，复用它的窗口配置。

```kotlin
fun main() = runWindow(sample) { window ->
    object : WindowContent {
        val title = TextField("title", "标题")

        override fun paint(scene: Scene, bounds: Rect) {
            scene.fill(bounds, scene.colors.paper)
            window.field(scene, title, Rect(24.0, 24.0, bounds.w - 48, 32.0))
            scene.button("copy", "复制标题", Rect(24.0, 72.0, 112.0, 32.0),
                enabled = title.text.isNotEmpty()) {
                window.copy(title.text)
            }
        }
    }
}
```

- [Scene](src/commonMain/kotlin/com/rheniumnote/kit/Scene.kt) 只在当前绘制回调中有效。坐标从左上角开始，使用逻辑单位。`inside` 同时变换画面与命中区域，并在退出时恢复裁剪。状态改变后用 `window.invalidate()` 请求重绘。如果点击或 Tab 键先于新画面到达，框架会先调用 `paint` 重新确定控件和输入框的位置。这一次只计算布局。把保存、请求和编辑等操作放在事件回调里。
- [Controls](src/commonMain/kotlin/com/rheniumnote/kit/Controls.kt) 每帧重建命中列表。同一窗口中，控件标识要稳定且唯一。按钮在相同控件上按下并松开才执行。拖动以按下时的局部坐标为准，`finish` 提交，`cancel` 回滚预览。替换内容前调用 `window.cancelPointer()`。自行管理 `Controls` 的面板在移除时调用 `clear()`，让拖动取消并清掉旧的命中区域。破坏性操作还要由应用核对操作对象。在嵌入视图里，`surface.pressedId` 标识按住的控件，选区变化时可以用它取消特定按压。
- 按钮的 `on` 只表示视觉强调，表示选中时传 `selected`。用 `name` 给符号按钮起可读的名字，`hint` 提供悬停提示。提示延时半秒出现，不参与命中。独立窗口中按 F6 可切到控件导航，Tab 和 Shift+Tab 移动，空格或回车执行，Esc 或 F6 退出。用上下方向键、Home、End 或翻页键操作列表时，焦点导航结束，后续回车交给列表。嵌入视图保留应用自己的快捷键。
- [TextField 和 Window](src/commonMain/kotlin/com/rheniumnote/kit/Window.kt) 按对象身份复用编辑器。把字段存在内容对象中，避免每次重绘重新创建。Tab 和 Shift+Tab 按绘制顺序换焦。多行编辑用 ⌘Enter 或 Ctrl+Enter 结束。组字时由系统处理按键。切换内容前调用 `finishText()`。Mac 的单行编辑器会横向滚动以显示光标。每次编辑都有独立的撤销记录，换焦时结束。`window.field` 和 `surface.field` 使用同一套 `FieldStyle`。`selectAll` 只在进入编辑时生效，移动和换色保留原选区。`readOnly` 可选取并复制文字。`password` 仅支持单行，离开原生编辑器后只绘制掩码。
- [Key](src/commonMain/kotlin/com/rheniumnote/kit/Window.kt) 的 `command` 表示主快捷键修饰键，在 Mac 对应 ⌘，在 Windows 和 Linux 对应 Ctrl。`control` 始终报告真实的 Ctrl 状态。空格键名为 `space`，等号键与小键盘加号均用 `+`。需要按住一个键的操作，在 `keyUp` 时结束，窗口失焦时也要在 `blur` 里清除状态。组字以外，按住按钮时按 Esc 会先取消这次按压，保留编辑焦点。
- 空白处的 `press` 会收到点击次数、Shift 和中键信息。中键拖动从控件上开始时也交给内容。`wheel` 的 `zoom` 标明缩放意图，`dx`、`dy` 已换算为逻辑单位。独立窗口的离散滚轮每格 36，连续滚动不会再乘一次步长。
- 关闭时先结束编辑、取消手势，再调用 `mayClose`。应用可用 `window.confirm` 询问。返回 `false` 时保留窗口。Windows 注销查询可能被撤销，收到 `SESSION_END` 时应用应直接答复。实际销毁后 `closed()` 只调用一次。

## 菜单、列表与滚动

- 每次弹出新建一个 [MenuState](src/commonMain/kotlin/com/rheniumnote/kit/Menu.kt)，给菜单项稳定的 `id` 和 `label`。应用先结束编辑和指针操作，最后绘制菜单。菜单打开时把按键、滚轮优先转交给它。选择后先收起再执行，方向键和 Tab 跳过禁用项。自绘弹层用 `scene.modal()` 清掉底层命中、描述和字段顺序，用 `scene.shield` 拦截背景点击。
- [ListView](src/commonMain/kotlin/com/rheniumnote/kit/ListView.kt) 按需取得等高行的名称、标识和操作。只绘制可见行。读屏时额外描述前后各一行，通过 `Act.REVEAL` 让相邻行进入视区。行的 `id` 跟随内容，插入、删除或排序后仍指向原对象。选中项放在应用中，列表只保留滚动状态。
- 不等高的内容直接使用 [ScrollState](src/commonMain/kotlin/com/rheniumnote/kit/Scroll.kt)。每帧用 `layout` 给出内容与视区高度，用 `scroll` 处理滚轮，`reveal` 显示指定区间，`bar` 声明可拖动和按页调整的滚动条。拖动取消后回到按下时的位置。

## 读屏与控件身份

[AccessibilitySource](src/commonMain/kotlin/com/rheniumnote/kit/Semantics.kt) 用一份控件描述连接 [AppKit](src/macosArm64Main/kotlin/com/rheniumnote/kit/MacAccess.kt)、[Windows UI Automation](src/nativeInterop/cinterop/winAccess.h) 和 [GTK ATK](src/nativeInterop/cinterop/gtkAccess.h)。第一次系统查询或 F6 导航触发采集，下一帧发布。普通绘制不创建语义节点。测试可用 `scene.describeControls { … }` 只读一次布局。

1. `Scene` 的按钮、列表项和输入框自带描述。需要自定义描述时，在 `scene.describing` 为真时调用 `scene.describe(ControlInfo(…))`。坐标相对当前 `inside`，父控件先于子控件声明。控件标识须在同一帧内唯一。重复标识、找不到父项的节点不发布。
2. 动作作用于可替换的内容时，用 `subject` 或 `scene.scope` 标明目标。例如切换选中的卡片后，「删除」按钮也要换目标。只要控件标识、角色、父节点、目标与字段对象不变，重画后就沿用原来的编号。节点离开布局或更换目标后，旧引用永久失效。应用仍需在写入前核实原对象。
3. 系统保存描述和编号，动作只在 UI 线程使用当前布局的回调。请勿在动作中捕获 `Scene` 或临时绘制上下文。独立窗口可重算布局。嵌入视图等待重绘时只接受一项待复核请求，交给绘制之后的事件循环处理。失焦、遮挡、关闭和新指针操作会取消它。
4. 输入框未编辑时可通过控件动作换焦或修改文字。读屏光标移到编辑器旁的按钮时保留会话，执行按钮动作时再结束编辑。编辑期间由原生控件处理选区、组字和文字操作，避免重复发布。只读字段拒绝改写，密码值不写进控件树。
5. 独立面板可以用 `controls.describe(scene, bounds) { … }`，在数据变化时调 `invalidateSemantics()` 并请求重绘。销毁前解除平台绑定并调用 `clear()`。与内容共用一个宿主的浮层可用 `surface.overlay(panel, origin)`，关闭后传 `null`。

## 嵌入已有窗口

[Surface](src/commonMain/kotlin/com/rheniumnote/kit/Surface.kt) 管理一个视图的输入和任务，独立窗口也使用它。每个标签持有自己的实例，应用继续运行原来的主循环。

1. 内容实现 `SurfaceContent`，接收控件动作、未被控件接住的手势和按键。平台宿主实现 `SurfacePeer`，负责请求重绘、复制文字，以及创建、移动和结束系统编辑器。可直接用现有的 [MacView](src/macosArm64Main/kotlin/com/rheniumnote/kit/MacView.kt)、[WinView](src/mingwX64Main/kotlin/com/rheniumnote/kit/WinView.kt) 或 [GtkView](src/linuxX64Main/kotlin/com/rheniumnote/kit/GtkView.kt)。
2. 在一次真实绘制中调用 `surface.frame(density)`，用回调给出的命中列表、悬停和按下标识构造 `Scene`。用 `surface.describe(scene, bounds) { … }` 包住界面声明，内部用 `surface.field` 登记编辑位置。预绘和缩略图不替换正在使用的命中与控件树。图形上下文在本次回调结束时归还，不能跨帧保存。
3. 已知输入框位置时，在打开编辑的事件中调用 `surface.focus(field, box, style)`，把视图内的逻辑坐标直接交给系统编辑器。下一帧仍用同一个 `field` 登记实际位置。尚无布局时可用 `surface.focus(field)` 等待首帧，此时系统还不能接收文字。新字段首次登记前，Tab 和 Shift+Tab 不会跳回上一帧的旧字段。普通按钮在同一控件上松开时才结束输入并执行动作，拖出取消不打断编辑。点击画布或开始拖动前先结束输入。编辑器回传时携带本次编辑的编号。
4. 输入法组字期间把按下事件交给系统，松键仍要传给 `surface.keyUp()`，以便结束之前按住的操作。捕获丢失时调用 `cancelPointer()`，窗口失焦时调用 `blur()`。标签被隐藏、移走或关闭前由应用结束编辑并取消手势。需要询问能否关闭时，保留实例直到用户确认。销毁系统控件前调用 `surface.close()`，Mac 和 GTK 还须通过各自宿主的 `detach()` 或 `close()` 解除原生引用。

## 主线程和后台队列

[MainLoop](src/commonMain/kotlin/com/rheniumnote/kit/Tasks.kt) 使用应用已有的主循环。创建视图时会在主线程调用 `start()`。要更早接收后台任务时，在主线程先调用一次。

- `window.post` 和 `surface.post` 可从任意线程调用，始终异步执行。关闭后丢弃排队中的回调。
- `after(毫秒)` 在主线程安排一次回调，返回的 `Cancellation` 也在主线程取消。零延时仍要等主循环再次分发。视图关闭会取消它的全部定时器。
- `SerialQueue.post` 串行执行后台工作。`run` 等待结果并把异常传给调用者，同一队列内再次调用会直接执行。需要无条件释放的图像等资源用 `MainLoop.post` 回收，再检查视图和文档是否仍接收结果。不要把唯一的释放操作放进可能被丢弃的回调。

## 依赖边界

[构建脚本](build.gradle.kts) 只从共享源码选编 `Pt.kt`、`Rect.kt` 和 `Rgba.kt`。`checkKitBoundary` 检查实际选编结果以及框架和示例的导入。独立构建以 `kit` 为根项目，阅读器将它作为 `:kit` 子项目并使用单独的构建目录。

[AppKit 宿主](src/macosArm64Main/kotlin/com/rheniumnote/kit/MacWindow.kt) 直接使用系统绑定。[Win32](src/nativeInterop/cinterop/win32.cpp) 和 [GTK](src/nativeInterop/cinterop/gtk.c) 通过同一份 [C 接口](src/nativeInterop/cinterop/window.h) 连接 [Kotlin 回调](src/interopMain/kotlin/com/rheniumnote/kit/SystemWindow.kt)。cinterop 把实现编进 klib。业务存储、文档渲染、网络和凭据不进入该接口。

单窗口示例不包含标签、托盘、文件持久化或文档编辑。各平台的自动检查、系统读屏软件与实机验收范围见[第三阶段记录](../NATIVE_FRAMEWORK.md#第三阶段控件与无障碍)。
