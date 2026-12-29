<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Layout · 自定义布局

按自定义策略测量并放置真实子控件。坐标相对容器，内容、命中和读屏范围一起裁剪。

```kotlin
fun Ui.layout(
    id: String, policy: LayoutPolicy, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `policy` | `LayoutPolicy` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleLayout() {
    val centered = LayoutPolicy { scope ->
        val w = minOf(scope.width, scope.preferredWidth(0))
        val h = scope.measure(0, w)
        LayoutResult(h) { place(0, (width - w) / 2, 0.0) }
    }
    layout("center", centered) { title("heading", "居中的子项") }
}
```

每一轮对每个直接子项测量和放置一次。只保留计算结果，不跨回调保存 scope。

```sh
./marki preview Layout
./marki inspect Layout --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/LayoutPolicy.kt#L114) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L250) · [组件索引](README.md) · [接入指南](../README.md)
