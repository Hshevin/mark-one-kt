<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# RangeControl · 拖动数值

自定义可拖动数值控件。按起始局部坐标预览，松开提交，Esc 取消。提供键盘与读屏调节。

```kotlin
fun Ui.rangeControl(
    id: String, name: String, input: RangeInput, enabled: Boolean = true, subject: String? = null,
    hint: String? = null, size: Size = Size.Natural, measure: ControlMeasure.() -> ControlSize,
    draw: ControlDraw.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `input` | `RangeInput` | 必填 |
| `enabled` | `Boolean` | `true` |
| `subject` | `String?` | `null` |
| `hint` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `measure` | `ControlMeasure.() -> ControlSize` | 必填 |
| `draw` | `ControlDraw.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleRangeControl(value: Double, change: (Double) -> Unit) {
    val input = RangeInput(
        ControlRange(0.0, 100.0, value, 1.0, Axis.HORIZONTAL),
        valueAt = { point, box -> kotlin.math.round(100 * point.x / box.w) },
        onChange = change,
    )
    rangeControl("brightness", "显示亮度", input, measure = {
        ControlSize(textWidth("显示亮度 100%") + 112, theme.sizes.row, 112.0)
    }) {
        val y = bounds.h - 5
        text("显示亮度 ${value.toInt()}%", bounds.copy(h = y - 2))
        fill(Rect(0.0, y, bounds.w, 4.0), theme.palette.divider)
        fill(Rect(0.0, y, bounds.w * value / 100, 4.0), theme.palette.accent)
    }
}
```

用控件内的原始局部坐标计算数值。拖动可越过裁剪区域，取消时默认恢复按下前的值。

```sh
./marki preview RangeControl
./marki inspect RangeControl --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Control.kt#L170) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L282) · [组件索引](README.md) · [接入指南](../README.md)
