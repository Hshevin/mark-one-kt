<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# ProgressBar · 进度条

水平进度条。value 为 0 到 1，越界时截到端点，非有限值会抛出 IllegalArgumentException。null 表示总量未知。valueText 可提供读屏说明。

```kotlin
fun Ui.progressBar(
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

fun Ui.exampleProgressBar(sent: ObservableState<Double>) {
    region("transfer", sent, Size(height = 6.0)) {
        progressBar("send", "发送照片", sent.value / 40.0, "${sent.value} MB / 40 MB", subject = "photos")
    }
}
```

总量未知时传 null。高频更新时将每项放在独立 region 内，只在块内读取该项的状态。

```sh
./marki preview ProgressBar
./marki inspect ProgressBar --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Progress.kt#L8) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L447) · [组件索引](README.md) · [接入指南](../README.md)
