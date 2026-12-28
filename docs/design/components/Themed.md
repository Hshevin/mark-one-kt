<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Themed · 局部主题

局部替换主题。只影响此块内的声明，跨深浅色时用 panel 同时提供背景。

```kotlin
fun themed(theme: Theme, content: Ui.() -> Unit)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `theme` | `Theme` | 必填 |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleThemed() {
    themed(Theme(dark = true).withDensity(Density.COMPACT)) {
        panel("example") { text("label", "深色预览") }
    }
}
```

改变深浅色时也给局部内容提供匹配的背景。不能通过替换旧 Scene 的 Colors 来换色。

```sh
./marki preview Themed
./marki inspect Themed --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L34) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L108) · [组件索引](README.md) · [接入指南](../README.md)
