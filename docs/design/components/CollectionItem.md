<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# CollectionItem · 集合项

index 是全局零基索引。hit 是行内局部命中框。custom 在整行的 Scene 中自绘并可注册子操作，draw 只绘制。声明可见行和相邻行以支持读屏滚动。

```kotlin
fun Ui.collectionItem(
    id: String, name: String, index: Int, enabled: Boolean = true, selected: Boolean = false,
    hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize = { ControlSize(0.0, 0.0) }, onPress: ControlAction.() -> Unit,
    onKey: (ControlAction.(Key) -> Boolean)? = null, onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    hit: Rect? = null, custom: (Scene.(Rect) -> Unit)? = null, draw: ControlDraw.() -> Unit = {},
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `index` | `Int` | 必填 |
| `enabled` | `Boolean` | `true` |
| `selected` | `Boolean` | `false` |
| `hint` | `String?` | `null` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `measure` | `ControlMeasure.() -> ControlSize` | `{ ControlSize(0.0, 0.0) }` |
| `onPress` | `ControlAction.() -> Unit` | 必填 |
| `onKey` | `(ControlAction.(Key) -> Boolean)?` | `null` |
| `onWheel` | `((dx: Double, dy: Double) -> Boolean)?` | `null` |
| `hit` | `Rect?` | `null` |
| `custom` | `(Scene.(Rect) -> Unit)?` | `null` |
| `draw` | `ControlDraw.() -> Unit` | `{}` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleCollectionItem(selected: String, select: (String) -> Unit) {
    val formats = listOf("PNG", "JPEG", "WebP")
    collection("formats", "图像格式", formats.size) {
        formats.forEachIndexed { index, format ->
            collectionItem("format-$format", format, index, selected = selected == format,
                measure = { ControlSize(180.0, theme.sizes.row, 80.0) }, onPress = { select(format) }) {
                val paint = buttonPaint()
                val fill = paint.fill ?: background
                panel(bounds, fill, paint.focus ?: paint.border)
                text(format, color = paint.ink, on = fill, center = true)
            }
        }
    }
}
```

用业务键保持控件身份，index 是当前顺序中的位置，从零开始。

```sh
./marki preview CollectionItem
./marki inspect CollectionItem --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Collection.kt#L35) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L322) · [组件索引](README.md) · [接入指南](../README.md)
