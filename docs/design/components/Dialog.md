<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Dialog · 编辑别名

在页面之上展示一个模态对话框。保留声明并切换 open，遮罩持续到退出动画结束。actions 固定在标题与关闭按钮之间。

```kotlin
fun Ui.dialog(
    id: String, open: Boolean, title: String, width: Double = 440.0, subject: String? = null,
    initialFocus: TextField? = null, restoreFocus: TextField? = null, dismissOnOutside: Boolean = false,
    enter: MotionEffect = fadeIn(160) + slideIn(12, tween(160)), exit: MotionEffect = fadeOut(120),
    actions: Ui.() -> Unit = {}, onDismiss: () -> Unit, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `open` | `Boolean` | 必填 |
| `title` | `String` | 必填 |
| `width` | `Double` | `440.0` |
| `subject` | `String?` | `null` |
| `initialFocus` | `TextField?` | `null` |
| `restoreFocus` | `TextField?` | `null` |
| `dismissOnOutside` | `Boolean` | `false` |
| `enter` | `MotionEffect` | `fadeIn(160) + slideIn(12, tween(160))` |
| `exit` | `MotionEffect` | `fadeOut(120)` |
| `actions` | `Ui.() -> Unit` | `{}` |
| `onDismiss` | `() -> Unit` | 必填 |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleDialog(open: ObservableState<Boolean>, name: TextField) {
    button("open", "编辑") { open.value = true }
    dialog("editor", open.value, "编辑资料", initialFocus = name, onDismiss = { open.value = false }) {
        textField(name)
        button("done", "完成") { open.value = false }
    }
}
```

打开时传入希望聚焦的同一个字段。关闭只修改调用方状态，遮罩和退出画面由框架维护。

```sh
./marki preview Dialog
./marki inspect Dialog --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Dialog.kt#L7) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L206) · [组件索引](README.md) · [接入指南](../README.md)
