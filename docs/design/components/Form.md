<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# Form · 表单

把已有的单行原生字段组成表单。显示校验提示，提交按钮和字段回车都重新检查当前对象。

```kotlin
fun Ui.form(
    id: String, title: String, submitLabel: String = MarkIStrings.save.text, enabled: Boolean = true, subject: String? = null,
    size: Size = Size.Natural, onSubmit: () -> Unit, content: FormScope.() -> Unit,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `title` | `String` | 必填 |
| `submitLabel` | `String` | `MarkIStrings.save.text` |
| `enabled` | `Boolean` | `true` |
| `subject` | `String?` | `null` |
| `size` | `Size` | `Size.Natural` |
| `onSubmit` | `() -> Unit` | 必填 |
| `content` | `FormScope.() -> Unit` | 必填 |

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun Ui.exampleForm(id: String, name: TextField, save: (String, String) -> Unit) {
    menuButton("language", "Language") {
        MarkILanguage.entries.map { lang ->
            MenuEntry("locale.${lang.tag}", lang.tag, checked = MarkILocale.language == lang) { MarkILocale.use(lang) }
        }
    }
    form("profile", "个人资料", subject = id, onSubmit = { save(id, name.text) }) {
        field(name) { if (it.isBlank()) "请填写名称" else null }
    }
}
```

校验只返回文字。在事件里保存稳定业务键指向的对象。密码提示中不要包含输入值。

```sh
./marki preview Form
./marki inspect Form --tree
```

[实现](../../../src/commonMain/kotlin/io/github/hshevin/marki/design/Form.kt#L78) · [消费端用例](../../../checks/design/src/commonMain/kotlin/starter/Examples.kt#L215) · [组件索引](README.md) · [接入指南](../README.md)
