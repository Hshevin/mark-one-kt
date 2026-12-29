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
