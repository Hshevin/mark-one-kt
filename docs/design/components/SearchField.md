<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# SearchField · 搜索框

单行搜索框。跨帧保留 TextField，在 onChange 或 onSubmit 中处理业务。

```kotlin
fun Ui.searchField(field: TextField, size: Size = Size.Natural)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `field` | `TextField` | 必填 |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleSearchField(query: TextField) {
    searchField(query)
}
```

在窗口工厂中创建 TextField("query", "搜索文件")，重复绘制时不能重新创建字段。

```sh
./marki preview SearchField
./marki inspect SearchField --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Inputs.kt#L6) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L31) · [组件索引](README.md) · [接入指南](../README.md)
