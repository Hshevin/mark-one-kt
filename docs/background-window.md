# 关闭窗口后继续运行

在主线程调用 `runWindow`。把传输等业务状态放在绘制回调之外。窗口隐藏后，事件循环和后台工作继续运行。应用需要提供唤回和真正退出的入口，例如在自己的托盘菜单中分别调用 `window.activate()` 与 `window.requestClose(CloseReason.QUIT)`。从后台线程发起时用 `window.post { ... }` 切回 UI 线程。

```kotlin
import io.github.hshevin.marki.*

fun runTransfers(background: Boolean, connect: (Window) -> Unit) {
    val options = WindowOptions("org.example.transfers", "文件传输")
    if (background) options.startHidden()
    runWindow(options) { window ->
        window.post { connect(window) }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                scene.fill(bounds, scene.colors.surface)
            }

            override fun mayClose(reason: CloseReason): Boolean {
                if (reason == CloseReason.WINDOW) {
                    window.hide()
                    return false
                }
                return true
            }
        }
    }
}
```

## 何时显示

- `WindowOptions.startHidden()` 可与 `withTitle` 连用，保留构造函数末尾的配色 lambda。工厂内的 `visible` 表示预定的初始状态。此时 `hide()` 返回 false，`show()`、`activate()` 和关闭请求无效。可用 `post` 安排启动后的操作。
- `visible` 表示窗口已请求显示。最小化、被遮挡或应用失去焦点都不会改成 false。`show()` 显示并从最小化恢复，不主动请求前台。`activate()` 还请求前台，系统可拒绝。对已显示且未最小化的窗口重复 `show()` 不改变焦点。
- `hide()` 提交正在编辑的文字、取消指针手势并隐藏窗口。已隐藏时再次调用仍成功。窗口或可见子窗口正在确认、选择文件或打印时返回 false，排队中的选择和打印也会占用窗口。示例在隐藏受阻时仍否决关闭。
- 询问是否关闭期间（`mayClose` 内）同样可以隐藏、显示或激活。窗口隐藏时收到退出请求，可先调用 `activate()` 再 `confirm(...)`，让用户看到问题属于哪个窗口。用户取消后窗口保持显示。
- `focused` 表示本窗口正在接收键盘输入。切到其他应用、其他窗口或打开系统面板时为 false。可据此决定是否另发系统通知。
- 子窗口跟随父窗口隐藏，恢复时只显示仍要求显示的子窗口。父窗口隐藏期间可以单独对孩子调用 `hide()` 或 `show()` 改变恢复选择。原生子视图保留挂载，隐藏期间暂停交互，恢复绘制时复用。
- 隐藏期间 `post` 和 `after` 照常执行。`nextFrame` 保留回调并暂停等待，切勿用它驱动后台业务。恢复时按当前尺寸、缩放、主题和模型完整绘制，读屏控件随新布局恢复。

## 关闭原因

`requestClose()` 等价于 `requestClose(CloseReason.WINDOW)`。标题栏关闭、Windows 的 Alt+F4 和 Ctrl+W 都询问 WINDOW。显式 QUIT、⌘Q、Windows 和 GTK 的 Ctrl+Q 询问 QUIT。隐藏时也可请求退出。主窗口同意关闭后，`closed()` 执行一次，`runWindow` 返回。子窗口关闭只结束该窗口。关闭后 `visible` 和 `hide()` 返回 false，显示和关闭请求无效。

`SESSION_END` 仅供系统使用，主动传入会抛出 `IllegalArgumentException`。Windows 注销询问可能被撤销，应在 `closed()` 中做最终清理。

macOS 保留 Dock 图标。没有可见窗口时点击 Dock，或应用接受 Finder 打开的文件后，会请求激活。GTK 隐藏顶层时保留画布和剪贴板归属。X11 恢复时尝试移回原位置，Wayland 由合成器决定位置。

## 自动检查

[独立消费端](../checks/consumer/src/commonMain/kotlin/consumer/BackgroundProbe.kt) 包含可编译示例。构建后运行 `Consumer.kexe --background-probe`，Windows 运行 `Consumer.exe --background-probe`。探针从隐藏启动，显示后请求关闭并转入后台，定时更新数据，再唤回并用 QUIT 退出。成功时输出 `background-probe passed`，退出码为 0。GTK 真实窗口测试需在测试桌面设置 `MARKI_TEST_DAMAGE_GTK=1`。

`--quit-probe` 检查系统文件面板打开时请求退出，进程仍能结束。它会短暂显示真实面板，需手动运行。
