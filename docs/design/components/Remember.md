<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Remember · 局部状态

按所在作用域保留组件自己的状态。把 LocalKey 放在声明外，key 改变或组件移除时释放旧值。

```kotlin
fun <T : Any> Ui.remember(slot: LocalKey<T>, key: Any? = Unit, create: () -> T)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `slot` | `LocalKey<T>` | 必填 |
| `key` | `Any?` | `Unit` |
| `create` | `() -> T` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleRemember(recordId: String, expanded: LocalKey<ObservableState<Boolean>>) {
    val open = remember(expanded, key = recordId) { stateOf(false) }
    button("details", if (open.value) "收起" else "展开", subject = recordId) {
        open.value = !open.value
    }
    if (open.value) text("note", "仅在此记录挂载时保留")
}
```

LocalKey 在组件声明外创建一次。相同的键在不同记录和不同 UiState 中各有一份状态。

```sh
./marki preview Remember
./marki inspect Remember --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/LocalState.kt#L12) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L294) · [组件索引](README.md) · [接入指南](../README.md)
