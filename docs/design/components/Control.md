<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Control · 自定义控件

自定义可操作控件。按分配宽度测高，在局部坐标绘制，点击、回车、空格和读屏使用同一个 onPress。

```kotlin
fun Ui.control(
    id: String, name: String, role: Role = Role.BUTTON, enabled: Boolean = true, selected: Boolean = false,
    hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize, onPress: ControlAction.() -> Unit,
    onKey: (ControlAction.(Key) -> Boolean)? = null, onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    draw: ControlDraw.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `role` | `Role` | `Role.BUTTON` |
| `enabled` | `Boolean` | `true` |
| `selected` | `Boolean` | `false` |
| `hint` | `String?` | `null` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `measure` | `ControlMeasure.() -> ControlSize` | 必填 |
| `onPress` | `ControlAction.() -> Unit` | 必填 |
| `onKey` | `(ControlAction.(Key) -> Boolean)?` | `null` |
| `onWheel` | `((dx: Double, dy: Double) -> Boolean)?` | `null` |
| `draw` | `ControlDraw.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleControl(label: String, choose: () -> Unit) {
    control("choose", label, measure = {
        val w = textWidth(label) + theme.space.lg * 2
        ControlSize(w, theme.sizes.control, minOf(w, 72.0))
    }, onPress = { choose() }) {
        val ink = theme.palette.button(ButtonStyle.SECONDARY, state)
        val paper = ink.fill ?: background
        panel(bounds, paper, ink.focus ?: ink.border)
        text(label, bounds.outset(-4.0), color = ink.ink, on = paper, center = true)
    }
}
```

返回自然宽度和最小宽度。收到实际 width 时根据该宽度返回所需高度。

```sh
./marki preview Control
./marki inspect Control --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Control.kt#L137) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L255) · [组件索引](README.md) · [接入指南](../README.md)
