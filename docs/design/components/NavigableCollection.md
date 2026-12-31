<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# NavigableCollection · 集合键盘导航

为列表或多列网格提供方向键、整行翻页和焦点揭示。只需声明可见行和相邻行，激活复用 collectionItem 的 onPress。嵌入宿主需开启 Surface.keyboardNavigation 并转交按键。

```kotlin
fun Ui.navigableCollection(
    id: String, name: String, count: Int, navigation: CollectionNavigation,
    size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `count` | `Int` | 必填 |
| `navigation` | `CollectionNavigation` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleNavigableCollection(files: List<String>, revision: Long, scroll: ScrollState, open: (String) -> Unit) {
    scrollArea("pane", "文件", scroll, Size(height = 240.0)) { viewport ->
        val rows = viewport.rows(files.size, 48.0, extra = 1)
        val nav = CollectionNavigation(48.0, revision = revision) { i -> CollectionTarget("file-${files[i]}") }
        navigableCollection("files", "文件", files.size, nav) {
            layout("rows", LayoutPolicy { m ->
                for (i in m.indices) m.measure(i, m.width)
                LayoutResult(files.size * 48.0) {
                    for (i in indices) place(i, 0.0, (rows.first + i) * 48.0)
                }
            }) {
                for (i in rows) {
                    val file = files[i]
                    collectionItem("file-$file", file, i, measure = { ControlSize(160.0, 48.0) },
                        onPress = { open(file) }) {
                        if (state.focused) panel(bounds, background, theme.palette.focus)
                        text(file)
                    }
                }
            }
        }
    }
}
```

仅声明可见行和相邻行，布局高度仍是完整集合的高度。排序或筛选变化时更新 revision。

```sh
./marki preview NavigableCollection
./marki inspect NavigableCollection --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/CollectionNavigation.kt#L116) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L367) · [组件索引](README.md) · [接入指南](../README.md)
