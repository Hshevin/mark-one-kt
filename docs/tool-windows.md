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

## 验证

[公共测试](../src/commonTest/kotlin/io/github/hshevin/marki/ToolWindowTest.kt)覆盖多倍率、长宽比、移动后的原点、取消与同步解绑。[AppKit](../src/macosArm64Test/kotlin/io/github/hshevin/marki/MacToolWindowTest.kt) 和 [Win32](../src/mingwX64Test/kotlin/io/github/hshevin/marki/WinToolWindowTest.kt) 使用测试自己的原生窗口。[GTK 独立消费端](../checks/consumer/src/linuxX64Test/kotlin/consumer/GtkToolWindowTest.kt) 通过公开依赖测试两种借用方式。用 `./gradlew -p checks/consumer linkDebugTestLinuxX64` 构建。在专用 Wayland 桌面运行以下命令后，从绿色窗口右下角向外拖动至少 20 个逻辑单位再松开。

```sh
GDK_BACKEND=wayland MARKI_WAYLAND_RESIZE=1 checks/consumer/build/bin/linuxX64/debugTest/test.kexe \
  '--ktest_filter=*GtkToolWindowTest.wayland*'
```
