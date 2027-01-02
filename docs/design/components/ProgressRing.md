<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# ProgressRing · 环形进度

从顶部顺时针绘制进度。value 为 0 到 1，越界时截到端点，非有限值会抛出 IllegalArgumentException。null 表示总量未知。减少动效时显示静止弧线。

```kotlin
fun Ui.progressRing(
    id: String, name: String, value: Double?, valueText: String? = null, subject: String? = null,
    size: Size = Size.Natural,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `value` | `Double?` | 必填 |
| `valueText` | `String?` | `null` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleProgressRing() {
    row("progress") {
        progressRing("waiting", "等待接收", null)
        progressRing("received", "接收照片", 0.75)
    }
}
```

不要用零代替未知总量。启用减少动效后未知进度保持静止。

```sh
./marki preview ProgressRing
./marki inspect ProgressRing --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Progress.kt#L14) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L454) · [组件索引](README.md) · [接入指南](../README.md)
