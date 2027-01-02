<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# FileDragSource · 拖出文件

拖动超过阈值时读取现有本地文件路径。普通点击仍交给内容。

```kotlin
fun Ui.fileDragSource(
    id: String, paths: () -> List<String>, enabled: Boolean = true, subject: String? = null,
    image: RasterImage? = null, size: Size = Size.Natural, onEnd: (Boolean) -> Unit = {},
    content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `paths` | `() -> List<String>` | 必填 |
| `enabled` | `Boolean` | `true` |
| `subject` | `String?` | `null` |
| `image` | `RasterImage?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `onEnd` | `(Boolean) -> Unit` | `{}` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleFileDragSource(path: String, name: String, open: (String) -> Unit) {
    fileDragSource("file", { listOf(path) }, subject = path) {
        button("open", name, subject = path) { open(path) }
    }
}
```

只提供已写入磁盘的本地文件。点击文件行仍然打开文件。

```sh
./marki preview FileDragSource
./marki inspect FileDragSource --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/FileDragSource.kt#L10) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L474) · [组件索引](README.md) · [接入指南](../README.md)
