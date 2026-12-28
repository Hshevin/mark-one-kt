<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Column · 列

从上到下排列，默认撑满可用宽度。用 align 指定短内容的水平位置。

```kotlin
fun column(
    id: String, gap: Space = Space.MD, padding: Space = Space.NONE,
    align: Align = Align.STRETCH, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `gap` | `Space` | `Space.MD` |
| `padding` | `Space` | `Space.NONE` |
| `align` | `Align` | `Align.STRETCH` |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleColumn() {
    column("about", gap = Space.SM, padding = Space.MD) {
        title("name", "关于")
        text("version", "开发版", tone = Tone.MUTED)
    }
}
```

让列根据内容计算高度。避免给会换行的正文固定高度。

```sh
./marki preview Column
./marki inspect Column --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L49) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L83) · [组件索引](README.md) · [接入指南](../README.md)
