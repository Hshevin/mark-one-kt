<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Badge · 状态标签

只读状态标签。用非空文字说明状态，图标和颜色只作补充。

```kotlin
fun Ui.badge(
    id: String, text: String, tone: BadgeTone = BadgeTone.NEUTRAL, icon: Icon? = null,
    size: Size = Size.Natural,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `text` | `String` | 必填 |
| `tone` | `BadgeTone` | `BadgeTone.NEUTRAL` |
| `icon` | `Icon?` | `null` |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleBadge() {
    badge("failed", "发送失败", BadgeTone.DANGER, Icon.WARNING)
}
```

必须用单行文字表达状态，不能只靠红色或警告图标。

```sh
./marki preview Badge
./marki inspect Badge --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Badge.kt#L8) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L462) · [组件索引](README.md) · [接入指南](../README.md)
