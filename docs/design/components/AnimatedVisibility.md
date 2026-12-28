<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# AnimatedVisibility · 面板进出场

为整个控件组组合进出场。退出时仅保留末帧像素和布局位置，立即移除输入与读屏操作。

```kotlin
fun Ui.animatedVisibility(
    id: String, visible: Boolean, enter: MotionEffect = fadeIn(), exit: MotionEffect = fadeOut(),
    animateInitially: Boolean = false, size: Size = Size.Natural, subject: String? = null,
    content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `visible` | `Boolean` | 必填 |
| `enter` | `MotionEffect` | `fadeIn()` |
| `exit` | `MotionEffect` | `fadeOut()` |
| `animateInitially` | `Boolean` | `false` |
| `size` | `Size` | `Size.Natural` |
| `subject` | `String?` | `null` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleAnimatedVisibility(open: ObservableState<Boolean>, name: TextField) {
    switch("toggle", "个人设置", open.value) { open.value = it }
    animatedVisibility("profile", open.value, enter = fadeIn(200) + slideIn(16), exit = fadeOut(150)) {
        settingsPanel("settings", "个人设置") { textField(name) }
    }
}
```

由外部状态控制显示。隐藏时仍声明 animatedVisibility，退出期间不再调用内容。

```sh
./marki preview AnimatedVisibility
./marki inspect AnimatedVisibility --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Animated.kt#L6) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L182) · [组件索引](README.md) · [接入指南](../README.md)
