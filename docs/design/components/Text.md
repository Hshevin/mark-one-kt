<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Text · 正文

正文按系统字体测量。允许省略的单行摘要需显式选择 ELLIPSIS。

```kotlin
fun Ui.text(
    id: String, value: String, style: TextStyle = theme.type.body, tone: Tone = Tone.NORMAL,
    overflow: Overflow = Overflow.WRAP, size: Size = Size.Natural,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `value` | `String` | 必填 |
| `style` | `TextStyle` | `theme.type.body` |
| `tone` | `Tone` | `Tone.NORMAL` |
| `overflow` | `Overflow` | `Overflow.WRAP` |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleText(path: String) {
    text("path", path, theme.type.caption.copy(italic = true), Tone.MUTED, Overflow.ELLIPSIS)
}
```

默认按空白和中日韩文字断行。长路径等不可拆分的摘要应显式声明省略。

```sh
./marki preview Text
./marki inspect Text --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Text.kt#L19) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L69) · [组件索引](README.md) · [接入指南](../README.md)
