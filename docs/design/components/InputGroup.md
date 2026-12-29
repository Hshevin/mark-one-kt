<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# InputGroup · 输入分组

按焦点或命中接收子项未处理的按键、字段命令和滚轮。返回 false 可传给外层，子项按无间距纵列排列。

```kotlin
fun Ui.inputGroup(
    id: String, size: Size = Size.Natural, onKey: ((Key) -> Boolean)? = null,
    onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    onFieldKey: ((TextField, Key) -> Boolean)? = null, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `onKey` | `((Key) -> Boolean)?` | `null` |
| `onWheel` | `((dx: Double, dy: Double) -> Boolean)?` | `null` |
| `onFieldKey` | `((TextField, Key) -> Boolean)?` | `null` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleInputGroup(query: TextField, search: (String) -> Unit) {
    inputGroup("find", onFieldKey = { field, key ->
        val submit = field === query && key.name == "enter" && !key.command && !key.shift && !key.alt && !key.control
        if (submit) search(query.text)
        submit
    }) { searchField(query) }
}
```

只接管本组单行编辑器的普通回车。其余命令保留系统和外层行为。

```sh
./marki preview InputGroup
./marki inspect InputGroup --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/InputGroup.kt#L24) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L273) · [组件索引](README.md) · [接入指南](../README.md)
