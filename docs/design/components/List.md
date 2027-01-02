<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# List · 虚拟列表

等高虚拟列表。按内容给行分配稳定 ID，不能用排序后可能改变的下标作身份。

```kotlin
fun Ui.list(
    id: String, name: String, count: Int, selected: Int = -1,
    size: Size = Size(height = theme.sizes.row * 5), row: (Int) -> ListRow,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `count` | `Int` | 必填 |
| `selected` | `Int` | `-1` |
| `size` | `Size` | `Size(height = theme.sizes.row * 5)` |
| `row` | `(Int) -> ListRow` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleList(files: List<Pair<String, String>>, selected: Int, open: (String) -> Unit) {
    list("files", "文件", files.size, selected) { index ->
        val (key, name) = files[index]
        ListRow("file.$key", name) { open(key) }
    }
}
```

行标识跟随对象。不要使用排序后可能指向其他对象的下标。

```sh
./marki preview List
./marki inspect List --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Inputs.kt#L110) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L56) · [组件索引](README.md) · [接入指南](../README.md)
