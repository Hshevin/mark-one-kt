<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# DocumentTabs · 文档标签栏

显示文档和关闭操作。窄窗列出当前文档和全部文档菜单。方向键移动焦点，空格选择，拖动时 onMove 报告目标索引，取消时回报原索引。onDrag 报告拖动位置，结束时在 onDrop 前传回 null。drawTab 只绘制，关闭按钮隐藏时仍可用键盘和读屏操作。

```kotlin
fun Ui.documentTabs(
    id: String, name: String, tabs: DocumentTabs, size: Size = Size.Natural,
    onSelect: (String) -> Unit, onClose: (String) -> Unit, onDrop: ((DocumentDrop) -> Unit)? = null,
    onMove: ((id: String, index: Int) -> Unit)? = null,
    onDrag: ((DocumentDrop?) -> Unit)? = null,
    drawTab: (ControlDraw.(DocumentTab, DocumentTabClose?) -> Unit)? = null,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `name` | `String` | 必填 |
| `tabs` | `DocumentTabs` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `onSelect` | `(String) -> Unit` | 必填 |
| `onClose` | `(String) -> Unit` | 必填 |
| `onDrop` | `((DocumentDrop) -> Unit)?` | `null` |
| `onMove` | `((id: String, index: Int) -> Unit)?` | `null` |
| `onDrag` | `((DocumentDrop?) -> Unit)?` | `null` |
| `drawTab` | `(ControlDraw.(DocumentTab, DocumentTabClose?) -> Unit)?` | `null` |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleDocumentTabs(tabs: DocumentTabs, select: (String) -> Unit, close: (String) -> Unit,
    move: (String, Int) -> Unit, drop: (DocumentDrop) -> Unit, drag: (DocumentDrop?) -> Unit) {
    documentTabs("documents", "全部文档", tabs, onSelect = select, onClose = close, onMove = move,
        onDrop = drop, onDrag = drag)
}
```

原生标题栏与声明共用同一个快照。宿主在处理拖放前重新核对源文档与目标。

```sh
./marki preview DocumentTabs
./marki inspect DocumentTabs --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/DocumentTabs.kt#L7) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L399) · [组件索引](README.md) · [接入指南](../README.md)
