<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Region · 局部更新

按稳定 ID 复用纵向子树。块内直接读取 stateOf。普通参数、动作和状态对象的替换放入不可变的 inputs，没有时传 Unit。

```kotlin
fun Ui.region(
    id: String, inputs: Any?, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `inputs` | `Any?` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleRegion(reports: ObservableState<Int>, invoices: ObservableState<Int>) {
    val height = Size(height = theme.sizes.row)
    region("report", inputs = reports, size = height) {
        button("add", "报告 · ${reports.value} 份 · 增加一份") { reports.value++ }
    }
    region("invoice", inputs = invoices, size = height) {
        button("add", "发票 · ${invoices.value} 份 · 增加一份") { invoices.value++ }
    }
}
```

在声明块外分别创建两个 stateOf(1)。inputs 用来识别状态对象是否被替换。

```sh
./marki preview Region
./marki inspect Region --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Region.kt#L8) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L163) · [组件索引](README.md) · [接入指南](../README.md)
