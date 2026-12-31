<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# CollectionRows · 按行框布局

按内容坐标放置可见行和相邻行，保留完整滚动高度。每个索引声明一个子项，rowBounds 可与视口和导航共用。

```kotlin
fun Ui.collectionRows(
    id: String, height: Double, rows: IntRange, rowBounds: (Int) -> Rect, row: Ui.(Int) -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `height` | `Double` | 必填 |
| `rows` | `IntRange` | 必填 |
| `rowBounds` | `(Int) -> Rect` | 必填 |
| `row` | `Ui.(Int) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleCollectionRows(scroll: ScrollState, open: (Int) -> Unit) {
    scrollArea("notes", "批注", scroll) { view ->
        val box = { i: Int -> Rect(0.0, i * 56.0, view.width, 52.0) }
        val keys = CollectionNavigation(52.0, rowBounds = box) { CollectionTarget("note-$it") }
        navigableCollection("comments", "批注列表", 500, keys) {
            collectionRows("rows", 28000.0, view.rows(500, 1, box), box) { i ->
                val title = "第 ${i + 1} 条批注"
                collectionItem("note-$i", title, i, hit = box(i).copy(y = 0.0, h = 40.0),
                    onPress = { open(i) }, custom = { row -> label(title, row, color = theme.palette.text) })
            }
        }
    }
}
```

复用同一份行框。custom 可以使用宿主的 Scene，命中区域可与整行绘制范围不同。

```sh
./marki preview CollectionRows
./marki inspect CollectionRows --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/CollectionRows.kt#L6) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L415) · [组件索引](README.md) · [接入指南](../README.md)
