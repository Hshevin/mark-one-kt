<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# IconButton · 图标按钮

纯图标操作必须有可读名称，默认也将名称用作悬停提示。

```kotlin
fun Ui.iconButton(
    id: String, icon: Icon, name: String, style: ButtonStyle = ButtonStyle.QUIET, enabled: Boolean = true,
    selected: Boolean = false, hint: String? = name, subject: String? = null, size: Size = Size.Natural,
    action: () -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `icon` | `Icon` | 必填 |
| `name` | `String` | 必填 |
| `style` | `ButtonStyle` | `ButtonStyle.QUIET` |
| `enabled` | `Boolean` | `true` |
| `selected` | `Boolean` | `false` |
| `hint` | `String?` | `name` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `action` | `() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleIconButton(back: () -> Unit) {
    iconButton("back", Icon.BACK, "返回文件列表", action = back)
}
```

不要让读屏只读出图标或资源 ID。name 描述点击后会发生什么。

```sh
./marki preview IconButton
./marki inspect IconButton --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Buttons.kt#L13) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L29) · [组件索引](README.md) · [接入指南](../README.md)
