<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Tree · 树形控件

按层级缩进首列的虚拟树。左右键展开或返回父项，筛选保留匹配路径，支持多列与原生编辑。

```kotlin
fun <T : Any> Ui.tree(
    id: String, name: String, model: DataModel<T>, size: Size = Size(minHeight = theme.sizes.row * 3, weight = 1.0),
    showHeader: Boolean = model.columns.size != 1, emptyText: String = DesignStrings.noData.text, onActivate: ((T) -> Unit)? = null,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `model` | `DataModel<T>` | 必填 |
| `size` | `Size` | `Size(minHeight = theme.sizes.row * 3, weight = 1.0)` |
| `showHeader` | `Boolean` | `model.columns.size != 1` |
| `emptyText` | `String` | `DesignStrings.noData.text` |
| `onActivate` | `((T) -> Unit)?` | `null` |

[数据模型、原生编辑与大数据示例](../data.md)

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleTree(folders: DataModel<Triple<String, String?, String>>) {
    tree("archive", "项目档案", folders, showHeader = true)
}
```

在声明块外给 DataModel 传 parent，根项的父键为 null。子项键在整棵树内唯一，收起时才能正确保留身份。

```sh
./marki preview Tree
./marki inspect Tree --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/DataControls.kt#L12) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L158) · [组件索引](README.md) · [接入指南](../README.md)
