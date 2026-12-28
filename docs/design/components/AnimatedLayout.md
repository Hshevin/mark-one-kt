<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# AnimatedLayout · 布局过渡

在新旧排版矩形间平滑过渡。按当前宽度重新布局子控件，命中和读屏边界随之移动。

```kotlin
fun Ui.animatedLayout(
    id: String, spec: MotionSpec = tween(), size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `spec` | `MotionSpec` | `tween()` |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleAnimatedLayout(wide: ObservableState<Boolean>) {
    animatedLayout("summary", size = Size(width = if (wide.value) 260.0 else 156.0)) {
        button("toggle", if (wide.value) "收窄" else "展开") { wide.value = !wide.value }
    }
}
```

子控件使用当前过渡宽度重新排版。要让相邻项也随宽度移动，可把 motion.value 的结果传入 Size。

```sh
./marki preview AnimatedLayout
./marki inspect AnimatedLayout --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Animated.kt#L40) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L188) · [组件索引](README.md) · [接入指南](../README.md)
