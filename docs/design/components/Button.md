<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Button · 按钮

普通操作默认次按钮。主要操作用 PRIMARY，破坏性操作用 DANGER 并传 subject 绑定目标。

```kotlin
fun Ui.button(
    id: String, label: String, style: ButtonStyle = ButtonStyle.SECONDARY, enabled: Boolean = true,
    selected: Boolean = false, icon: Icon? = null, hint: String? = null, subject: String? = null,
    size: Size = Size.Natural, action: () -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `label` | `String` | 必填 |
| `style` | `ButtonStyle` | `ButtonStyle.SECONDARY` |
| `enabled` | `Boolean` | `true` |
| `selected` | `Boolean` | `false` |
| `icon` | `Icon?` | `null` |
| `hint` | `String?` | `null` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `action` | `() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleButton(save: () -> Unit) {
    button("save", "保存", ButtonStyle.PRIMARY, action = save)
}
```

不要用选中状态表达主要操作。删除等操作应设置 subject 并在回调中再次核对目标。

```sh
./marki preview Button
./marki inspect Button --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Buttons.kt#L50) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L24) · [组件索引](README.md) · [接入指南](../README.md)
