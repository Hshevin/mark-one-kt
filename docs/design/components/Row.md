<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Row · 行

沿横向分配宽度，按子项最小宽度换行。关闭 wrap 前先检查窄窗。

```kotlin
fun row(
    id: String, gap: Space = Space.SM, padding: Space = Space.NONE,
    align: Align = Align.CENTER, wrap: Boolean = true, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `gap` | `Space` | `Space.SM` |
| `padding` | `Space` | `Space.NONE` |
| `align` | `Align` | `Align.CENTER` |
| `wrap` | `Boolean` | `true` |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleRow(close: () -> Unit) {
    row("actions", align = Align.CENTER) {
        title("name", "文档", theme.type.heading)
        spacer()
        button("close", "关闭", action = close)
    }
}
```

gap 管相邻间距，align 管交叉轴。非必要不要关闭窄窗换行。

```sh
./marki preview Row
./marki inspect Row --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L47) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L74) · [组件索引](README.md) · [接入指南](../README.md)
