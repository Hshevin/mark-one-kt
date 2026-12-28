<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# MasterDetail · 主从布局

宽窗显示两列，窄窗按声明顺序纵向堆叠。用稳定行 ID 保存选择。

```kotlin
fun masterDetail(
    id: String, sideWidth: Double = 224.0, stackBelow: Double = 620.0, size: Size = Size.Natural,
    master: Ui.() -> Unit, detail: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `sideWidth` | `Double` | `224.0` |
| `stackBelow` | `Double` | `620.0` |
| `size` | `Size` | `Size.Natural` |
| `master` | `Ui.() -> Unit` | 必填 |
| `detail` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleMasterDetail(id: String, name: String, open: (String) -> Unit) {
    masterDetail("documents", master = {
        text("category", "最近打开")
    }) {
        title("doc.name", name)
        button("open", "打开", subject = id) { open(id) }
    }
}
```

主从模板只管内容排布。切换对象时让操作的 subject 与当前项目一同变化。

```sh
./marki preview MasterDetail
./marki inspect MasterDetail --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L75) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L133) · [组件索引](README.md) · [接入指南](../README.md)
