# 界面语言

旧程序默认简中。在创建窗口前调用 `MarkILocale.useSystem()` 可按系统偏好选择语言。macOS 读取 NSLocale，Windows 读取用户 UI 语言列表，GTK 读取 GLib 语言顺序。可用 `MarkILocale.systemLanguages` 查看原始列表。应用在偏好改变时再次调用 `useSystem`，或保存自己的选择并调用 `use`。框架不写入系统或应用设置。

`MarkILocale.match(listOf("de", "fr_CA.UTF-8", "en"))` 选择法语。识别简中、英语、法语的地区变体，跳过明确标注为繁体的语言项，无法匹配时使用英文。可传入 `fallback`。没有自动翻译业务内容或改变书写方向。

下例在 UI 线程共享一组内置译文。应用持有自己的标题和字段名称。窗口标题、编辑器名称和打开的菜单项可用纯函数取当前译文。点击按钮会切换同一线程上的窗口和嵌入式 Surface。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun main() {
    val title = LocalizedString("笔记", "Notes", "Notes")
    val name = LocalizedString("名称", "Name", "Nom")
    MarkILocale.useSystem()
    val design = DesignSystem()
    val options = design.options("org.example.notes", title.text).withTitle { title.text }
    runWindow(options) { window ->
        val draft = TextField("name", name.text).withLabel { name.text }
        design.content(window) {
            textField(draft)
            row("languages") {
                for (lang in MarkILanguage.entries) {
                    button(lang.tag, lang.tag, selected = lang == MarkILocale.language) {
                        MarkILocale.use(lang)
                    }
                }
            }
        }
    }
}
```

在 Gallery 运行 `./marki preview Form`，输入两组草稿并切换语言。表单保存按钮使用框架默认译文，业务内容仍使用示例提供的中文。

## 覆盖与生命周期

- [MarkIStrings](../src/commonMain/kotlin/io/github/hshevin/marki/MarkIStrings.kt)、[DesignStrings](../src/commonMain/kotlin/io/github/hshevin/marki/design/DesignStrings.kt)、[DockStrings](../src/commonMain/kotlin/io/github/hshevin/marki/workspace/DockStrings.kt) 分属三个模块。用资源对象作键，例如 `MarkILocale.use(MarkILanguage.FRENCH, mapOf(MarkIStrings.save to "Valider", DockStrings.closeHint to "Fermer {0}"))`。每次传入当前语言的完整覆盖集合，未指定的键使用内置译文。占位符可调整顺序，集合必须一致。译文不能留空。
- 在 UI 线程的事件里调用，后台任务经 `Window.post` 返回。切换后复用窗口、字段、焦点和稳定 ID，重新声明缓存区域并测量文字，按新布局发布命中与读屏树。保持传入的业务键和字段实例相同。应用提供的固定字符串不会变化，可在声明时读取当前语言。菜单项长期保存时可使用 `MenuEntry(...).withLabel { ... }.withDetail { ... }`。
- 框架管理自己的菜单、提示、表格、导览、选色、原生视图占位和停靠操作。系统对话框及系统提供的按钮由操作系统决定语言，已经打开的系统面板不会重建。应用自行提供业务字段、选项、验证信息和面板标题。
