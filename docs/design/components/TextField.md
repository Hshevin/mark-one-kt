<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# TextField · 单行输入

单行原生编辑器，支持只读和保密字段。密码在非编辑状态只绘制掩码。

```kotlin
fun Ui.textField(field: TextField, size: Size = Size.Natural)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `field` | `TextField` | 必填 |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleTextField(name: TextField) {
    textField(name, size = Size(maxWidth = theme.sizes.field))
}
```

不要把保密字段内容放进日志、标题、提示或自定义语义中。

```sh
./marki preview TextField
./marki inspect TextField --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Inputs.kt#L14) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L51) · [组件索引](README.md) · [接入指南](../README.md)
