<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# TextArea · 多行输入

多行原生编辑器。rows 指定自然高度的行数。回车换行，⌘/Ctrl+回车提交，Tab 移动焦点，Esc 结束编辑。

```kotlin
fun Ui.textArea(field: TextField, rows: Int = 4, size: Size = Size.Natural)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `field` | `TextField` | 必填 |
| `rows` | `Int` | `4` |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleTextArea(message: TextField) {
    textArea(message, rows = 4)
}
```

在窗口工厂中创建 TextField("message", "消息", multiline = true, onSubmit = send)。

```sh
./marki preview TextArea
./marki inspect TextArea --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Inputs.kt#L20) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L430) · [组件索引](README.md) · [接入指南](../README.md)
