<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Custom · 自绘区域

在裁剪后的局部坐标绘制画布。内部的语义和命中由绘制者通过 Scene 注册。

```kotlin
fun custom(id: String, size: Size, draw: Scene.(Rect) -> Unit)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `size` | `Size` | 必填 |
| `draw` | `Scene.(Rect) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleCustom(open: () -> Unit) {
    val ink = theme.palette.accent
    custom("graph", Size(height = theme.sizes.row * 3)) { box ->
        segment(box.topLeft, box.center, ink)
        item("edge", box, "打开连线", role = Role.BUTTON, action = open)
    }
}
```

只在绘制回调里使用 Scene。自绘交互仍需名称、角色、稳定 ID 和键盘可执行的动作。

```sh
./marki preview Custom
./marki inspect Custom --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L98) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L143) · [组件索引](README.md) · [接入指南](../README.md)
