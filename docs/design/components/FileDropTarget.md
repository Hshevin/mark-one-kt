<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# FileDropTarget · 文件投放

包裹可接收文件的内容。目标可变时传稳定的 subject，投放前再次核对业务对象。

```kotlin
fun Ui.fileDropTarget(
    id: String, enabled: Boolean = true, subject: String? = null, size: Size = Size.Natural,
    onIncoming: ((IncomingFiles) -> Boolean)? = null,
    onDrop: (List<String>) -> Boolean, content: Ui.(over: Boolean) -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `enabled` | `Boolean` | `true` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `onIncoming` | `((IncomingFiles) -> Boolean)?` | `null` |
| `onDrop` | `(List<String>) -> Boolean` | 必填 |
| `content` | `Ui.(over: Boolean) -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleFileDropTarget(
    device: String, send: (String, List<String>) -> Boolean, choose: (String) -> Unit,
    receive: (String, IncomingFiles) -> Boolean,
) {
    fileDropTarget("device", subject = device, onIncoming = { receive(device, it) },
        onDrop = { paths -> send(device, paths) }) { over ->
        button("choose", if (over) "松开以发送" else "选择文件", subject = device) { choose(device) }
    }
}
```

使用设备的稳定标识。按钮为键盘和读屏用户提供相同操作。

```sh
./marki preview FileDropTarget
./marki inspect FileDropTarget --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/FileDropTarget.kt#L8) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L467) · [组件索引](README.md) · [接入指南](../README.md)
