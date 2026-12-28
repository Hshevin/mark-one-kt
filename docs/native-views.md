# 在 MarkI 中承载原生子视图

运行 `./marki preview NativeView`，试用真实的系统输入框。用 `./marki docs NativeView` 查询设计层签名。只需要常规文本编辑时，直接用 [textField](design/components/TextField.md) 可以沿用框架维护的选择、撤销与输入法。要嵌入应用已持有的原生组件，使用 [NativeViewHost](../src/commonMain/kotlin/io/github/hshevin/marki/NativeView.kt)。

网页可直接使用独立的 [marki-webview](../webview/README.md)。该模块在首次挂载时创建系统浏览器控件，未引入它的窗口继续使用原有依赖。

## 在窗口工厂创建宿主

下面的函数接收平台创建函数。将返回的内容交给 `runWindow`。每个业务对象持有自己的宿主，窗口和应用模型之间传递它时保持同一对象。不要在每次绘制时新建宿主。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun page(window: Window, create: (NativeViewParent) -> NativeView?): WindowContent {
    val note = NativeViewHost(create)
    val design = DesignSystem()
    val content = design.content(window) {
        column("main", padding = Space.LG) {
            nativeView("note", "备注", note, Size(height = 80.0)) { state ->
                when (state) {
                    NativeViewState.PREVIEW -> "备注预览"
                    NativeViewState.UNAVAILABLE -> "当前环境没有安装此控件"
                    else -> "备注暂不可用"
                }
            }
            button("focus", "编辑备注") { note.requestFocus() }
        }
    }
    return object : WindowContent by content {
        override fun closed() {
            content.closed()
            note.close()
        }
    }
}
```

自绘宿主在 `Surface.frame` 的 `surface.describe(scene, bounds)` 内调用 `scene.nativeView(id, name, host, area, subject)`。它返回本次绘制状态。未就绪、无原生父视图或截图时自行画替代内容，避免绘制隐藏的原生数据。使用 [Ui.nativeView](design/components/NativeView.md) 时框架会绘制替代文字和读屏状态。

## 写一个平台适配器

引擎和控件适配代码放在对应平台源码集。使用 `@OptIn(ExperimentalForeignApi::class)` 从 `parent.handle` 借用父容器，只在当前挂载期的 UI 线程操作。把控件放在容器内部的原点。父容器的移动、裁剪与销毁由框架管理。

| 平台 | 借用的父容器 | 子控件坐标 | 真实输入框参考实现 |
| --- | --- | --- | --- |
| macOS | 翻转的 NSView 指针 | 逻辑点，左上角为原点 | [NSTextField](../checks/design/native/macosArm64/Entry.kt) |
| Windows | 子 HWND | 用 `layout.density` 将完整逻辑尺寸换为物理像素 | [EDIT](../checks/design/native/mingwX64/Entry.kt) |
| Linux | GtkFixed 指针 | GTK 逻辑单位，直接使用宽高 | [GtkEntry](../checks/design/native/linuxX64/Entry.kt) |

`NativeView.layout` 收到完整宽高、密度和名称。视口裁掉左边一半时，子控件仍保留完整宽度。更新自身的布局和系统无障碍名称。通过 `visibility(false)` 暂停工作并拒绝输入，`visibility(true)` 恢复。播放器和异步控件可以在这里暂停与恢复。只对可聚焦的控件返回 `focusable = true`，在 `focus()` 里使用系统焦点接口。处理原生子视图主动取得焦点的通知时调用 `parent.didFocus()`，用 `parent.returnFocus()` 归还。键盘、撤销和组字交给原生子视图，嵌入窗口不要再把同一个按键转发给 MarkI。

在 `NativeView.close()` 中断开信号、取消任务并释放自己创建的控件。原生父窗口可能已经被系统销毁。异步回调应先回到 UI 线程，检查 `parent.attached` 和自身代次再操作。关闭后不保留指针。需要更新周围的 MarkI 控件时使用 `parent.invalidate()`。

## 身份、遮挡和切换

- 相同 Surface、限定后的 ID、`subject` 和宿主对象复用一次创建的子视图。重排和追随窗口密度变化只更新位置与布局。两处同时使用同一个宿主会报错。重复面板用 [keyed](design/identity.md)。
- 真实显示帧完成后才提交原生操作。离屏和没有宿主的预览使用 `PREVIEW`。输入预布局不创建、移动或销毁子控件。首次创建前可能显示 `ATTACHING`。创建函数返回 `null` 时进入 `UNAVAILABLE`，后续帧不会不断重试。可在事件中调用 `host.retry()`。
- 仅支持矩形裁剪。滚动、平移和尺寸过渡按实际布局定位。部分被独立浮层遮住、宿主覆盖、菜单或对话框出现时，保守隐藏相交子视图并归还焦点，防止系统窗口浮在弹窗上方。取消遮挡后恢复原实例。使用单独的宿主浮层时同步调用 `surface.cover(rect)` 或 `surface.overlay(...)`。
- 子视图不参与透明位图合成。缩放、旋转、半透明和非矩形路径裁剪时显示 `TRANSFORMED` 替代内容，回到正常姿态后恢复。退出画面只保留替代内容。完全不可见或移除声明会释放子控件。
- 面板换到另一个 Surface 或原生窗口时，旧实例先结束，新父容器重新调用创建函数。应用模型负责保留内容和需要恢复的选择。不要跨窗口转移原生指针、正在进行的组字或内部撤销栈。关闭旧窗口不会销毁目标窗口的新实例。宿主本身可在下次声明时重新挂载，调用 `host.close()` 后则永久关闭。

## 验证

[独立程序](../checks/design/src/commonMain/kotlin/starter/NativeStarter.kt) 同时使用原生输入和框架字段。构建方式见[设计系统](design/README.md)。运行 `MarkIStarter.kexe --native`，Windows 运行 `MarkIStarter.exe --native`。追加 `--smoke` 自动检查焦点、尺寸更新、弹窗、动效降级和关闭。Linux 可在 Xvfb 中运行 `checks/design/check-native-linux.sh`，脚本对独立窗口发送组字提交和取消，需安装 xdotool。Mac 的 [MacNativeViewTest](../src/macosArm64Test/kotlin/io/github/hshevin/marki/MacNativeViewTest.kt) 另用两个真实窗口验证换窗、裁剪和读屏子树。
