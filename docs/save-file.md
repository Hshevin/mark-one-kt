# 另存为

窗口提供同步与回调两种入口。按钮、菜单、快捷键或读屏动作中用回调版。窗口在本次输入返回后显示面板。以下代码可放在事件回调里，`document`、`currentDocument` 与 `export` 由应用提供。

```kotlin
val request = SaveFileOptions(
    title = "导出图片",
    suggestedName = "示例 01.jpg",
    types = listOf(SaveFileType("PNG", "png"), SaveFileType("JPEG", "jpg", "jpeg")),
)
val target = document
val queued = window.chooseSaveFile(request) { path ->
    if (path != null && currentDocument === target) export(target, path)
}
```

- `suggestedName` 是单个文件名。扩展名不带点号，使用字母或数字。按建议名称的扩展名匹配初始类型，不匹配时追加首选类型的第一个扩展名。省略 `types` 不限制文件类型。请为不同类型提供不同的名称。
- AppKit 使用 NSSavePanel，多个类型时提供下拉框。Windows 使用 IFileSaveDialog。GTK 3 使用保存模式的文件选择器，补齐后缀后在目标已存在时弹出替换确认。系统面板对重命名和特殊路径的处理可能不同。写入前核对实际返回的完整路径和类型，避免自动修改已确认的路径。
- `queued` 为 `false` 表示窗口不可用或已在选择文件、目录或另存位置。取消或系统无法给出本地路径时回调 `null`。窗口关闭后丢弃排队请求和结果。事件之外可调用 `window.chooseSaveFile(request)` 同步获取路径。
- 框架仅选择位置，不创建文件、不截断已有文件。用户在面板中确认覆盖后，目标仍可能被其他进程更改。授权检查、冲突处理、写入和错误反馈由应用负责。

[MarkI Notes](../sample/src/commonMain/kotlin/sample/Notes.kt) 的「选择另存位置」只显示路径。传入 `--save-probe` 可单独打开面板并打印选择结果。Linux 的 [隔离验证](../sample/check-save-linux.sh) 使用 Xvfb、xdotool 和临时目录测试取消、补齐扩展名和覆盖保护。

## 应用自管的原生窗口

在窗口创建后，由宿主 UI 线程调用平台入口 `nativeDialogs(parent)`，保存返回的 `NativeDialogs`。无需为面板另外创建 MarkI 窗口。

| 平台 | parent | 独立编译和生命周期示例 |
| --- | --- | --- |
| AppKit | 宿主持有的 `NSWindow`，也可取已挂载视图的 `window` | [AppKitDialogsTest](../checks/consumer/src/macosArm64Test/kotlin/consumer/AppKitDialogsTest.kt) |
| Windows | 顶层原生 `HWND`，例如传给 `WinView` 的窗口句柄 | [WinDialogsTest](../checks/consumer/src/mingwX64Test/kotlin/consumer/WinDialogsTest.kt) |
| GTK 3 | `GtkWindow*` 或已装入窗口的 `GtkView.widget` | [GtkDialogsTest](../checks/consumer/src/linuxX64Test/kotlin/consumer/GtkDialogsTest.kt) |

Windows 和 GTK 平台入口使用 Kotlin/Native 的 `ExperimentalForeignApi`。在公共代码中可把绑定传给事件处理函数。

```kotlin
fun chooseCopy(dialogs: NativeDialogs, receive: (String?) -> Unit): Boolean {
    val options = SaveFileOptions("导出副本", "Copy.pdf", listOf(SaveFileType("PDF", "pdf")))
    return dialogs.chooseSaveFile(options, receive)
}
```

同一父窗口内，各绑定的保存和[打印](printing.md)共用一个排队位置。回调开始前释放该位置，允许从结果继续打开下一个面板。绑定在创建时确定父窗口。移动标签到另一个窗口时，应先关闭旧绑定，再用新父窗口绑定。关闭绑定不会关窗，也不会销毁仍在使用的系统面板，迟到结果会被丢弃。父窗口关闭时自动撤销绑定。宿主提前移除功能时主动调用 `dialogs.close()`。业务目标在同一窗口内替换后，应用仍须自己核对目标。

## 同后缀的多种导出方式

类型身份来自原生面板选中的条目。路径由系统面板决定，不能用扩展名推断是否展平。以下代码适用于 `Window` 与 `NativeDialogs` 的回调入口。

```kotlin
fun exportCopy(dialogs: NativeDialogs, title: String, folder: String?, export: (String, Boolean) -> Unit) {
    val editable = SaveFileType("保留可编辑批注", "pdf")
    val flat = SaveFileType("展平批注", "pdf")
    val request = SaveFileOptions("导出副本", suggestedFileName(title) + "-批注.pdf",
        types = listOf(editable, flat), initialDirectory = folder)
    dialogs.chooseSaveDestination(request) { choice ->
        if (choice != null) when (choice.type) {
            editable -> export(choice.path, false)
            flat -> export(choice.path, true)
        }
    }
}
```

`SaveFileSelection.type` 是传入的原始对象，`typeIndex` 是从零开始的序号。没有过滤条件或未取得有效选择时两者均为 `null`。面板取消时整个结果为 `null`。初始目录是绝对路径提示，系统无法使用时可能回到默认目录。原有 `chooseSaveFile` 继续只返回路径。独立窗口还提供同步的 `chooseSaveDestination(options)`。

`suggestedFileName` 只处理显示标题。它将控制字符和跨平台非法符号替换为下划线，去掉尾部空格和句点，避开 Windows 保留设备名，空白回退到 `Untitled`。标题最多取 220 个 UTF-8 字节，为后缀留出空间。不要用它清理路径、目录或选择结果。文件系统最终长度、权限和重名仍由宿主检查。样例参数 `--save-type-probe 绝对目录` 可查看实际选中的条目，不写文件。
