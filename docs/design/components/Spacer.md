<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Spacer · 弹性空白

沿父容器主轴按权重分掉剩余空间。固定留白用 gap 或 padding。

```kotlin
fun spacer(weight: Double = 1.0)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `weight` | `Double` | `1.0` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleSpacer(sync: () -> Unit) {
    row("sync.row") {
        text("sync.state", "在线")
        spacer()
        button("sync", "同步", action = sync)
    }
}
```

弹性空白需要父容器有剩余空间。固定留白选 gap 和 padding。

```sh
./marki preview Spacer
./marki inspect Spacer --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L48) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L84) · [组件索引](README.md) · [接入指南](../README.md)
