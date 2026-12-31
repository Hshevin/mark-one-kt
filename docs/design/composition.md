# 弹窗、表单与导航

先运行 `./marki preview Dialog`、`./marki preview Form` 或 `./marki preview Navigation`。用 `./marki docs Form` 查看签名和编译用例。下面的 `Contacts.kt` 可直接传给 `./marki preview --recipe Contacts.kt`。两个联系人各自持有一个同名字段，切换时保留草稿。保存前在对话框中确认。

```kotlin
package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private class Contact(val id: String, name: String) {
    val field = TextField("name", "显示名称", name)
    var saved by stateOf(name)
}

fun preview(): Ui.() -> Unit {
    val people = listOf(Contact("a", "林"), Contact("b", "周"))
    val key = StableKey<Contact>("person") { it.id }
    var selected by stateOf(people.first())
    var reviewing by stateOf(false)
    return {
        navigation("people", "联系人", people, key, selected,
            label = { it.saved }, onSelect = { selected = it }) { contact ->
            form("profile", "个人资料", "下一步", subject = contact.id,
                onSubmit = { if (contact === selected) reviewing = true }) {
                field(contact.field) { if (it.isBlank()) "请输入名称" else null }
            }
        }
        val person = selected
        dialog("review", reviewing, "确认修改", subject = person.id,
            restoreFocus = person.field, onDismiss = { reviewing = false }) {
            text("new", person.field.text)
            button("save", "保存", ButtonStyle.PRIMARY, subject = person.id) {
                if (person === selected && person.field.text.isNotBlank()) {
                    person.saved = person.field.text
                    reviewing = false
                }
            }
        }
    }
}
```

## 输入与对象身份

- [Navigation](components/Navigation.md) 适合数量有限的栏目或主从入口。每帧检查完整选项集的稳定键。窄窗按上下顺序排列，详情自动进入所选项的键作用域。移除所选对象会显示 `emptyText`，由应用决定是否选择另一项。大数据继续用 [Table](components/Table.md) 或 [Tree](components/Tree.md)。
- [Form](components/Form.md) 在自己的 ID 作用域内调用 `field(editor, hint) { value -> ... }`。校验返回错误文字，正确时返回 `null`。保持校验纯粹，不在提示、名称或 ID 中回显密码。`content { ... }` 可追加开关、说明或其他控件。`enabled` 控制提交资格。提交和单行回车都会检查当前值与对象。表单接管其中字段的回车，提交逻辑放在 `onSubmit`。校验失败时定位第一个有问题的字段。
- [Dialog](components/Dialog.md) 同一 UiState 同时打开一个。始终声明它，切换 `open`。关闭按钮与 Esc 触发 `onDismiss`，应用更新状态。需要点击遮罩关闭时传 `dismissOnOutside = true`。首次打开可指定 `initialFocus` 和关闭后的 `restoreFocus`，字段必须仍由当前视图声明。超出可用高度时对话框独立滚动。退出动画期间只留下画面和遮罩。
- 组件内部使用局部名称。可编辑对象的 `TextField` 必须在声明块外创建并与业务对象一一对应。用 [keyed](components/Keyed.md) 重复表单。业务 ID 与所选对象分别用于标识和提交核实。显示名称改变时仍保持同一稳定键。

## 键盘、读屏与动效

Tab 和 Shift+Tab 在当前层的字段间切换。F6 进入可操作控件，Tab 移动，空格或回车执行。菜单优先处理自己的按键。合成中的输入法优先接收 Esc 和回车。独立窗口和嵌入视图都使用[表面输入路由](extensions.md#同一表面的多个区域)。使用 `UiState(surface)` 或 `UiState(window)` 在宿主的 `describe` 内绘制即可。显式卸载时调用 `clear()`。对话框对下层命中、编辑器和读屏动作进行隔离，读屏可以执行 `Act.DISMISS`。

弹窗的 `enter` 和 `exit` 复用[整组动效](motion.md)。例如传 `enter = fadeIn(200) + slideIn(16)`。减少动态效果会立即完成切换。自绘菜单进入前景时，弹窗仍保持自己的草稿。

## 独立应用

[联系人示例](../../checks/design/src/commonMain/kotlin/starter/CompositionStarter.kt) 同屏显示两个同构表单，可以交换顺序、查看修改历史并在弹窗里填写备注。编译 `./gradlew -p checks/design linkDebugExecutableMacosArm64` 后运行 `checks/design/build/bin/macosArm64/debugExecutable/MarkIStarter.kexe --composition`。Linux 换用 `LinuxX64` 目标与 `linuxX64` 目录。Windows 换用 `MingwX64` 与 `mingwX64`，运行 `MarkIStarter.exe`。追加 `--smoke` 自动核查原生编辑器、重排、弹窗中断和焦点恢复。

## 固定标题栏

`dialog` 和 `anchoredPopup` 的 `actions` 放在标题右侧、关闭按钮左侧。使用简短的操作名或带名称的图标按钮，参见[批注复制示例](migration.md#双文档和批注)。操作与正文分别使用 `actions` 和 `body` 作用域。

Tab 依次访问标题栏操作、关闭按钮和正文控件，移到屏外控件时正文自动滚入。滚轮、Page Up、Page Down、Home 和 End 只滚动正文。正文放不下时才显示分隔线和滚动条。
