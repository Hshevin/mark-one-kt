<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# AnchoredPopup · 锚定浮层

在当前页面的锚点旁展示可滚动内容。anchor 相对页面视口，支持零面积的点。actions 固定在标题与关闭按钮之间。点击外侧或按 Esc 请求关闭。

```kotlin
fun Ui.anchoredPopup(
    id: String, open: Boolean, title: String, anchor: Rect, width: Double = 340.0,
    maxHeight: Double = 444.0, subject: String? = null, initialFocus: TextField? = null,
    restoreFocus: TextField? = null, actions: Ui.() -> Unit = {}, onDismiss: () -> Unit, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `open` | `Boolean` | 必填 |
| `title` | `String` | 必填 |
| `anchor` | `Rect` | 必填 |
| `width` | `Double` | `340.0` |
| `maxHeight` | `Double` | `444.0` |
| `subject` | `String?` | `null` |
| `initialFocus` | `TextField?` | `null` |
| `restoreFocus` | `TextField?` | `null` |
| `actions` | `Ui.() -> Unit` | `{}` |
| `onDismiss` | `() -> Unit` | 必填 |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleAnchoredPopup(open: Boolean, anchor: Rect, note: String, copy: (String) -> Unit, dismiss: () -> Unit) {
    anchoredPopup("comment", open, "批注", anchor,
        actions = { button("copy", "复制", ButtonStyle.QUIET) { copy(note) } },
        onDismiss = dismiss) {
        text("words", note)
    }
}
```

anchor 使用当前页面视口坐标。批注与聚焦的字段都由应用持有。

```sh
./marki preview AnchoredPopup
./marki inspect AnchoredPopup --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/AnchoredPopup.kt#L6) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L406) · [组件索引](README.md) · [接入指南](../README.md)
