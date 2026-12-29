# 借用无边框工具窗

适用于宿主已经创建并管理的无边框窗口。无需运行 `runWindow`、创建 `Surface` 或借用画布。MarkI 不安装事件循环，不改变键盘焦点或接管鼠标捕获。窗口、快捷键和内容缩放仍由应用管理。

## 绑定和坐标

在创建窗口的 UI 线程绑定、调用和解除。每个原生窗口同时只能有一个绑定。绑定失败返回 `null`，例如窗口已绑定，或 GTK 窗口尚未实现。传入的原生对象必须有效。在窗口销毁或 GTK 重新实现前调用 `tool.close()`，可以重复调用。即使业务 ID 相同，新窗口也要重新绑定。销毁后的旧绑定不能控制新窗口。

| 目标 | 绑定入口 | 坐标 |
| --- | --- | --- |
| macOS | `macToolWindow(window)`，接受 `NSWindow` 和 `NSPanel` | 屏幕点。左上角为 `(minX, -maxY)`，局部 y 向下。请先转换 AppKit 的向上坐标 |
| Windows | `winToolWindow(hwnd)`，当前线程的顶层 HWND | Win32 窗口单位。Per-Monitor V2 已使用物理像素，勿再乘一次 DPI |
| GTK 3 | `gtkToolWindow(pointer)`，已实现的 `GtkWindow *` 或它的顶层 `GdkWindow *` | GDK 逻辑单位。X11 和 XWayland 支持定位，原生 Wayland 不提供全局 `bounds` |

`tool.live` 表示绑定仍有效。`tool.size` 是系统当前回报的外框宽高，`tool.bounds` 仅在可定位时返回屏幕矩形。按下和移动使用相对当前窗口左上角的坐标。若宿主已经使用其他画布倍率，先把画布坐标转换成窗口单位。所有单位都针对整个无边框窗口，不包含业务内容的缩放比例。

## 按下、拖动和松开

```kotlin
import io.github.hshevin.marki.*

fun press(tool: ToolWindow, at: Pt, button: Int, time: UInt): ResizeMode {
    val edge = tool.hit(at, 6.0) ?: return ResizeMode.UNAVAILABLE
    val limits = if (tool.resizeMode == ResizeMode.HOST)
        ResizeLimits(minimum = Pt(24.0, 24.0), maximum = Pt(4096.0, 4096.0))
    else ResizeLimits()
    return tool.beginResize(edge, at, limits, button, time)
}
```

以 `beginResize` 的返回值决定后续分发。可用 `resizeMode` 预先选择光标或原生约束。

- `HOST` 由宿主捕获指针，每次移动调用 `tool.resizeTo(at)`。若已有稳定的屏幕坐标，可以改用 `tool.resizeBy(currentScreen - pressScreen)`，尤其适合异步更新原点的 X11。两种方法都基于按下时的框，勿累加上次移动量。释放时调用 `tool.endResize()`，Esc 或失去捕获时调用 `tool.endResize(cancel = true)` 请求恢复原框。记得释放宿主自己的捕获。
- `SYSTEM` 表示已交给合成器请求处理。不要再捕获指针或调用 `resizeTo`、`endResize`。在 GTK 的 `button-press-event` 中同步传入本次按钮和时间，MarkI 从同一窗口的[当前按下事件](https://docs.gtk.org/gdk3/method.Window.begin_resize_drag.html)取得设备和事件坐标。延后、错误的时间戳以及无效事件会被拒绝。系统按原生尺寸提示处理约束，有额外限制时由应用预设 GTK 提示，传默认 `ResizeLimits()`。合成器可以忽略请求。
- `UNAVAILABLE` 表示这次没有启动。应用可以继续自己的事件分发。若当前已有宿主管理的拖动，第二次按下也不会替换它。

`resizeTo`、`resizeBy` 或取消成功都只表示已发出请求。窗口管理器可能对尺寸取整或施加额外限制。用原生尺寸回调核实最终结果，GTK 在 `size-allocate` 或 `configure-event` 中重新读取 `tool.size`。原生 Wayland 无须推算桌面位置。窗口销毁前解除绑定会丢弃拖动，若需还原大小请先取消。

## 只用几何

`ResizeEdge.hit(bounds, at, thickness)` 支持四边和四角，只检测窗口内部。角落优先，窄窗上有重叠时取较近的一边。`edge.resize(initial, delta, limits)` 使用固定坐标系里从按下开始的总偏移。拖角固定对角，拖单边固定对边中点。最小和最大尺寸必须能容纳给定的 `aspectRatio`（宽除以高）。这些约束作用于窗口外框。例如把 3×420 的图片放在最窄 24 的窗口中时，可以让外框自由变化，由应用按比例绘图并居中留白。

## 可逆鼠标穿透

先在工具窗以外提供恢复入口，例如宿主菜单。不要把唯一的恢复按钮放在即将穿透的窗口里。宿主结束拖动、释放自己的指针捕获后再切换。窗口正在执行 `HOST` 拖动时，开启穿透会被拒绝。

```kotlin
// 工具窗的菜单项
fun enableClickThrough(tool: ToolWindow): Boolean =
    tool.mousePassthrough != null && tool.setMousePassthrough(true)

// 另一扇窗口或应用菜单的恢复动作
fun restoreInput(tool: ToolWindow): Boolean =
    tool.restoreMousePassthrough()
```

- `mousePassthrough` 为 `null` 时隐藏或禁用该项。设置函数返回 `false` 表示未支持、请求遭拒或窗口已解绑。成功后原生系统仍可能需要下一次事件循环才能完成更新。
- `setMousePassthrough(false)` 请求允许鼠标交互。`restoreMousePassthrough()` 恢复本轮首次更改之前的状态，包括原来已经穿透的窗口。重复设置同一值不会覆盖原值。需要核对恢复结果时主动调用并检查返回值。`close()` 在解绑前尝试恢复，窗口本身仍由宿主管理。
- 绑定使用期间，让同一个入口独占该窗口的鼠标策略。若宿主需要重设输入形状，先恢复并解除绑定。透明度、可见性、焦点、键盘快捷键、置顶和全局热键都留给应用。

### 平台范围

- AppKit 借用 [`NSWindow.ignoresMouseEvents`](https://developer.apple.com/documentation/appkit/nswindow/ignoresmouseevents)。原生窗口关闭也会结束本次绑定。
- Win32 仅接受已经带 `WS_EX_LAYERED` 的窗口切换穿透。每次修改均从当前扩展样式出发，只切换 [`WS_EX_TRANSPARENT`](https://learn.microsoft.com/en-us/windows/win32/winmsg/window-features#layered-windows)。保留颜色键和分层透明度，不更换窗口类或绘制方式。恢复后透明像素仍按原有规则命中。
- GTK 3 没有用于读取任意已有输入区域的公开接口。单参数 `gtkToolWindow(window)` 保留应用对区域的控制，只提供缩放。若窗口平时整窗可交互，使用 `gtkToolWindow(window, normalInputRegion = null)`。有自定义范围时传入当前非空的 `cairo_region_t *`，绑定时会复制。对不支持输入区域的后端、已单独设置 GDK 穿透标志的窗口或空的恢复区域，穿透状态为 `null`。只有确认原始区域及其所有权时才使用双参数入口。
- GTK 切换的是顶层窗口的[原生输入区域](https://docs.gtk.org/gdk3/method.Window.input_shape_combine_region.html)，包括区域内的子控件。GTK 读回值表示本绑定发出的请求。Wayland 下切换时请求重绘一个逻辑单位，使没有内容更新的窗口也能把输入区域交给合成器。不要在宿主绘制中反复重设区域。

## 验证

[公共测试](../src/commonTest/kotlin/io/github/hshevin/marki/ToolWindowTest.kt)覆盖多倍率、长宽比、移动后的原点、取消与同步解绑。[AppKit](../src/macosArm64Test/kotlin/io/github/hshevin/marki/MacToolWindowTest.kt) 和 [Win32](../src/mingwX64Test/kotlin/io/github/hshevin/marki/WinToolWindowTest.kt) 使用测试自己的原生窗口。[GTK 独立消费端](../checks/consumer/src/linuxX64Test/kotlin/consumer/GtkToolWindowTest.kt) 通过公开依赖测试两种借用方式。用 `./gradlew -p checks/consumer linkDebugTestLinuxX64` 构建。在专用 Wayland 桌面运行以下命令后，从绿色窗口右下角向外拖动至少 20 个逻辑单位再松开。

```sh
GDK_BACKEND=wayland MARKI_WAYLAND_RESIZE=1 checks/consumer/build/bin/linuxX64/debugTest/test.kexe \
  '--ktest_filter=*GtkToolWindowTest.wayland*'
```

穿透检查只在专用测试桌面上开启，使用测试程序自己的窗口。默认运行不接收这些外部测试手势。

- X11 设置 `MARKI_TOOL_POINTER=1`，执行 `*GtkToolWindowTest.pointerEvents*`。从左侧开始，依次点击左、左、右、左，预期上层、下层、下层、上层。测试在恢复之前释放宿主的区域副本，核对恢复的是左侧交互区。
- Wayland 设置 `MARKI_WAYLAND_POINTER=1`，执行 `*GtkToolWindowTest.waylandDelivers*`。在绿色窗中心点三次，每次间隔约半秒，预期绿色窗、蓝色底窗、绿色窗。只在应用内丢弃点击无法通过这一检查。
- Windows 设置 `MARKI_ISOLATED_POINTER=1`，执行 `*WinToolWindowTest.physicalPoint*`。测试在独立桌面上显示两个非激活窗口，检查 `WindowFromPoint` 先后返回的 HWND，无须移动鼠标。
