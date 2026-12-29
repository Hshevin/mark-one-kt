<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Switch · 开关

开关使用 CHECK_BOX 语义。checked 由宿主提供，回调只提交下一值。

```kotlin
fun Ui.switch(
    id: String, label: String, checked: Boolean, enabled: Boolean = true, subject: String? = null,
    size: Size = Size.Natural, onChange: (Boolean) -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `label` | `String` | 必填 |
| `checked` | `Boolean` | 必填 |
| `enabled` | `Boolean` | `true` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `onChange` | `(Boolean) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleSwitch(enabled: Boolean, update: (Boolean) -> Unit) {
    switch("auto", "自动保存", enabled, onChange = update)
}
```

不要在声明块中修改业务值。用 onChange 接收下一值。

```sh
./marki preview Switch
./marki inspect Switch --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Buttons.kt#L102) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L34) · [组件索引](README.md) · [接入指南](../README.md)
