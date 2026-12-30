<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# ScrollArea · 独立滚动区

在页内建立纵向滚动区。按最终可用宽高声明内容，保留子项 ID。每个区域单独持有 ScrollState。只读宿主可转交 UiState.key 和 wheel 并主动重画。

```kotlin
fun Ui.scrollArea(
    id: String, name: String, scroll: ScrollState, size: Size = Size.Grow, content: Ui.(ScrollViewport) -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `scroll` | `ScrollState` | 必填 |
| `size` | `Size` | `Size.Grow` |
| `content` | `Ui.(ScrollViewport) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleScrollArea(left: ScrollState, right: ScrollState) {
    row("columns", align = Align.STRETCH, wrap = false, size = Size.Grow) {
        column("side", size = Size(width = 124.0)) {
            title("folders", "目录")
            scrollArea("left", "目录", left) {
                repeat(15) { i -> text("folder-$i", "第 ${i + 1} 章") }
            }
        }
        scrollArea("right", "正文", right) {
            repeat(60) { i -> text("paragraph-$i", "第 ${i + 1} 段") }
        }
    }
}
```

两栏各用一个持久的 ScrollState，列内标题放在滚动区上方。

```sh
./marki preview ScrollArea
./marki inspect ScrollArea --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/ScrollArea.kt#L51) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L352) · [组件索引](README.md) · [接入指南](../README.md)
