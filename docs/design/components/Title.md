<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Title · 标题

标题保留完整的读屏名称。可收缩标题默认允许尾部省略。

```kotlin
fun Ui.title(
    id: String, value: String, style: TextStyle = theme.type.title,
    overflow: Overflow = Overflow.ELLIPSIS, size: Size = Size.Natural,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `value` | `String` | 必填 |
| `style` | `TextStyle` | `theme.type.title` |
| `overflow` | `Overflow` | `Overflow.ELLIPSIS` |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleTitle(name: String) {
    title("page", name, overflow = Overflow.WRAP)
}
```

长标题的完整值会保留在语义中。必须显示全文时用 WRAP。

```sh
./marki preview Title
./marki inspect Title --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Text.kt#L13) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L64) · [组件索引](README.md) · [接入指南](../README.md)
