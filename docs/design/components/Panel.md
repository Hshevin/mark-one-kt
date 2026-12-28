<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Panel · 内容分组

带主题表面色与边框的列。嵌套时优先用普通 column 减少视觉层次。

```kotlin
fun panel(
    id: String, gap: Space = Space.MD, padding: Space = Space.LG, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `gap` | `Space` | `Space.MD` |
| `padding` | `Space` | `Space.LG` |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.examplePanel() {
    panel("profile") {
        title("profile.name", "个人资料", theme.type.heading)
        text("profile.status", "已同步")
    }
}
```

面板提供背景和边框，普通垂直分组请用 column。

```sh
./marki preview Panel
./marki inspect Panel --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L55) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L91) · [组件索引](README.md) · [接入指南](../README.md)
