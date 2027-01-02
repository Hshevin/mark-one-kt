# 系统托盘

在 UI 线程查询 `Tray.isAvailable`、创建、更新和关闭 `Tray`。macOS 宿主先初始化 `NSApplication.sharedApplication`。初始化前、Windows 和 Linux 上查询返回 `false`，创建得到的对象 `isActive == false`，不会绘图或调用菜单，更新和关闭都安全。之后初始化应用需要重新创建托盘。

macOS 可在事件循环开始前安装图标，交互需要宿主正常派发 AppKit 事件。托盘不启动事件循环，不更改激活策略或应用委托，也不依赖 MarkI 窗口。应用持有托盘，在事件循环停止前调用 `close()`，重复关闭和关闭后的更新无效。

**托盘不可用时不要在关窗时隐藏窗口，否则用户无法通过托盘找回窗口。** `isActive` 表示已安装且尚未关闭。菜单栏空间不足时系统可能遮住图标，建议也提供从 Dock 重新打开窗口的途径。

## 图标和菜单

以下写法使用 Core 和可选设计系统的 `icon`。也可以直接用 Scene 绘制。完整的可编译入口见[独立消费端](../checks/consumer/src/commonMain/kotlin/consumer/Tray.kt)。

```kotlin
val content = TrayContent(
    icon = TrayIcon { icon(Icon.SEND, it) },
    tooltip = "文件传输",
    onClick = { showTransfers() },
) {
    listOf(
        TrayEntry.Action(MenuEntry("show", "显示窗口") { showTransfers() }),
        TrayEntry.Submenu("接收", listOf(
            TrayEntry.Action(MenuEntry("accept", "允许接收", checked = accepting,
                enabled = connected) { toggleReceiving() }),
        )),
        TrayEntry.Separator,
        TrayEntry.Action(MenuEntry("quit", "退出") { quit() }),
    )
}
val tray = Tray(content)
tray.update(content.copy(title = "3 MB/s"))
```

- macOS 以 18 点见方、1× 和 2× 两档绘制。保持背景透明，默认模板图像按透明度自动着色，彩色图标传 `TrayIcon(template = false)`。绘图函数只绘制，不保留 Scene。提示文字同时用作读屏名称，短标题可用空字符串清除。
- 每次更新提交完整内容。相等的内容跳过更新。复用绘图和菜单函数可在更新速度时保留图像和已打开的菜单。图标变化时传新的绘图函数。
- 按下鼠标即响应。只有菜单时，左右键都打开菜单。同时有点击回调时，左键执行回调，右键或按住 Control 点击打开菜单。没有菜单时后两种操作无效。
- 打开时读取一次菜单，返回空列表则不弹出。原生菜单使用 `MenuEntry` 的文字、勾选、可用性和动作，忽略自绘样式。子菜单只支持一层。更换菜单函数或关闭托盘会撤销本次菜单。动作仅在本次菜单中有效，业务目标可能变化时仍需在动作内按稳定身份重新核对。
- 菜单跟踪时 AppKit 运行嵌套事件循环。后台任务可用 `MainLoop.post` 更新标题。避免在主线程等待后台操作。

## 关窗隐藏和退出

以下用 MarkI 的[后台窗口](background-window.md)接入，自管窗口的宿主换成自己的显示、激活和退出操作即可。普通关窗可以隐藏，应用退出和系统结束会话仍走正常的关闭确认。确认关闭后再移除托盘，避免退出被取消后失去入口。

```kotlin
fun showTransfers() = window.activate()

fun quit() = window.requestClose(CloseReason.QUIT)

override fun mayClose(reason: CloseReason): Boolean {
    if (reason == CloseReason.WINDOW && tray.isActive) {
        window.hide()
        return false
    }
    return confirmClose(reason)
}

override fun closed() {
    tray.close()
}
```

## 检查完整流程

[探针](../checks/consumer/src/macosArm64Main/kotlin/consumer/TransferProbe.kt)用真实窗口、状态栏图标和菜单依次关窗隐藏、在后台继续工作、从菜单唤回、从菜单退出。第一次用鼠标右键事件打开菜单，并确认菜单关闭后回到主事件循环，第二次走读屏使用的按下操作。需手动运行，期间不要点击鼠标，否则菜单会提前关闭。

```sh
./gradlew -p checks/consumer linkDebugExecutableMacosArm64
checks/consumer/build/bin/macosArm64/debugExecutable/Consumer.kexe --transfer-probe
```
