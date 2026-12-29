<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# ColorPicker · 颜色选择器

可嵌入的 RGBA 选择器。状态保存在声明块外，确认后读取 value，取消还原草稿。

```kotlin
fun Ui.colorPicker(id: String, picker: ColorPickerState, size: Size = Size.Natural)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `picker` | `ColorPickerState` | 必填 |
| `size` | `Size` | `Size.Natural` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleColorPicker(picker: ColorPickerState) {
    colorPicker("color", picker)
}
```

在声明块外创建 ColorPickerState。预览只修改草稿，确认后再应用 value。

```sh
./marki preview ColorPicker
./marki inspect ColorPicker --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/ColorPicker.kt#L18) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L240) · [组件索引](README.md) · [接入指南](../README.md)
