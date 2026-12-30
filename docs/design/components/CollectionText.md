<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# CollectionText · 只读集合行

只读集合行。可分列绘制，读屏只描述一条完整名称。行不参与点击和焦点遍历，屏外相邻行只提供滚入操作。

```kotlin
fun Ui.collectionText(
    id: String, name: String, index: Int, hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize = { ControlSize(textWidth(name), theme.sizes.row, 0.0) },
    draw: ControlDraw.() -> Unit = { text(name) },
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `index` | `Int` | 必填 |
| `hint` | `String?` | `null` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `measure` | `ControlMeasure.() -> ControlSize` | `{ ControlSize(textWidth(name), theme.sizes.row, 0.0) }` |
| `draw` | `ControlDraw.() -> Unit` | `{ text(name) }` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleCollectionText() {
    val commands = listOf("确认" to "Enter", "取消" to "Esc")
    collection("commands", "快捷键", commands.size) {
        commands.forEachIndexed { index, (label, key) ->
            collectionText("key-$key", "$label，$key", index) {
                val half = bounds.w / 2
                text(label, Rect(0.0, 0.0, half, bounds.h))
                text(key, Rect(half, 0.0, half, bounds.h), theme.type.label)
            }
        }
    }
}
```

只读行用完整名称描述两列，不注册空点击动作。

```sh
./marki preview CollectionText
./marki inspect CollectionText --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Collection.kt#L46) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L338) · [组件索引](README.md) · [接入指南](../README.md)
