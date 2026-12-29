<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Table · 数据表格

固定表头、双向滚动的虚拟表格。选择跟随数据键，点可排序列切换顺序，按 F2 编辑。

```kotlin
fun <T : Any> Ui.table(
    id: String, name: String, model: DataModel<T>, size: Size = Size(minHeight = theme.sizes.row * 3, weight = 1.0),
    emptyText: String = DesignStrings.noData.text, onActivate: ((T) -> Unit)? = null,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `model` | `DataModel<T>` | 必填 |
| `size` | `Size` | `Size(minHeight = theme.sizes.row * 3, weight = 1.0)` |
| `emptyText` | `String` | `DesignStrings.noData.text` |
| `onActivate` | `((T) -> Unit)?` | `null` |

[数据模型、原生编辑与大数据示例](../data.md)

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleTable(documents: DataModel<Pair<String, String>>, query: TextField) {
    searchField(query)
    table("documents", "文档记录", documents, emptyText = "没有匹配的文档")
}
```

在窗口工厂创建模型和列。由文档键决定选择，排序后不保存旧下标。名称列的 edit 返回新值或 null 拒绝提交。

```sh
./marki preview Table
./marki inspect Table --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/DataControls.kt#L6) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L152) · [组件索引](README.md) · [接入指南](../README.md)
