<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Keyed · 稳定键

用类型明确的业务键标识重复内容。插入或调整顺序后仍绑定同一对象。

```kotlin
fun <T : Any> Ui.keyed(key: StableKey<T>, item: T, content: Ui.(T) -> Unit)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `key` | `StableKey<T>` | 必填 |
| `item` | `T` | 必填 |
| `content` | `Ui.(T) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleKeyed(records: List<Pair<String, String>>, open: (String) -> Unit) {
    val key = StableKey<Pair<String, String>>("record") { it.first }
    for (record in records) keyed(key, record) { item ->
        button("open", item.second, subject = item.first) { open(item.first) }
    }
}
```

使用不可变的业务键。下标和标题在重排或改名时会改变。

```sh
./marki preview Keyed
./marki inspect Keyed --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/IdScope.kt#L125) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L16) · [组件索引](README.md) · [接入指南](../README.md)
