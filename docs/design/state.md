# 可观察状态

为了在重排时保留一份搜索草稿或展开状态，可将 `stateOf` 或 `TextField` 放进 [remember](local-state.md)。文档和需要跨窗口共享的状态继续放在应用层。

希望各组控件独立更新时，参见[复用独立声明区域](regions.md)。给 `region` 指定稳定 ID 和外部输入，就可以跳过未变区域的声明和排版。

直接读取状态的旧写法也能缩小重画范围。独立窗口能复用上一帧时，会通过输入预布局比较新旧画面，连同事件里改变的普通标题一起更新。未划分区域的声明仍会执行，以便替换动作和重新采集依赖。若画面包含无法比较的图层、透明叠加或宿主没有保留像素，按全量重画。显式调用无参 `invalidate()` 始终请求全量。详见[局部重画](../surface-damage.md)。

需要自动刷新时，在窗口工厂里用 `stateOf` 创建状态。读取 `value`、使用 Kotlin 委托或 [observe](components/Observe.md) 都能建立订阅。把下面的代码保存成 `Counter.kt`，执行 `./marki preview --recipe Counter.kt`，也可以直接运行 `./marki preview Observe`。

```kotlin
package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun preview(): Ui.() -> Unit {
    var custom by stateOf(false)
    val count = stateOf(0)
    return {
        column("settings", padding = Space.LG) {
            switch("custom", "设置副本数量", custom) { custom = it }
            if (custom) observe(count) { number ->
                text("copies", "共 $number 份")
                button("add", "增加三份") { repeat(3) { count.value++ } }
                button("reset", "清零", enabled = number > 0) { count.value = 0 }
            }
        }
    }
}
```

## 更新与生命周期

- 在 UI 线程的事件、定时器或 `window.post { ... }` 中赋值。后台线程先准备好数据，再交回 UI 线程。使用不可变值，替换整个集合才能检测到变化。相等的值会跳过更新。
- 首次被观察的读取会暂时锁定当前线程，提交订阅后由观察者继续持有。后台线程对已绑定状态赋值会在比较、改值或通知窗口之前抛出 `IllegalStateException`。即使赋的是相同值也要切回界面线程。`UiObservation.observe` 和 `clear` 使用创建观察者的线程。
- 最后一个观察者撤下时释放线程归属。未绑定的值可以在后台创建、依次写入，再移交给界面。多个线程不要同时修改同一值。声明失败只释放本轮临时读取，原有订阅保持有效。跨线程传值请用 `window.post { rows.value = result }`，同步串行队列可能仍在调用线程运行。
- `DesignSystem.content` 和带宿主的 `UiState.paint` 自动记录本次实际读取的状态。一次成功声明替换旧的依赖。上例关闭开关后就不再订阅数量。不同窗口可以共用同一个状态，每个 Surface 在同一轮事件最多排入一次状态刷新。命中布局会立即标记为过期。
- 声明、测量、预布局和绘制可重复执行。这里只读取状态。写入会报错。事件回调里读取值不会建立订阅。无宿主的预览不订阅。普通变量仍然可用，修改后仍可主动调用 `window.invalidate()`。
- 自定义 Scene 可在声明块外创建 `val reads = UiObservation(window)`，每次以 `reads.observe { ... }` 包住该区域的声明和绘制。每个区域用自己的实例。移除区域时调用 `reads.clear()` 或相应的 `ui.clear()`。关窗自动解除订阅，已排队的更新会被丢弃。回调抛错时保留上次成功订阅。

## 页面轻提示

在窗口工厂中创建一个 `val notice = ToastState()`，在页面中持续声明一次 [toast("notice", notice)](components/Toast.md)。在 UI 线程的事件中调用 `notice.show("已复制到剪贴板")`，或传入操作和回调。带宿主的界面会自动重画。无宿主预览只展示当前内容。

```kotlin
fun Ui.sendPanel(notice: ToastState, send: () -> (() -> Unit)) {
    button("send", "发送") {
        val undo = send()
        notice.show("已发送给平板电脑", "撤销", durationMs = 10000, key = "send") {
            undo()
        }
    }
    toast("notice", notice)
}
```

- `show(message, actionLabel, durationMs, key, action)` 立即替换上一条。默认显示 3500 毫秒，有操作时为 8000 毫秒。操作名与回调一起提供。相同的字符串键保留状态节点身份，更新文字并重新计时。每次调用都会废止旧操作。操作先关闭当前提示再执行一次回调，回调可以显示下一条。也可以主动调用 `notice.dismiss()`。
- 提示显示在当前 `UiState` 视口底部。正在编辑的输入框若占用该位置，提示移到输入框上方，避免被系统编辑器盖住。悬停、按住操作按钮或聚焦按钮时暂停计时。提示以 `Role.STATUS` 发布，不移动焦点。F6 进入键盘导航，Tab 在页面控件后到达操作按钮，按空格或回车执行。页面外观和滚动位置不随提示改变。
- 同一页面的对话框、锚定浮层和菜单优先。它们打开时暂时隐藏提示、撤下操作并暂停倒计时，Esc 和焦点由当前浮层处理。模态遮罩退出后恢复剩余时间。移除声明、清理界面或关窗会取消计时并释放已显示提示的操作，重新挂载不会恢复旧提示。每个页面独立持有自己的 `ToastState`。
