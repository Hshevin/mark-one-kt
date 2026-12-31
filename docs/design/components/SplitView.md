<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# SplitView · 可调分栏

两栏共用扣除分隔条后的空间。拖动调用 onPreview，取消时传回原比例，松开、双击复位和键盘调节调用 onCommit。

```kotlin
fun Ui.splitView(
    id: String, name: String, ratio: Double, layout: SplitLayout = SplitLayout(),
    subject: String? = null, size: Size = Size.Grow,
    onPreview: (Double) -> Unit, onCommit: (Double) -> Unit,
    first: Ui.() -> Unit, second: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `ratio` | `Double` | 必填 |
| `layout` | `SplitLayout` | `SplitLayout()` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Grow` |
| `onPreview` | `(Double) -> Unit` | 必填 |
| `onCommit` | `(Double) -> Unit` | 必填 |
| `first` | `Ui.() -> Unit` | 必填 |
| `second` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleSplitView(ratio: Double, preview: (Double) -> Unit, save: (Double) -> Unit) {
    splitView("compare", "调整文档分栏", ratio, SplitLayout(minFirst = 96.0, minSecond = 96.0),
        onPreview = preview, onCommit = save,
        first = { title("title", "原文") }, second = { title("title", "译文") })
}
```

在声明外保留比例，预览只更新画面，提交时再保存。

```sh
./marki preview SplitView
./marki inspect SplitView --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/SplitView.kt#L39) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L392) · [组件索引](README.md) · [接入指南](../README.md)
