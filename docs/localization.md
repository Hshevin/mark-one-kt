# 界面语言

旧程序默认简体中文。界面语言用 BCP 47 标签表示。框架自带下列译文，应用可以在已编译的 MarkI 上增加任意语言，无需修改框架或增加依赖。

| 语言 | 标签 | 语言 | 标签 | 语言 | 标签 |
| --- | --- | --- | --- | --- | --- |
| 简体中文 | zh-Hans | 繁體中文 | zh-Hant | English | en |
| Français | fr | 日本語 | ja | 한국어 | ko |
| Deutsch | de | Español | es | Português | pt |

葡萄牙语采用巴西常用措辞。新增译文尚未经过母语者校对。框架处理资源选择和界面更新，完整的从右到左布局、日期和复数规则需另行处理。

## 在应用中增加意大利语

```kotlin
import io.github.hshevin.marki.*

val draft = LocalizedString("notes.draft", "Draft {0}")

fun selectItalian() {
    MarkILocale.register("it", mapOf(
        MarkIStrings.save.key to "Salva",
        "marki.core.closeNamed" to "Chiudi {0}",
        draft.key to "Bozza {0}",
    ))
    MarkILocale.use("it-CH")
    // MarkIStrings.save.text 为 Salva，draft(42) 为 Bozza 42，未翻译的 cancel 为 Cancel。
}
```

应用可以把自己的资源文件读成 `Map<String, String>` 后传给 `register`。稳定键按模块命名，例如 `marki.core.save`、`marki.design.row`、`marki.dock.mergeWith`。从 [MarkIStrings](../src/commonMain/kotlin/io/github/hshevin/marki/MarkIStrings.kt)、[DesignStrings](../src/commonMain/kotlin/io/github/hshevin/marki/design/DesignStrings.kt) 和 [DockStrings](../src/commonMain/kotlin/io/github/hshevin/marki/workspace/DockStrings.kt) 的 `entries` 枚举键和英文参考文本。应用应使用自己的前缀。同一标签多次注册会按键合并，后一次优先，`unregister("it")` 只移除应用注册的条目。资源和临时覆盖均在传入时复制。

也可在应用声明中写入少量译文，例如 `LocalizedString("notes.title", "Notes", mapOf("de" to "Notizen", "ja" to "ノート"))`。要让仅含内联译文的新语言参与系统匹配，调用一次 `MarkILocale.register("it", emptyMap())`。框架不会收集应用的业务词条。

## 匹配和覆盖

- 在创建窗口前注册语言，调用 `MarkILocale.useSystem()` 按系统顺序匹配。macOS 读取 NSLocale，Windows 读取用户界面语言，GTK 读取 GLib 语言顺序。原始偏好可从 `systemLanguages` 读取。系统偏好改变后由应用再调用一次。框架不写入系统或应用设置。
- `MarkILocale.matchTag(listOf("it_CH.UTF-8", "de-AT"))` 在登记意大利语后返回 `it`，否则返回 `de`。支持语言、文字系统、地区、常见系统拼法和扩展标签的父级匹配，例如 `sr_RS@latin`、`ja-JP-u-ca-japanese`。没有命中时使用传入的可用回退语言，默认英文。未指定文字系统时，中文的台、港、澳地区匹配繁体，其余匹配简体。明确的 Hans 或 Hant 优先。繁体请求不会借用简体译文。
- `MarkILocale.use("it-CH", mapOf(MarkIStrings.save.key to "Salva con nome"))` 保留规范化后的请求标签，并提供本次选择的临时覆盖。下一次 `use` 重新设置覆盖。当前语言从 `MarkILocale.tag` 读取。`availableTags` 包含已登记和内置语言，`builtInTags` 只列出内置语言。
- 每个键先取本次覆盖，再从精确标签向父级查找。每一级先取注册译文，再取词条自带译文。缺少的键逐项使用英语或应用提供的默认文本。占位符 `{0}`、`{1}` 等可重排，只替换一次。键和译文均须非空。外部字典中占位符集合不符的条目会在解析时跳过，因此可以在模块初次加载前注册资源。
- 旧的三参数构造、`MarkILanguage` 和资源对象覆盖接口保留。`match` 和 `language` 只表示原有三种语言，当前语言无法用枚举表示时 `language` 返回英文。新应用使用 `matchTag` 和 `tag`。旧的无键词条仍可用原对象覆盖。

## 运行时切换

在 UI 线程的事件里调用，后台任务经 `Window.post` 返回。把业务状态和字段放在声明块外，使用独立的稳定 ID。标题和编辑器标签可传纯函数，打开的菜单项可以用 `withLabel` 和 `withDetail` 重新读取文字。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun main() {
    val title = LocalizedString("notes.title", "Notes", mapOf("ja" to "ノート", "de" to "Notizen"))
    MarkILocale.useSystem()
    val design = DesignSystem()
    val options = design.options("org.example.notes", title.text).withTitle { title.text }
    runWindow(options) { window ->
        val field = TextField("name", title.text).withLabel { title.text }
        design.content(window) {
            textField(field)
            menuButton("language", MarkILocale.tag) {
                MarkILocale.availableTags.map { tag ->
                    MenuEntry("language.$tag", tag, checked = tag == MarkILocale.tag) { MarkILocale.use(tag) }
                }
            }
        }
    }
}
```

切换后复用窗口、字段、焦点和控件标识，重新声明缓存区域并测量文字，更新命中区域与读屏树。同线程的独立窗口和嵌入式 Surface 都会收到更新。框架只刷新自己仍持有的 AppKit 菜单。系统面板语言由系统决定，已打开的面板不会被重建。业务字段、选项、验证信息和面板标题由应用负责。

在 Gallery 运行 `./marki preview Form`，输入两组草稿并切换语言。示例的表单按钮使用框架默认译文，业务内容保持示例自己的中文。[独立消费端](../checks/consumer/src/commonTest/kotlin/consumer/LanguageTest.kt) 用日语、德语和动态注册的意大利语验证重测量、焦点、读屏名称、缺译和应用覆盖。
