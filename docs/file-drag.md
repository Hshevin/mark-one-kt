# 文件拖放

在独立窗口用 [fileDropTarget](design/components/FileDropTarget.md) 包裹卡片。保留一个可用键盘、读屏操作的选择文件按钮。包装本身不增加读屏节点或 Tab 停靠点。

```kotlin
fun Ui.deviceCard(key: String, online: Boolean, choose: (String) -> Unit,
                  sendIfOnline: (String, List<String>) -> Boolean) {
    fileDropTarget("device", enabled = online, subject = key,
        onDrop = { files -> sendIfOnline(key, files) }) { over ->
        panel("card") {
            button("pick", if (over) "松开以发送" else "选择文件",
                if (over) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                enabled = online, subject = key) { choose(key) }
        }
    }
}
```

多个卡片用 `keyed` 或 `idScope` 区分 ID。用稳定的业务键作为 `subject`。列表更新后让窗口失效，投放时再核实设备仍在线。悬停只改变当前卡片的颜色和提示，保持布局尺寸不变。回调在 UI 线程运行，排队成功后返回 true，实际传输放在后台。

## 命中和整窗回退

- macOS 只解析一次本次进入的本地文件 URL。坐标以内容区左上角为原点，单位为逻辑点。最内层可用目标优先，禁用时可落到外层。滚动裁剪、模态对话框和菜单按当前输入层命中。没有边缘自动滚动。
- 没有目标且未被模态层遮挡时，整窗 `FileWindowContent` 接管。进入调用 `fileDragEntered(paths, at)`，默认委托给 `fileDragMoved(paths, at)`。移动返回 false 即显示不可投放。离开整窗接收区、取消或投放结束时用 `fileDragExited()` 清理。投放调用 `dropFiles(paths, at)`，默认转给 `openFiles(paths)`。Finder 的打开请求直接调用 `openFiles`。旧实现不需要修改。
- 已命中目标的 `onDrop` 返回 false 即拒绝，不再尝试其他接收方。指针不动时目标消失、换人或被遮挡也会拒绝，避免误发。显式设置 `acceptsOwnFileDrags = true` 才能接收本窗口拖出的文件。
- Windows 与 GTK 只在松手时按位置投放，没有悬停通知。嵌入视图继续由宿主登记系统拖入。可调用 `surface.fileDrag(paths, at)` 处理进入和移动，松手用 `surface.dropFiles(paths, at)`，离开或取消用 `surface.fileDragExited()`。宿主负责验证本地路径和复制操作。

用 `./marki preview FileDropTarget` 试用两张设备卡片。用 `./marki screenshot FileDropTarget --state hover --target tablet` 检查悬停提示。

## 从 macOS 拖出

[文件拖出示例](design/components/FileDragSource.md)把文件行包在 `fileDragSource` 中。主键单击并移动至少 5 个逻辑点后，框架按按下位置重新查找源行，核对 ID 和 `subject`，再调用 `paths`。普通点击、双击和滚轮保留原行为。文本框、滑块等已有拖动手势的子控件优先。系统接手后，原指针手势会收到取消，抬起不会触发按钮。

```kotlin
fun Ui.receivedFile(path: String, name: String, open: () -> Unit, copied: () -> Unit) {
    fileDragSource("received", paths = { listOf(path) }, subject = path,
        onEnd = { accepted -> if (accepted) copied() }) {
        button("open", name, subject = path, action = open)
    }
}
```

自管手势时，在 `SurfaceContent.drag` 内调用 `window.startFileDrag(paths, image, ended)`，嵌入的 `MacView` 用 `surface.startFileDrag`。必须处于主键拖动事件中。默认显示系统图标，多项叠加数量。传入的 `RasterImage` 只在启动时借用，所有权仍属于应用。

仅支持已存在的本地绝对路径，整批以文件 URL 交给系统，只允许复制。没有文件承诺或下载等待。路径无效、手势不可用或平台不支持时返回 false，不触发结束回调。启动成功后，结束回调的 true 表示目的端接受了复制，不能据此删除源文件。取消时回调 false。行被移除后仍可能回调，更新业务状态前核对身份。窗口关闭或视图分离后丢弃结果。Windows 和 Linux 的启动方法返回 false。

运行 `./marki preview FileDropTarget`，把文件拖到卡片或点按钮选择。下方的文件行可将选中的第一个文件拖出。示例不会发送网络请求。
