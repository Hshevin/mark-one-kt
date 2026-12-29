<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# SettingsPanel · 设置页

设置区域自动添加标题。注入开关与操作，应用保留每个值和保存策略。

```kotlin
fun settingsPanel(
    id: String, title: String, size: Size = Size.Natural, content: Ui.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `title` | `String` | 必填 |
| `size` | `Size` | `Size.Natural` |
| `content` | `Ui.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleSettingsPanel(autoSave: Boolean, update: (Boolean) -> Unit) {
    settingsPanel("general", "通用") {
        switch("save", "自动保存", autoSave, onChange = update)
    }
}
```

设置页会生成 id.title 标题。跨页面替换操作对象时应先结束编辑并取消按压。

```sh
./marki preview SettingsPanel
./marki inspect SettingsPanel --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Ui.kt#L76) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L126) · [组件索引](README.md) · [接入指南](../README.md)
