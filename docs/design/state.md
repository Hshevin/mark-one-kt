# 可观察状态

希望各组控件独立更新时，参见[复用独立声明区域](regions.md)。给 `region` 指定稳定 ID 和外部输入，就可以跳过未变区域的声明和排版。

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
- `DesignSystem.content` 和带宿主的 `UiState.paint` 自动记录本次实际读取的状态。一次成功声明替换旧的依赖。上例关闭开关后就不再订阅数量。不同窗口可以共用同一个状态，每个 Surface 在同一轮事件最多排入一次状态刷新。命中布局会立即标记为过期。
- 声明、测量、预布局和绘制可重复执行。这里只读取状态。写入会报错。事件回调里读取值不会建立订阅。无宿主的预览不订阅。普通变量仍然可用，修改后仍可主动调用 `window.invalidate()`。
- 自定义 Scene 可在声明块外创建 `val reads = UiObservation(window)`，每次以 `reads.observe { ... }` 包住该区域的声明和绘制。每个区域用自己的实例。移除区域时调用 `reads.clear()` 或相应的 `ui.clear()`。关窗自动解除订阅，已排队的更新会被丢弃。回调抛错时保留上次成功订阅。
