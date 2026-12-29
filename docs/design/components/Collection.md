<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Collection · 自定义集合

为条目提供读屏集合和总数。子项按无间距纵列排列，可嵌套 layout。保留原有 ID 和页面滚动。

```kotlin
fun Ui.collection(
    id: String, name: String, count: Int, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `count` | `Int` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleCollection(files: List<Pair<String, String>>, open: (String) -> Unit) {
    collection("library", "文件", files.size) {
        row("thumbnails", gap = Space.SM) {
            files.forEachIndexed { index, (key, title) ->
                collectionItem("file-$key", title, index, subject = key,
                    measure = { ControlSize(180.0, 64.0, 120.0) }, onPress = { open(key) }) {
                    text(title, center = true)
                }
            }
        }
    }
}
```

对于部分加载的集合，count 传完整数量。仅声明可见行和需要读屏揭示的相邻行。

```sh
./marki preview Collection
./marki inspect Collection --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Collection.kt#L7) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L308) · [组件索引](README.md) · [接入指南](../README.md)
