# Kotlin/Native 桌面框架

`kit` 把界面绘制、控件命中、输入和关闭流程写在一份 Kotlin 里。窗口、文本框、剪贴板和文件选择器使用各系统的原生实现。当前支持一个内容窗口，接口仍在试用。分阶段安排与验收条件见[总体规划](../NATIVE_FRAMEWORK.md)。

有两个入口供对照。

- [Kit Notes](sample/src/commonMain/kotlin/sample/Notes.kt) 是独立示例，三端用同一份界面和事件处理。便笺只保存在内存中。选择文件只显示路径，不打开文件。示例不随 Rhenium 打包。
- Rhenium 的 [F1 快捷键面板](../light/src/readerMain/kotlin/com/rheniumnote/light/workbench/DeskShortcuts.kt) 把按下、拖出、松开和取消交给 `Controls`。[工作台绘制适配](../light/src/readerMain/kotlin/com/rheniumnote/light/workbench/BookDraw.kt) 用已有 `Renderer` 实现框架画布，窗口和文档仍由阅读器管理。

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
- [Controls](src/commonMain/kotlin/com/rheniumnote/kit/Controls.kt) 每帧重建命中列表。同一窗口中，控件标识要稳定且唯一。按钮在相同控件上按下并松开才执行。拖动以按下时的局部坐标为准，`finish` 提交，`cancel` 回滚预览。替换内容前调用 `window.cancelPointer()`。
- [TextField 和 Window](src/commonMain/kotlin/com/rheniumnote/kit/Window.kt) 按对象身份复用编辑器。把字段存在内容对象中，避免每次重绘重新创建。Tab 和 Shift+Tab 按绘制顺序换焦。多行编辑用 ⌘Enter 或 Ctrl+Enter 结束。组字时由系统处理按键。切换内容前调用 `finishText()`。Mac 的单行编辑器会横向滚动以显示光标。每次编辑都有独立的撤销记录，换焦时结束。
- 关闭时先结束编辑、取消手势，再调用 `mayClose`。应用可用 `window.confirm` 询问。返回 `false` 时保留窗口。Windows 注销查询可能被撤销，收到 `SESSION_END` 时应用应直接答复。实际销毁后 `closed()` 只调用一次。

## 依赖边界

[构建脚本](build.gradle.kts) 只从共享源码选编 `Pt.kt`、`Rect.kt` 和 `Rgba.kt`。`checkKitBoundary` 检查实际选编结果以及框架和示例的导入。独立构建以 `kit` 为根项目，阅读器将它作为 `:kit` 子项目并使用单独的构建目录。

[AppKit 宿主](src/macosArm64Main/kotlin/com/rheniumnote/kit/MacWindow.kt) 直接使用系统绑定。[Win32](src/nativeInterop/cinterop/win32.cpp) 和 [GTK](src/nativeInterop/cinterop/gtk.c) 通过同一份 [C 接口](src/nativeInterop/cinterop/window.h) 连接 [Kotlin 回调](src/interopMain/kotlin/com/rheniumnote/kit/SystemWindow.kt)。cinterop 把实现编进 klib。业务存储、文档渲染、网络和凭据不进入该接口。

单窗口示例不包含标签、托盘、文件持久化或文档编辑。控件带名称和角色，完整的系统无障碍接入、真实输入法、多显示器和原生设备上的性能仍需分别验收。
