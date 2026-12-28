<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Observe · 可观察状态

将 stateOf 创建的值交给声明块。直接读取 value 或使用 by 委托也会自动跟踪。

```kotlin
fun <T> Ui.observe(state: ObservableState<T>, content: Ui.(T) -> Unit)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `state` | `ObservableState<T>` | 必填 |
| `content` | `Ui.(T) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleObserve(count: ObservableState<Int>) {
    observe(count) { current ->
        text("value", "共 $current 份")
        button("add", "增加") { count.value++ }
    }
}
```

在声明块外用 stateOf(0) 创建状态。只在事件中赋值。读取 value 或 by 委托也会建立订阅。

```sh
./marki preview Observe
./marki inspect Observe --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Observe.kt#L149) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L174) · [组件索引](README.md) · [接入指南](../README.md)
