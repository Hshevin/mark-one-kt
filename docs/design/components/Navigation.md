<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Navigation · 导航与详情

用稳定键连接导航列表与详情，宽窗分栏，窄窗依次排列。选中项和数据由调用方持有。

```kotlin
fun <T : Any> Ui.navigation(
    id: String, name: String, items: List<T>, key: StableKey<T>, selected: T?,
    label: (T) -> String, onSelect: (T) -> Unit, emptyText: String = DesignStrings.selectItem.text,
    sideWidth: Double = 224.0, stackBelow: Double = 620.0, size: Size = Size.Natural,
    detail: Ui.(T) -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `items` | `List<T>` | 必填 |
| `key` | `StableKey<T>` | 必填 |
| `selected` | `T?` | 必填 |
| `label` | `(T) -> String` | 必填 |
| `onSelect` | `(T) -> Unit` | 必填 |
| `emptyText` | `String` | `DesignStrings.selectItem.text` |
| `sideWidth` | `Double` | `224.0` |
| `stackBelow` | `Double` | `620.0` |
| `size` | `Size` | `Size.Natural` |
| `detail` | `Ui.(T) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleNavigation(
    books: List<Pair<String, String>>, selected: Pair<String, String>?, choose: (Pair<String, String>) -> Unit,
) {
    val key = StableKey<Pair<String, String>>("book") { it.first }
    navigation("library", "书架", books, key, selected, label = { it.second }, onSelect = choose) { item ->
        title("book", item.second)
    }
}
```

选择项和列表由宿主持有。详情自动跟随稳定键，使用同一局部名称即可。

```sh
./marki preview Navigation
./marki inspect Navigation --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Navigation.kt#L6) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L227) · [组件索引](README.md) · [接入指南](../README.md)
