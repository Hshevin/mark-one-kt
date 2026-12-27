<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Toolbar · 工具栏

窄窗中先缩短标题和搜索框，再将放不下的操作移到下一行。

```kotlin
fun toolbar(id: String = "toolbar", size: Size = Size.Natural, content: Ui.() -> Unit)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | `"toolbar"` |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleToolbar(query: TextField, back: () -> Unit, refresh: () -> Unit) {
    toolbar {
        iconButton("back", Icon.BACK, "返回", action = back)
        title("page", "文件")
        spacer()
        searchField(query)
        button("refresh", "刷新", ButtonStyle.PRIMARY, action = refresh)
    }
}
```

标题和搜索框可以收缩。工具栏中的 ID 必须在同一宿主内唯一。

```sh
./marki preview Toolbar
./marki inspect Toolbar --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L54) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L100) · [组件索引](README.md) · [接入指南](../README.md)
